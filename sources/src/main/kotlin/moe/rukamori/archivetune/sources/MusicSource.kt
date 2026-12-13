package moe.rukamori.archivetune.sources

/**
 * Common abstraction for every place Resona can find and play music.
 * YouTube Music, Mixcloud and SoundCloud implement it; further sources only
 * have to add one class.
 */
enum class SourceId(val key: String, val displayName: String) {
    YOUTUBE("youtube", "YouTube Music"),
    MIXCLOUD("mixcloud", "Mixcloud"),
    SOUNDCLOUD("soundcloud", "SoundCloud");

    companion object {
        fun fromKey(key: String?): SourceId = entries.firstOrNull { it.key == key } ?: YOUTUBE
    }
}

/** What the app may offer for an item. Buttons for missing capabilities are hidden, not disabled. */
data class SourceCapabilities(
    val canDownload: Boolean,
    val hasLyrics: Boolean,
    val isMix: Boolean,
    val previewOnly: Boolean = false,
) {
    companion object {
        val YOUTUBE = SourceCapabilities(canDownload = true, hasLyrics = true, isMix = false)
        val MIXCLOUD = SourceCapabilities(canDownload = false, hasLyrics = false, isMix = true)
        val SOUNDCLOUD = SourceCapabilities(canDownload = false, hasLyrics = true, isMix = false)

        /**
         * SoundCloud per track: downloads only when the artist allows them, lyrics like
         * YouTube (off for sets over 20 min), Go+ tracks are 30-s previews.
         */
        fun soundCloud(downloadable: Boolean, durationSeconds: Int?, previewOnly: Boolean) = SourceCapabilities(
            canDownload = !previewOnly, // Emil 13.12.: all full tracks, not only "downloadable"
            hasLyrics = (durationSeconds ?: 0) <= LYRICS_MAX_SECONDS,
            isMix = (durationSeconds ?: 0) > LYRICS_MAX_SECONDS,
            previewOnly = previewOnly,
        )

        /** Long sets get no lyrics/AI sync even if the source normally has them. */
        const val LYRICS_MAX_SECONDS = 20 * 60
    }
}

enum class ItemKind { TRACK, MIX, ARTIST, PLAYLIST, ALBUM, TAG }

/** One section of a mix (track or chapter) with its start time. */
data class MixSection(
    val startSeconds: Int,
    val artist: String?,
    val title: String,
    val isChapter: Boolean = false,
) {
    val label: String get() = if (artist.isNullOrBlank()) title else "$artist – $title"
}

data class SourceItem(
    val source: SourceId,
    val kind: ItemKind,
    /** Stable id within the source (Mixcloud: key like "/user/slug/", SoundCloud: urn/id). */
    val key: String,
    val title: String,
    val subtitle: String? = null,
    val ownerKey: String? = null,
    val durationSeconds: Int? = null,
    val artworkUrl: String? = null,
    val webUrl: String? = null,
    val tags: List<String> = emptyList(),
    val description: String? = null,
    val playCount: Long? = null,
    val createdAt: String? = null,
    val sections: List<MixSection> = emptyList(),
    val capabilities: SourceCapabilities = SourceCapabilities.MIXCLOUD,
)

/** Index of the section playing at [positionSeconds], or -1 before the first one. */
fun List<MixSection>.indexAt(positionSeconds: Double): Int {
    var result = -1
    for ((i, s) in withIndex()) {
        if (s.startSeconds <= positionSeconds) result = i else break
    }
    return result
}

data class Page<T>(val items: List<T>, val nextOffset: Int?)

enum class StreamProtocol { HTTP, HLS, DASH }

data class StreamFormat(
    val url: String,
    val protocol: StreamProtocol,
    val mimeType: String? = null,
    val bitrateKbps: Int? = null,
    val isPreview: Boolean = false,
)

data class ResolvedStream(
    val item: SourceItem,
    /** Best first. */
    val formats: List<StreamFormat>,
    /** Headers the player must send (User-Agent etc.). */
    val headers: Map<String, String> = emptyMap(),
    /** Http range requests above this size get throttled (Mixcloud: ~5 MB). */
    val chunkSizeBytes: Long? = null,
)

enum class FailureReason {
    NOT_FOUND,
    GEO_BLOCKED,
    REPEAT_PLAY_LIMIT,
    LOGIN_REQUIRED,
    RESTRICTED,
    RATE_LIMITED,
    PREVIEW_ONLY,
    EXTRACTION_FAILED,
    NETWORK,
}

class SourceException(
    val reason: FailureReason,
    message: String,
    val retryAfterSeconds: Long? = null,
    cause: Throwable? = null,
) : Exception(message, cause) {
    /** True when the official embed player may still work (fallback). */
    val widgetFallbackUseful: Boolean
        get() = reason == FailureReason.EXTRACTION_FAILED || reason == FailureReason.NETWORK
}

interface MusicSource {
    val id: SourceId

    suspend fun search(query: String, kind: ItemKind, offset: Int = 0, limit: Int = 20): Page<SourceItem>

    /** Full details of one item (sections for mixes). */
    suspend fun details(key: String): SourceItem

    /** Stream URLs for exactly one item, resolved right before playback (no prefetching of lists). */
    suspend fun resolveStream(key: String): ResolvedStream

    /** Items for radio / autoplay after [key]. */
    suspend fun related(key: String, limit: Int = 20): List<SourceItem>
}

/** Persists a value between app starts (SoundCloud client_id); in-memory by default. */
interface KeyValueStore {
    fun get(key: String): String?
    fun put(key: String, value: String?)
}

class MemoryKeyValueStore : KeyValueStore {
    private val map = java.util.concurrent.ConcurrentHashMap<String, String>()
    override fun get(key: String) = map[key]
    override fun put(key: String, value: String?) { if (value == null) map.remove(key) else map[key] = value }
}

/** Web pages of source items (origin link of the badge). */
object MixcloudSourceWeb {
    fun url(key: String): String = "https://www.mixcloud.com/" + key.trim('/') + "/"
}
