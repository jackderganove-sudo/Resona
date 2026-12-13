package moe.rukamori.archivetune.sources.mixcloud

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import moe.rukamori.archivetune.sources.FailureReason
import moe.rukamori.archivetune.sources.ItemKind
import moe.rukamori.archivetune.sources.MixSection
import moe.rukamori.archivetune.sources.Page
import moe.rukamori.archivetune.sources.SourceCapabilities
import moe.rukamori.archivetune.sources.SourceException
import moe.rukamori.archivetune.sources.SourceId
import moe.rukamori.archivetune.sources.SourceItem
import moe.rukamori.archivetune.sources.StreamFormat
import moe.rukamori.archivetune.sources.StreamProtocol
import java.net.URLDecoder
import java.util.Base64

/**
 * Parsers for api.mixcloud.com (REST, metadata) and app.mixcloud.com/graphql (sections, streams).
 *
 * Stream decoding follows the yt-dlp Mixcloud extractor (yt_dlp/extractor/mixcloud.py,
 * The Unlicense): stream URLs are Base64 and XOR'ed with a fixed key.
 */
object MixcloudParser {
    internal val json = Json { ignoreUnknownKeys = true; isLenient = true }

    const val WEB_BASE = "https://www.mixcloud.com"
    private const val XOR_KEY = "IFYOUWANTTHEARTISTSTOGETPAIDDONOTDOWNLOADFROMMIXCLOUD"

    // ---------- REST ----------

    fun parseList(body: String, offset: Int): Page<SourceItem> {
        val root = json.parseToJsonElement(body).jsonObject
        checkError(root)
        val data = root["data"] as? JsonArray ?: JsonArray(emptyList())
        val items = data.mapNotNull { (it as? JsonObject)?.let(::parseRestObject) }
        val hasNext = (root["paging"] as? JsonObject)?.str("next") != null
        return Page(items, if (hasNext && data.isNotEmpty()) offset + data.size else null)
    }

    /** One REST object: cloudcast, user or tag (decided by its fields). */
    fun parseRestObject(o: JsonObject): SourceItem? {
        val key = o.str("key") ?: return null
        val name = o.str("name") ?: return null
        val url = o.str("url") ?: (WEB_BASE + key)
        val type = o.str("type")
        return when {
            o["audio_length"] != null || o["user"] is JsonObject -> {
                val user = o["user"] as? JsonObject
                SourceItem(
                    source = SourceId.MIXCLOUD,
                    kind = ItemKind.MIX,
                    key = key,
                    title = name,
                    subtitle = user?.str("name"),
                    ownerKey = user?.str("key"),
                    durationSeconds = o.int("audio_length"),
                    artworkUrl = bestPicture(o["pictures"]),
                    webUrl = url,
                    tags = (o["tags"] as? JsonArray).orEmpty().mapNotNull { (it as? JsonObject)?.str("name") },
                    description = o.str("description"),
                    playCount = o.long("play_count"),
                    createdAt = o.str("created_time"),
                    capabilities = SourceCapabilities.MIXCLOUD,
                )
            }
            type == "user" || o["username"] != null -> SourceItem(
                source = SourceId.MIXCLOUD,
                kind = ItemKind.ARTIST,
                key = key,
                title = name,
                subtitle = listOfNotNull(o.str("city"), o.str("country")).joinToString(", ").ifBlank { null },
                artworkUrl = bestPicture(o["pictures"]),
                webUrl = url,
                description = o.str("biog")?.ifBlank { null },
                capabilities = SourceCapabilities.MIXCLOUD,
            )
            else -> SourceItem(
                source = SourceId.MIXCLOUD,
                kind = ItemKind.TAG,
                key = key,
                title = name,
                webUrl = url,
                capabilities = SourceCapabilities.MIXCLOUD,
            )
        }
    }

    fun parseObject(body: String): SourceItem {
        val root = json.parseToJsonElement(body).jsonObject
        checkError(root)
        return parseRestObject(root) ?: throw SourceException(FailureReason.NOT_FOUND, "Mixcloud: unknown object")
    }

    /** REST error: {"error": {"type": "RateLimitException", "retry_after": 12}} etc. */
    fun checkError(root: JsonObject) {
        val err = root["error"] as? JsonObject ?: return
        val type = err.str("type").orEmpty()
        val retry = err.long("retry_after") ?: root.long("retry_after")
        throw when {
            retry != null || type.contains("RateLimit", true) ->
                SourceException(FailureReason.RATE_LIMITED, "Mixcloud: rate limit", retryAfterSeconds = retry ?: 60)
            type.contains("NotFound", true) -> SourceException(FailureReason.NOT_FOUND, "Mixcloud: not found")
            else -> SourceException(FailureReason.EXTRACTION_FAILED, "Mixcloud: ${err.str("message") ?: type}")
        }
    }

    private fun bestPicture(e: JsonElement?): String? {
        val p = e as? JsonObject ?: return null
        return listOf("1024wx1024h", "768wx768h", "640wx640h", "extra_large", "large", "medium")
            .firstNotNullOfOrNull { p.str(it) }
    }

    // ---------- GraphQL ----------

    /** Lookup needs the decoded user name and slug: "/dj/my%20mix/" -> ("dj", "my mix"). */
    fun splitKey(key: String): Pair<String, String> {
        val parts = key.trim('/').split('/').filter { it.isNotEmpty() }
        if (parts.size < 2) throw SourceException(FailureReason.NOT_FOUND, "Mixcloud: invalid key $key")
        fun dec(s: String) = URLDecoder.decode(s.replace("+", "%2B"), "UTF-8")
        return dec(parts[0]) to dec(parts[1])
    }

