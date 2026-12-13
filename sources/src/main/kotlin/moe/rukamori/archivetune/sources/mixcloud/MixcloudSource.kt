package moe.rukamori.archivetune.sources.mixcloud

import moe.rukamori.archivetune.sources.BROWSER_USER_AGENT
import moe.rukamori.archivetune.sources.FailureReason
import moe.rukamori.archivetune.sources.HttpGet
import moe.rukamori.archivetune.sources.HttpResponse
import moe.rukamori.archivetune.sources.ItemKind
import moe.rukamori.archivetune.sources.MusicSource
import moe.rukamori.archivetune.sources.OkHttpGet
import moe.rukamori.archivetune.sources.Page
import moe.rukamori.archivetune.sources.ResolvedStream
import moe.rukamori.archivetune.sources.ResponseCache
import moe.rukamori.archivetune.sources.SourceException
import moe.rukamori.archivetune.sources.SourceId
import moe.rukamori.archivetune.sources.SourceItem
import java.net.URLEncoder

/** Lists for the home screen ("DJ-Mixe") and tag pages. */
sealed class MixcloudList(val path: String) {
    data class TagPopular(val tagSlug: String) : MixcloudList("discover/$tagSlug/popular/")
    data class TagLatest(val tagSlug: String) : MixcloudList("discover/$tagSlug/latest/")
    data class UserMixes(val userKey: String) : MixcloudList("${userKey.trim('/')}/cloudcasts/")
}

class MixcloudSource(
    private val http: HttpGet = OkHttpGet(),
    private val cache: ResponseCache = ResponseCache(),
) : MusicSource {
    override val id = SourceId.MIXCLOUD

    private val headers = mapOf("User-Agent" to BROWSER_USER_AGENT, "Accept" to "application/json")

    override suspend fun search(query: String, kind: ItemKind, offset: Int, limit: Int): Page<SourceItem> {
        val type = when (kind) {
            ItemKind.ARTIST -> "user"
            ItemKind.TAG -> "tag"
            else -> "cloudcast"
        }
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        return MixcloudParser.parseList(rest("search/?q=$q&type=$type&limit=$limit&offset=$offset", LIST_TTL), offset)
    }

    suspend fun browse(list: MixcloudList, offset: Int = 0, limit: Int = 20): Page<SourceItem> =
        MixcloudParser.parseList(rest("${list.path}?limit=$limit&offset=$offset", LIST_TTL), offset)

    /** Same as [browse] for a path taken from a navigation route (one of [MixcloudList]'s paths). */
    suspend fun browsePath(path: String, offset: Int = 0, limit: Int = 20): Page<SourceItem> {
        require(path.matches(Regex("[^?#]+/"))) { "invalid list path" }
        return MixcloudParser.parseList(rest("${path.trimStart('/')}?limit=$limit&offset=$offset", LIST_TTL), offset)
    }

    suspend fun user(userKey: String): SourceItem =
        MixcloudParser.parseObject(rest(userKey.trim('/') + "/", DETAIL_TTL))

    override suspend fun details(key: String): SourceItem = cloudcast(key, "gql:", DETAIL_TTL).item

    override suspend fun resolveStream(key: String): ResolvedStream {
        // Stream URLs are signed: never serve them from a long-lived cache.
        val c = cloudcast(key, "gqls:", STREAM_TTL)
        MixcloudParser.failureFor(c)?.let { throw it }
        return ResolvedStream(
            item = c.item,
            formats = c.formats,
            headers = mapOf("User-Agent" to BROWSER_USER_AGENT, "Referer" to "https://www.mixcloud.com/"),
            chunkSizeBytes = 5L * 1024 * 1024,
        )
    }

    /** Radio after a mix: popular mixes of its first tags. */
    override suspend fun related(key: String, limit: Int): List<SourceItem> {
        val item = details(key)
        val out = LinkedHashMap<String, SourceItem>()
        for (tag in item.tags.take(2)) {
            val slug = tag.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-')
            if (slug.isEmpty()) continue
            runCatching { browse(MixcloudList.TagPopular(slug), limit = limit) }.getOrNull()
                ?.items?.filter { it.key != key }?.forEach { out.putIfAbsent(it.key, it) }
            if (out.size >= limit) break
        }
        return out.values.take(limit)
    }

    private suspend fun cloudcast(key: String, cachePrefix: String, ttl: Long): MixcloudParser.Cloudcast {
        val (user, slug) = MixcloudParser.splitKey(key)
        val q = URLEncoder.encode(MixcloudParser.cloudcastQuery(user, slug), "UTF-8")
        val body = fetch("$GRAPHQL?query=$q", cachePrefix + normalizeKey(key), ttl)
        return MixcloudParser.parseGraphQlCloudcast(body, normalizeKey(key))
    }

    private suspend fun rest(pathAndQuery: String, ttl: Long): String = fetch(API + pathAndQuery, pathAndQuery, ttl)

    private suspend fun fetch(url: String, cacheKey: String, ttl: Long): String {
        cache.get(cacheKey)?.let { return it }
        val wait = cache.remainingBackOffSeconds()
        if (wait > 0) throw SourceException(FailureReason.RATE_LIMITED, "Mixcloud: rate limit, wait ${wait}s", wait)
        val r = http.get(url, headers)
        handleStatus(r)
        cache.put(cacheKey, r.body, ttl)
        return r.body
    }

    private fun handleStatus(r: HttpResponse) {
        when {
            r.code in 200..299 -> return
            r.code == 403 || r.code == 429 -> {
                val retry = r.header("Retry-After")?.toLongOrNull()
                    ?: Regex("\"retry_after\"\\s*:\\s*(\\d+)").find(r.body)?.groupValues?.get(1)?.toLongOrNull()
                if (retry != null || r.code == 429) {
                    cache.backOff(retry ?: 60)
                    throw SourceException(FailureReason.RATE_LIMITED, "Mixcloud: rate limit", retry ?: 60)
                }
                throw SourceException(FailureReason.RESTRICTED, "Mixcloud: HTTP ${r.code}")
            }
            r.code == 404 -> throw SourceException(FailureReason.NOT_FOUND, "Mixcloud: not found")
            else -> throw SourceException(FailureReason.EXTRACTION_FAILED, "Mixcloud: HTTP ${r.code}")
        }
    }

    companion object {
        const val API = "https://api.mixcloud.com/"
        const val GRAPHQL = "https://app.mixcloud.com/graphql"
        const val LIST_TTL = 10 * 60 * 1000L
        const val DETAIL_TTL = 24 * 60 * 60 * 1000L
        const val STREAM_TTL = 5 * 60 * 1000L

        /** "https://www.mixcloud.com/dj/mix/" or "dj/mix" -> "/dj/mix/". */
        fun normalizeKey(keyOrUrl: String): String {
            val path = keyOrUrl.substringAfter("mixcloud.com", keyOrUrl).substringBefore('?')
            return "/" + path.trim('/') + "/"
        }
    }
}
