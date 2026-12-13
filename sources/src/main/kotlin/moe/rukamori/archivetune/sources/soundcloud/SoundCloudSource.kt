package moe.rukamori.archivetune.sources.soundcloud

import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import moe.rukamori.archivetune.sources.BROWSER_USER_AGENT
import moe.rukamori.archivetune.sources.FailureReason
import moe.rukamori.archivetune.sources.HttpGet
import moe.rukamori.archivetune.sources.HttpResponse
import moe.rukamori.archivetune.sources.ItemKind
import moe.rukamori.archivetune.sources.KeyValueStore
import moe.rukamori.archivetune.sources.MemoryKeyValueStore
import moe.rukamori.archivetune.sources.MusicSource
import moe.rukamori.archivetune.sources.OkHttpGet
import moe.rukamori.archivetune.sources.Page
import moe.rukamori.archivetune.sources.ResolvedStream
import moe.rukamori.archivetune.sources.ResponseCache
import moe.rukamori.archivetune.sources.SourceException
import moe.rukamori.archivetune.sources.SourceId
import moe.rukamori.archivetune.sources.SourceItem
import moe.rukamori.archivetune.sources.StreamFormat
import moe.rukamori.archivetune.sources.StreamProtocol
import java.net.URLEncoder

/**
 * SoundCloud through the API of its own web app (api-v2), like yt-dlp: the public
 * client_id of the website is read from soundcloud.com, cached and renewed when
 * SoundCloud rejects it (401/403). Keys are numeric track / user / playlist ids.
 */