    /** Same fields as yt-dlp plus sections (verified in CI 13.12.2026). */
    fun cloudcastQuery(username: String, slug: String): String {
        fun esc(s: String) = s.replace("\\", "\\\\").replace("\"", "\\\"")
        return """{
  cloudcastLookup(lookup: {username: "${esc(username)}", slug: "${esc(slug)}"}) {
    id name slug url audioLength description isExclusive restrictedReason plays publishDate
    owner { displayName username url }
    picture(width: 1024, height: 1024) { url }
    tags { tag { name } }
    streamInfo { url hlsUrl dashUrl }
    sections {
      __typename
      ... on TrackSection { artistName songName startSeconds }
      ... on ChapterSection { chapter startSeconds }
    }
  }
}"""
    }

    data class Cloudcast(val item: SourceItem, val formats: List<StreamFormat>, val restrictedReason: String?, val isExclusive: Boolean)

    fun parseGraphQlCloudcast(body: String, key: String): Cloudcast {
        val root = json.parseToJsonElement(body).jsonObject
        val errors = root["errors"] as? JsonArray
        val c = (root["data"] as? JsonObject)?.get("cloudcastLookup") as? JsonObject
        if (c == null) {
            if (!errors.isNullOrEmpty()) {
                val msg = (errors.first() as? JsonObject)?.str("message") ?: "GraphQL error"
                throw SourceException(FailureReason.EXTRACTION_FAILED, "Mixcloud: $msg")
            }
            throw SourceException(FailureReason.NOT_FOUND, "Mixcloud: mix not found")
        }
        val owner = c["owner"] as? JsonObject
        val username = owner?.str("username")
        val item = SourceItem(
            source = SourceId.MIXCLOUD,
            kind = ItemKind.MIX,
            key = key,
            title = c.str("name") ?: key,
            subtitle = owner?.str("displayName") ?: username,
            ownerKey = username?.let { "/$it/" },
            durationSeconds = c.int("audioLength"),
            artworkUrl = (c["picture"] as? JsonObject)?.str("url"),
            webUrl = c.str("url") ?: (WEB_BASE + key),
            tags = (c["tags"] as? JsonArray).orEmpty().mapNotNull {
                ((it as? JsonObject)?.get("tag") as? JsonObject)?.str("name")
            },
            description = c.str("description"),
            playCount = c.long("plays"),
            createdAt = c.str("publishDate"),
            sections = parseSections(c["sections"]),
            capabilities = SourceCapabilities.MIXCLOUD,
        )
        val stream = c["streamInfo"] as? JsonObject
        val formats = buildList {
            // Order = preference: HLS (seekable, adaptive), then plain HTTP m4a, then DASH.
            stream?.str("hlsUrl")?.let { add(StreamFormat(decryptUrl(it), StreamProtocol.HLS, "application/x-mpegURL")) }
            stream?.str("url")?.let { add(StreamFormat(decryptUrl(it), StreamProtocol.HTTP, "audio/mp4")) }
            stream?.str("dashUrl")?.let { add(StreamFormat(decryptUrl(it), StreamProtocol.DASH, "application/dash+xml")) }
        }.filter { it.url.startsWith("https://") || it.url.startsWith("http://") }
        return Cloudcast(item, formats, c.str("restrictedReason"), c["isExclusive"]?.let { (it as? JsonPrimitive)?.contentOrNull == "true" } ?: false)
    }

    fun parseSections(e: JsonElement?): List<MixSection> =
        (e as? JsonArray).orEmpty().mapNotNull { el ->
            val s = el as? JsonObject ?: return@mapNotNull null
            val start = s.int("startSeconds") ?: return@mapNotNull null
            val chapter = s.str("chapter")
            val song = s.str("songName")
            when {
                chapter != null -> MixSection(start, null, chapter, isChapter = true)
                song != null -> MixSection(start, s.str("artistName")?.ifBlank { null }, song)
                else -> null
            }
        }.sortedBy { it.startSeconds }

    /** Same errors as yt-dlp, as typed reasons. */
    fun failureFor(c: Cloudcast): SourceException? {
        val reason = c.restrictedReason
        return when {
            reason == "tracklist" -> SourceException(FailureReason.GEO_BLOCKED, "Mixcloud: not available in your country (licensing)")
            reason == "repeat_play" -> SourceException(FailureReason.REPEAT_PLAY_LIMIT, "Mixcloud: play limit for this mix reached")
            reason != null -> SourceException(FailureReason.RESTRICTED, "Mixcloud: mix is restricted ($reason)")
            c.formats.isEmpty() && c.isExclusive -> SourceException(FailureReason.LOGIN_REQUIRED, "Mixcloud: exclusive mix, login required")
            c.formats.isEmpty() -> SourceException(FailureReason.EXTRACTION_FAILED, "Mixcloud: no stream found")
            else -> null
        }
    }

    fun decryptUrl(encoded: String): String {
        val bytes = Base64.getDecoder().decode(encoded.trim())
        val out = CharArray(bytes.size) { i -> ((bytes[i].toInt() and 0xFF) xor XOR_KEY[i % XOR_KEY.length].code).toChar() }
        return String(out)
    }

    // ---------- helpers ----------
    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.contentOrNull
    private fun JsonObject.int(k: String): Int? = (this[k] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.longOrNull
    private fun JsonArray?.orEmpty(): List<JsonElement> = this ?: emptyList()
}
