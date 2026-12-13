package moe.rukamori.archivetune.sources.soundcloud

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull
import moe.rukamori.archivetune.sources.FailureReason
import moe.rukamori.archivetune.sources.ItemKind
import moe.rukamori.archivetune.sources.Page
import moe.rukamori.archivetune.sources.SourceCapabilities
import moe.rukamori.archivetune.sources.SourceException
import moe.rukamori.archivetune.sources.SourceId
import moe.rukamori.archivetune.sources.SourceItem
import moe.rukamori.archivetune.sources.StreamProtocol

/**
 * Parsers for SoundCloud's web API (api-v2.soundcloud.com), the one the website uses.
 *
 * Logic follows the yt-dlp SoundCloud extractor (yt_dlp/extractor/soundcloud.py,
 * The Unlicense): client_id from the web app, transcodings -> stream URL, "abr_" and
 * encrypted (DRM) transcodings skipped, previews detected by "snipped" / "/preview/".
 */
object SoundCloudParser {
    internal val json = Json { ignoreUnknownKeys = true; isLenient = true }

    /** One playable variant of a track (not yet resolved to a URL). */
    data class Transcoding(
        val url: String,
        val preset: String,
        val protocol: StreamProtocol,
        val mimeType: String?,
        val isPreview: Boolean,
    )

    data class Track(
        val item: SourceItem,
        val transcodings: List<Transcoding>,
        val trackAuthorization: String?,
        val policy: String?,
        val downloadable: Boolean,
    )

    // ---------- client_id ----------

    /** client_id from the soundcloud.com page (2026: embedded JSON `"clientId":"…"`). */
    fun clientIdFromHtml(html: String): String? =
        Regex("\"clientId\"\\s*:\\s*\"([0-9a-zA-Z]{32})\"").find(html)?.groupValues?.get(1)

    /** Script bundles of the page, last first (yt-dlp order). */
    fun scriptUrls(html: String): List<String> =
        Regex("<script[^>]+src=\"([^\"]+)\"").findAll(html).map { it.groupValues[1] }.toList().reversed()

    /** Older pages: `client_id:"…"` in one of the JS bundles. */
    fun clientIdFromScript(js: String): String? =
        Regex("client_id\\s*:\\s*\"([0-9a-zA-Z]{32})\"").find(js)?.groupValues?.get(1)

    // ---------- objects ----------

    fun parseCollection(body: String, offset: Int, limit: Int): Page<SourceItem> {
        val root = obj(json.parseToJsonElement(body))
        val items = (root["collection"] as? JsonArray).orEmpty().mapNotNull { parseObjectOrNull(obj(it)) }
        val next = root.str("next_href")
        return Page(items, if (next != null && items.isNotEmpty()) offset + limit else null)
    }

    fun parseObject(body: String): SourceItem =
        parseObjectOrNull(obj(json.parseToJsonElement(body)))
            ?: throw SourceException(FailureReason.EXTRACTION_FAILED, "SoundCloud: unknown object")

    fun parseObjectOrNull(o: JsonObject): SourceItem? = when (o.str("kind")) {
        "track" -> parseTrackObject(o).item
        "user" -> parseUser(o)
        "playlist", "system-playlist" -> parsePlaylist(o)
        else -> null
    }

    fun parseTrack(body: String): Track = parseTrackObject(obj(json.parseToJsonElement(body)))

    fun parseTrackObject(o: JsonObject): Track {
        val id = o.long("id") ?: throw SourceException(FailureReason.NOT_FOUND, "SoundCloud: track without id")
        val user = o["user"] as? JsonObject
        val transcodings = ((o["media"] as? JsonObject)?.get("transcodings") as? JsonArray).orEmpty()
            .mapNotNull { parseTranscoding(obj(it)) }
        val policy = o.str("policy")
        val previewOnly = policy == "SNIP" || (transcodings.isNotEmpty() && transcodings.all { it.isPreview })
        val downloadable = o.bool("downloadable") == true && o.bool("has_downloads_left") != false
        val durationMs = o.long("full_duration") ?: o.long("duration")
        val item = SourceItem(
            source = SourceId.SOUNDCLOUD,
            kind = ItemKind.TRACK,
            key = id.toString(),
            title = o.str("title").orEmpty(),
            subtitle = user?.str("username"),
            ownerKey = user?.long("id")?.toString(),
            durationSeconds = durationMs?.let { (it / 1000).toInt() },
            artworkUrl = artwork(o.str("artwork_url") ?: user?.str("avatar_url")),
            webUrl = o.str("permalink_url"),
            tags = tags(o.str("tag_list"), o.str("genre")),
            description = o.str("description"),
            playCount = o.long("playback_count"),
            createdAt = o.str("created_at"),
            capabilities = SourceCapabilities.soundCloud(
                downloadable = downloadable,
                durationSeconds = durationMs?.let { (it / 1000).toInt() },
                previewOnly = previewOnly,
            ),
        )
        return Track(item, transcodings, o.str("track_authorization"), policy, downloadable)
    }

    fun parseUser(o: JsonObject): SourceItem = SourceItem(
        source = SourceId.SOUNDCLOUD,
        kind = ItemKind.ARTIST,
        key = o.long("id")?.toString().orEmpty(),
        title = o.str("username").orEmpty(),
        subtitle = o.str("full_name")?.takeIf { it.isNotBlank() },
        ownerKey = o.long("id")?.toString(),
        artworkUrl = artwork(o.str("avatar_url")),
        webUrl = o.str("permalink_url"),
        description = o.str("description"),
        playCount = o.long("followers_count"),
        capabilities = SourceCapabilities.SOUNDCLOUD,
    )

