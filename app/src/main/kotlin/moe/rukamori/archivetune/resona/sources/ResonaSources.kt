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
import moe.rukamori.archivetune.sources.mixcloud.MixcloudSource

/**
 * Round 17: media ids of other sources than YouTube Music.
 *
 * YouTube ids stay as they are (11-char video ids, local uris). Other sources use
 * "<source>:<key>", e.g. "mixcloud:/dj/mix-slug/". The id doubles as the MediaItem uri,
 * so the player routes it by scheme (see MusicService.createDataSourceFactory).
 */
object ResonaSources {
    const val MIXCLOUD_PREFIX = "mixcloud:"

    val mixcloud: MixcloudSource by lazy { MixcloudSource() }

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
        startsWith("soundcloud:") -> SourceId.SOUNDCLOUD
        else -> SourceId.YOUTUBE
    }

fun String?.isMixcloudMediaId(): Boolean = this?.startsWith(ResonaSources.MIXCLOUD_PREFIX) == true

/** True for ids that must never reach YouTube endpoints (player, next, lyrics by id …). */
fun String?.isOtherSourceMediaId(): Boolean = mediaSource() != SourceId.YOUTUBE

/** Capabilities of the item behind [mediaId] (YouTube default). */
fun capabilitiesOf(mediaId: String?, durationSeconds: Int? = null): SourceCapabilities {
    val base = when (mediaId.mediaSource()) {
        SourceId.MIXCLOUD -> SourceCapabilities.MIXCLOUD
        else -> SourceCapabilities.YOUTUBE
    }
    return if (base.hasLyrics && (durationSeconds ?: 0) > SourceCapabilities.LYRICS_MAX_SECONDS) base.copy(hasLyrics = false) else base
}

/** Mixes and tracks of other sources as player metadata (the queue, history and library use it). */
fun SourceItem.toMediaMetadata(): MediaMetadata {
    require(kind == ItemKind.MIX || kind == ItemKind.TRACK) { "only playable items" }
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