class SoundCloudSource(
    private val http: HttpGet = OkHttpGet(),
    private val cache: ResponseCache = ResponseCache(),
    private val store: KeyValueStore = MemoryKeyValueStore(),
) : MusicSource {
    override val id = SourceId.SOUNDCLOUD

    private val idLock = Mutex()
    private val headers = mapOf(
        "User-Agent" to BROWSER_USER_AGENT,
        "Accept" to "application/json",
        "Origin" to "https://soundcloud.com",
        "Referer" to "https://soundcloud.com/",
    )

    override suspend fun search(query: String, kind: ItemKind, offset: Int, limit: Int): Page<SourceItem> {
        val type = when (kind) {
            ItemKind.ARTIST -> "users"
            ItemKind.PLAYLIST -> "playlists_without_albums"
            ItemKind.ALBUM -> "albums"
            else -> "tracks"
        }
        val q = URLEncoder.encode(query.trim(), "UTF-8")
        return SoundCloudParser.parseCollection(api("search/$type?q=$q&limit=$limit&offset=$offset", LIST_TTL), offset, limit)
    }

    override suspend fun details(key: String): SourceItem = track(key, "t:", DETAIL_TTL).item

    /** Full track incl. transcodings (stream URLs are resolved separately). */
    suspend fun track(key: String, cachePrefix: String = "t:", ttl: Long = DETAIL_TTL): SoundCloudParser.Track =
        SoundCloudParser.parseTrack(api("tracks/${numeric(key)}", ttl, cachePrefix))

    override suspend fun resolveStream(key: String): ResolvedStream = resolveStream(key, StreamProtocol.entries.toSet())

    /** [protocols]: what the player can open (ExoPlayer items are typed HLS up front). */
    suspend fun resolveStream(key: String, protocols: Set<StreamProtocol>): ResolvedStream {
        // track_authorization and the signed URLs expire: short cache only.
        val t = track(key, "ts:", STREAM_TTL)
        SoundCloudParser.failureFor(t)?.let { throw it }
        val formats = mutableListOf<StreamFormat>()
        var lastError: SourceException? = null
        for (tc in SoundCloudParser.orderTranscodings(t.transcodings).filter { it.protocol in protocols }) {
            val auth = t.trackAuthorization?.let { "&track_authorization=" + URLEncoder.encode(it, "UTF-8") }.orEmpty()
            val body = try {
                fetchWithClientId(tc.url, auth, "s:" + tc.url, STREAM_TTL)
            } catch (e: SourceException) {
                lastError = e
                continue
            }
            formats += StreamFormat(
                url = SoundCloudParser.streamUrl(body),
                protocol = tc.protocol,
                mimeType = tc.mimeType,
                isPreview = tc.isPreview,
            )
            // One working URL is enough (nothing is prefetched).
            break
        }
        if (formats.isEmpty()) throw lastError ?: SourceException(FailureReason.EXTRACTION_FAILED, "SoundCloud: no stream")
        return ResolvedStream(item = t.item, formats = formats, headers = mapOf("User-Agent" to BROWSER_USER_AGENT))
    }

    /** Radio / autoplay: related tracks, Go+ previews left out. */
    override suspend fun related(key: String, limit: Int): List<SourceItem> =
        SoundCloudParser.parseCollection(api("tracks/${numeric(key)}/related?limit=$limit", LIST_TTL), 0, limit)
            .items.filter { !it.capabilities.previewOnly }

    suspend fun user(userId: String): SourceItem = SoundCloudParser.parseObject(api("users/${numeric(userId)}", DETAIL_TTL))

    suspend fun userTracks(userId: String, offset: Int = 0, limit: Int = 20): Page<SourceItem> =
        SoundCloudParser.parseCollection(api("users/${numeric(userId)}/tracks?limit=$limit&offset=$offset", LIST_TTL), offset, limit)

    suspend fun userPlaylists(userId: String, offset: Int = 0, limit: Int = 20): Page<SourceItem> =
        SoundCloudParser.parseCollection(api("users/${numeric(userId)}/playlists?limit=$limit&offset=$offset", LIST_TTL), offset, limit)

    /** Playlist or album with all its tracks (stubs filled in batches of 50). */
    suspend fun playlist(playlistId: String): Pair<SourceItem, List<SourceItem>> {
        val body = api("playlists/${numeric(playlistId)}", LIST_TTL)
        val info = SoundCloudParser.parseObject(body)
        val (full, missing) = SoundCloudParser.playlistTracks(body)
        val byId = full.associateBy { it.key }.toMutableMap()
        for (chunk in missing.chunked(50)) {
            runCatching { SoundCloudParser.parseTrackArray(api("tracks?ids=" + chunk.joinToString("%2C"), LIST_TTL)) }
                .getOrNull()?.forEach { byId[it.key] = it }
        }
        val tracks = SoundCloudParser.playlistOrder(body).mapNotNull { byId[it] }
        return info to tracks
    }

    /** Resolves a soundcloud.com link (shared URL) to a track, user or playlist. */
    suspend fun resolveUrl(url: String): SourceItem =
        SoundCloudParser.parseObject(api("resolve?url=" + URLEncoder.encode(url, "UTF-8"), DETAIL_TTL))

    /**
     * Download link of the original file. Only for tracks the artist made downloadable
     * (Emil's decision 13.12.2026); everything else has no download button at all.
     */
    suspend fun downloadUrl(key: String): String {
        val t = track(key)
        if (!t.item.capabilities.canDownload) throw SourceException(FailureReason.RESTRICTED, "SoundCloud: not downloadable")
        return SoundCloudParser.downloadUrl(fetchWithClientId(API + "tracks/${numeric(key)}/download", "", "d:$key", STREAM_TTL))
    }

    // ---------- client_id ----------

    /** Current client_id: memory/store first, else read from soundcloud.com. */
    suspend fun clientId(forceRefresh: Boolean = false): String = idLock.withLock {
        if (!forceRefresh) store.get(STORE_KEY)?.let { return it }
        val page = http.get("https://soundcloud.com/", mapOf("User-Agent" to BROWSER_USER_AGENT))
        if (page.code !in 200..299) throw SourceException(FailureReason.NETWORK, "SoundCloud: HTTP ${page.code}")
        val id = SoundCloudParser.clientIdFromHtml(page.body) ?: run {
            var found: String? = null
            for (src in SoundCloudParser.scriptUrls(page.body).take(8)) {
                val js = runCatching { http.get(src, mapOf("User-Agent" to BROWSER_USER_AGENT)) }.getOrNull() ?: continue
                found = SoundCloudParser.clientIdFromScript(js.body)
                if (found != null) break
            }
            found
        } ?: throw SourceException(FailureReason.EXTRACTION_FAILED, "SoundCloud: client_id not found")
        store.put(STORE_KEY, id)
        id
    }

    private suspend fun api(pathAndQuery: String, ttl: Long, cachePrefix: String = ""): String =
        fetchWithClientId(API + pathAndQuery, "", cachePrefix + pathAndQuery, ttl)

    private suspend fun fetchWithClientId(url: String, extraQuery: String, cacheKey: String, ttl: Long): String {
        cache.get(cacheKey)?.let { return it }
        val wait = cache.remainingBackOffSeconds()
        if (wait > 0) throw SourceException(FailureReason.RATE_LIMITED, "SoundCloud: rate limit, wait ${wait}s", wait)
        val sep = if ('?' in url) "&" else "?"
        var r = http.get(url + sep + "client_id=" + clientId() + extraQuery, headers)
        if (r.code == 401 || r.code == 403 && !r.body.contains("geo", ignoreCase = true)) {
            // The web app rotated its client_id: read it again once.
            r = http.get(url + sep + "client_id=" + clientId(forceRefresh = true) + extraQuery, headers)
        }
        handleStatus(r)
        cache.put(cacheKey, r.body, ttl)
        return r.body
    }

    private fun handleStatus(r: HttpResponse) {
        when {
            r.code in 200..299 -> return
            r.code == 429 -> {
                val retry = r.header("Retry-After")?.toLongOrNull() ?: 60
                cache.backOff(retry)
                throw SourceException(FailureReason.RATE_LIMITED, "SoundCloud: rate limit", retry)
            }
            r.code == 404 -> throw SourceException(FailureReason.NOT_FOUND, "SoundCloud: not found")
            r.code == 401 || r.code == 403 -> throw SourceException(FailureReason.RESTRICTED, "SoundCloud: HTTP ${r.code}")
            else -> throw SourceException(FailureReason.EXTRACTION_FAILED, "SoundCloud: HTTP ${r.code}")
        }
    }

    companion object {
        const val API = "https://api-v2.soundcloud.com/"
        const val STORE_KEY = "soundcloud.client_id"
        const val LIST_TTL = 10 * 60 * 1000L
        const val DETAIL_TTL = 6 * 60 * 60 * 1000L
        const val STREAM_TTL = 4 * 60 * 1000L

        /** "soundcloud:123", "123" or "tracks:123" -> "123". */
        fun numeric(key: String): String =
            Regex("(\\d+)$").find(key.trim())?.groupValues?.get(1)
                ?: throw SourceException(FailureReason.NOT_FOUND, "SoundCloud: invalid id")
    }
}
