/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.sources

import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.sources.ItemKind
import moe.rukamori.archivetune.sources.SourceCapabilities
import moe.rukamori.archivetune.sources.SourceId
import moe.rukamori.archivetune.sources.SourceItem
import moe.rukamori.archivetune.sources.KeyValueStore
import moe.rukamori.archivetune.sources.mixcloud.MixcloudSource
import moe.rukamori.archivetune.sources.soundcloud.SoundCloudSource

/**
 * Round 17: media ids of other sources than YouTube Music.
 *
 * YouTube ids stay as they are (11-char video ids, local uris). Other sources use
 * "<source>:<key>", e.g. "mixcloud:/dj/mix-slug/". The id doubles as the MediaItem uri,
 * so the player routes it by scheme (see MusicService.createDataSourceFactory).
 */
object ResonaSources {
    const val MIXCLOUD_PREFIX = "mixcloud:"

    const val SOUNDCLOUD_PREFIX = "soundcloud:"

    val mixcloud: MixcloudSource by lazy { MixcloudSource() }

    /** SoundCloud keeps the web app's client_id between starts (renewed when it expires). */
    val soundcloud: SoundCloudSource by lazy { SoundCloudSource(store = PrefsStore) }

    private object PrefsStore : KeyValueStore {
        private val prefs by lazy {
            moe.rukamori.archivetune.App.instance.getSharedPreferences("resona_sources", android.content.Context.MODE_PRIVATE)
        }
        override fun get(key: String): String? = prefs.getString(key, null)
        override fun put(key: String, value: String?) { prefs.edit().putString(key, value).apply() }
    }

    fun sourceFor(id: SourceId): moe.rukamori.archivetune.sources.MusicSource =
        when (id) {
            SourceId.SOUNDCLOUD -> soundcloud
            else -> mixcloud
        }

    fun mediaIdFor(item: SourceItem): String =
        when (item.source) {
            SourceId.YOUTUBE -> item.key
            else -> item.source.key + ":" + item.key
        }

    fun keyOf(mediaId: String): String = mediaId.substringAfter(':')
}

fun String?.mediaSource(): SourceId =
    when {
        this == null -> SourceId.YOUTUBE
        startsWith(ResonaSources.MIXCLOUD_PREFIX) -> SourceId.MIXCLOUD
        startsWith(ResonaSources.SOUNDCLOUD_PREFIX) -> SourceId.SOUNDCLOUD
        else -> SourceId.YOUTUBE
    }

fun String?.isMixcloudMediaId(): Boolean = this?.startsWith(ResonaSources.MIXCLOUD_PREFIX) == true

fun String?.isSoundCloudMediaId(): Boolean = this?.startsWith(ResonaSources.SOUNDCLOUD_PREFIX) == true

/** True for ids that must never reach YouTube endpoints (player, next, lyrics by id …). */
fun String?.isOtherSourceMediaId(): Boolean = mediaSource() != SourceId.YOUTUBE

/**
 * Per-track capabilities learnt from SoundCloud (downloadable, Go+ preview), filled when
 * tracks are listed or played; the download buttons and the preview hint read them.
 */
object SourceCapabilityCache {
    private val map = java.util.concurrent.ConcurrentHashMap<String, SourceCapabilities>()
    fun remember(item: SourceItem) { map[ResonaSources.mediaIdFor(item)] = item.capabilities }
    fun get(mediaId: String): SourceCapabilities? = map[mediaId]
}

/** Capabilities of the item behind [mediaId] (YouTube default). */
fun capabilitiesOf(mediaId: String?, durationSeconds: Int? = null): SourceCapabilities {
    val base = when (mediaId.mediaSource()) {
        SourceId.MIXCLOUD -> SourceCapabilities.MIXCLOUD
        // Unknown SoundCloud track: no download until SoundCloud said it is allowed.
        SourceId.SOUNDCLOUD -> (
            mediaId?.let { SourceCapabilityCache.get(it) }
                ?: SourceCapabilities.soundCloud(downloadable = false, durationSeconds = durationSeconds, previewOnly = false)
        ).copy(canDownload = false) // Downloads of free tracks follow in point 4c; until then no button at all.
        else -> SourceCapabilities.YOUTUBE
    }
    return if (base.hasLyrics && (durationSeconds ?: 0) > SourceCapabilities.LYRICS_MAX_SECONDS) base.copy(hasLyrics = false) else base
}

/** Mixes and tracks of other sources as player metadata (the queue, history and library use it). */
fun SourceItem.toMediaMetadata(): MediaMetadata {
    require(kind == ItemKind.MIX || kind == ItemKind.TRACK) { "only playable items" }
    SourceCapabilityCache.remember(this)
    return MediaMetadata(
        id = ResonaSources.mediaIdFor(this),
        title = title,
        artists = listOf(
            MediaMetadata.Artist(
                // "mixcloud:dj" (no slashes: it travels in the artist/{artistId} route).
                id = ownerKey?.let { source.key + ":" + it.trim('/') },
                name = subtitle ?: source.displayName,
            ),
        ),
        duration = durationSeconds ?: -1,
        thumbnailUrl = artworkUrl,
    )
}
