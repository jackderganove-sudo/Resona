package dev.jackderganove.resona.desktop.player

import dev.jackderganove.resona.desktop.data.Track
import moe.rukamori.archivetune.resona.sources.ResonaSources
import moe.rukamori.archivetune.sources.ItemKind
import moe.rukamori.archivetune.sources.SourceId
import moe.rukamori.archivetune.sources.SourceItem

/** Mixcloud / SoundCloud through the shared :sources module (same ids as Android: "mixcloud:/dj/slug/"). */
object SourceTracks {
    fun track(item: SourceItem): Track =
        Track(
            id = ResonaSources.mediaIdFor(item),
            title = item.title,
            artists = item.subtitle.orEmpty(),
            album = null,
            durationMs = item.durationSeconds?.let { it * 1000L },
            thumbnail = item.artworkUrl,
            source = item.source.key,
        )

    suspend fun search(source: SourceId, query: String): Result<List<Track>> =
        runCatching {
            val kind = if (source == SourceId.MIXCLOUD) ItemKind.MIX else ItemKind.TRACK
            ResonaSources.sourceFor(source).search(query, kind, 0, 30).items
                .filter { it.kind == ItemKind.TRACK || it.kind == ItemKind.MIX }
                .map(::track)
        }
}