    fun parsePlaylist(o: JsonObject): SourceItem {
        val user = o["user"] as? JsonObject
        val isAlbum = o.bool("is_album") == true || o.str("set_type").let { it == "album" || it == "ep" }
        return SourceItem(
            source = SourceId.SOUNDCLOUD,
            kind = if (isAlbum) ItemKind.ALBUM else ItemKind.PLAYLIST,
            key = o.long("id")?.toString() ?: o.str("urn").orEmpty(),
            title = o.str("title").orEmpty(),
            subtitle = user?.str("username"),
            ownerKey = user?.long("id")?.toString(),
            durationSeconds = o.long("duration")?.let { (it / 1000).toInt() },
            artworkUrl = artwork(o.str("artwork_url") ?: user?.str("avatar_url")),
            webUrl = o.str("permalink_url"),
            playCount = o.long("track_count"),
            capabilities = SourceCapabilities.SOUNDCLOUD,
        )
    }

    /**
     * Tracks of a playlist. SoundCloud only sends the first few in full, the rest as
     * stubs (id only): returns the full ones and the ids still to fetch, in order.
     */
    fun playlistTracks(body: String): Pair<List<SourceItem>, List<Long>> {
        val o = obj(json.parseToJsonElement(body))
        val full = mutableListOf<SourceItem>()
        val missing = mutableListOf<Long>()
        for (t in (o["tracks"] as? JsonArray).orEmpty()) {
            val to = obj(t)
            if (to.str("title") != null) full += parseTrackObject(to).item else to.long("id")?.let { missing += it }
        }
        return full to missing
    }

    /** Track ids of a playlist in playlist order. */
    fun playlistOrder(body: String): List<String> =
        (obj(json.parseToJsonElement(body))["tracks"] as? JsonArray).orEmpty()
            .mapNotNull { obj(it).long("id")?.toString() }.distinct()

    /** `tracks?ids=…` answers with a plain array. */
    fun parseTrackArray(body: String): List<SourceItem> =
        (json.parseToJsonElement(body) as? JsonArray).orEmpty().mapNotNull { e ->
            runCatching { parseTrackObject(obj(e)).item }.getOrNull()
        }

    fun parseTranscoding(o: JsonObject): Transcoding? {
        val url = o.str("url") ?: return null
        val preset = o.str("preset").orEmpty()
        val format = o["format"] as? JsonObject
        val protocolName = format?.str("protocol").orEmpty()
        // yt-dlp: "abr_*" (adaptive, 404 today) and encrypted HLS (DRM) can't be played.
        if (preset.startsWith("abr_") || protocolName.contains("encrypted")) return null
        val protocol = when (protocolName) {
            "progressive" -> StreamProtocol.HTTP
            "hls" -> StreamProtocol.HLS
            else -> return null
        }
        val preview = o.bool("snipped") == true || url.contains("/preview/")
        return Transcoding(url, preset, protocol, format?.str("mime_type"), preview)
    }

    /** Best first: full tracks before previews, progressive MP3, then HLS AAC 160k / AAC / Opus / MP3. */
    fun orderTranscodings(list: List<Transcoding>): List<Transcoding> = list.sortedWith(
        compareBy<Transcoding> { it.isPreview }.thenBy {
            when {
                it.protocol == StreamProtocol.HTTP -> 0
                it.preset.startsWith("aac_160") || it.preset.startsWith("aac_256") -> 1
                it.preset.startsWith("aac") -> 2
                it.preset.startsWith("opus") -> 3
                else -> 4
            }
        },
    )

    /** Answer of a transcoding URL: `{"url": "https://…"}`. */
    fun streamUrl(body: String): String =
        obj(json.parseToJsonElement(body)).str("url")
            ?: throw SourceException(FailureReason.EXTRACTION_FAILED, "SoundCloud: no stream url")

    /** Answer of tracks/<id>/download: `{"redirectUri": "https://…"}`. */
    fun downloadUrl(body: String): String =
        obj(json.parseToJsonElement(body)).str("redirectUri")
            ?: throw SourceException(FailureReason.EXTRACTION_FAILED, "SoundCloud: no download url")

    fun failureFor(t: Track): SourceException? = when {
        t.policy == "BLOCK" -> SourceException(FailureReason.GEO_BLOCKED, "SoundCloud: not available in this country")
        t.transcodings.isEmpty() -> SourceException(FailureReason.RESTRICTED, "SoundCloud: no playable stream (DRM or private)")
        else -> null
    }

    // ---------- helpers ----------

    /** "…-large.jpg" (100 px) -> "…-t500x500.jpg". */
    fun artwork(url: String?): String? = url?.replace("-large.", "-t500x500.")

    private fun tags(tagList: String?, genre: String?): List<String> {
        val out = mutableListOf<String>()
        genre?.takeIf { it.isNotBlank() }?.let { out += it }
        // tag_list: space separated, multi-word tags in double quotes.
        Regex("\"([^\"]+)\"|(\\S+)").findAll(tagList.orEmpty()).forEach {
            val t = it.groupValues[1].ifEmpty { it.groupValues[2] }
            if (t.isNotBlank() && out.none { o -> o.equals(t, true) }) out += t
        }
        return out
    }

    private fun obj(e: JsonElement): JsonObject = e as? JsonObject ?: JsonObject(emptyMap())
    private fun JsonObject.str(k: String): String? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull && it.isString }?.contentOrNull
    private fun JsonObject.long(k: String): Long? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.longOrNull
    private fun JsonObject.bool(k: String): Boolean? = (this[k] as? JsonPrimitive)?.takeIf { it !is JsonNull }?.booleanOrNull
    @Suppress("unused") private fun JsonElement.objOrNull(): JsonObject? = runCatching { jsonObject }.getOrNull()
}
