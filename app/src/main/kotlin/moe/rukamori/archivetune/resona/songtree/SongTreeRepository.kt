/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.songtree

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.FlowCollector
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.serialization.KSerializer
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.constants.HideExplicitKey
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.innertube.models.YTItem
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.getAsync
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.security.MessageDigest
import javax.inject.Inject
import javax.inject.Singleton

/** A page that fills up: [value] can already be there while the rest is [loading]. */
data class TreeState<T>(
    val value: T? = null,
    val loading: Boolean = true,
    val failed: Boolean = false,
)

/** How a loader reports; an answer with gaps is shown but not kept. */
private class Loading<T>(val partly: suspend (T) -> Unit) {
    var hasGaps = false
}

@Serializable
private data class CachedSongs(val songs: List<TreeSong>)

/** Loads family trees and keeps them for a month; MusicBrainz is slow and asks not to be bothered twice. */
@Singleton
class SongTreeRepository
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
    ) {
        private val json = Json { ignoreUnknownKeys = true }
        private val folder get() = File(context.cacheDir, "resona/song-tree")

        /** Ends with no value and no failure when MusicBrainz does not know the song. */
        fun tree(query: SongTreeQuery): Flow<TreeState<SongTree>> =
            cached("song|" + (query.recordingId ?: "${query.title}|${query.artist}|${query.durationSeconds}"), SongTree.serializer()) { loadTree(query, it) }

        fun personSongs(personId: String): Flow<TreeState<List<TreeSong>>> =
            cached("person|$personId", CachedSongs.serializer()) { loadPersonSongs(personId, it) }
                .map { TreeState(it.value?.songs, it.loading, it.failed) }

        private suspend fun loadTree(
            query: SongTreeQuery,
            loading: Loading<SongTree>,
        ): SongTree? {
            val ids = query.recordingId?.let(::listOf) ?: candidates(query, loading)
            // The best match has not always been linked to its work; the same song on another release often is.
            var found: RecordingDetails? = null
            for (id in ids) {
                val details = SongTreeSource.recording(id)?.let(SongTreeRules::details) ?: continue
                if (found == null || details.workId != null) found = details
                if (details.workId != null) break
            }
            val details = found ?: return null
            val workId = details.workId ?: return details.tree
            if (!details.tree.isEmpty) loading.partly(details.tree)

            var tree = SongTreeRules.withOtherRecordings(details, SongTreeSource.recordingsOf(workId, pages = if (details.isCover) 5 else 2))
            val unnamed = details.basedOn.filterValues { title -> tree.samples.none { SongTreeRules.sameTitle(it.title, title) } }
            for (basedOn in unnamed.keys.take(MAX_BASED_ON)) {
                bestKnown(SongTreeSource.recordingsOf(basedOn, pages = 1).mapNotNull(SongTreeRules::song), loading)?.let {
                    tree = tree.copy(samples = tree.samples + it)
                }
            }
            loading.partly(tree)
            return SongTreeRules.ranked(tree, listens((tree.covers + tree.samples + tree.sampledBy).map { it.recordingId }, loading))
        }

        private suspend fun candidates(
            query: SongTreeQuery,
            loading: Loading<*>,
        ): List<String> {
            val answer = SongTreeSource.search(SongTreeRules.searchQuery(query))
            val possible = SongTreeRules.candidates(query, answer)
            return SongTreeRules.candidates(query, answer, listens(possible, loading)).take(MAX_CANDIDATES)
        }

        private suspend fun bestKnown(
            songs: List<TreeSong>,
            loading: Loading<*>,
        ): TreeSong? {
            val listens = listens(songs.map { it.recordingId }, loading)
            return songs.maxByOrNull { listens[it.recordingId] ?: 0 }
        }

        private suspend fun loadPersonSongs(
            personId: String,
            loading: Loading<CachedSongs>,
        ): CachedSongs? {
            val producedRaw = SongTreeRules.produced(SongTreeSource.producedBy(personId))
            val producedListens = listens(producedRaw.map { it.recordingId }, loading)
            val produced = producedRaw.map { it.copy(listens = producedListens[it.recordingId] ?: 0) }
            SongTreeRules.personSongs(produced, emptyList()).takeIf { it.isNotEmpty() }?.let { loading.partly(CachedSongs(it)) }

            val works = SongTreeSource.writtenBy(personId, pages = 3)
            val listens = listens(works.flatMap { it.recordingIds }, loading)
            // The best known recording stands for the work.
            val best =
                works
                    .map { work -> work.recordingIds.maxBy { listens[it] ?: 0 } }
                    .distinct()
                    .sortedByDescending { listens[it] ?: 0 }
                    .take(MAX_WRITTEN)
            val written = SongTreeSource.songs(best).map { it.copy(listens = listens[it.recordingId] ?: 0, wrote = true) }
            return SongTreeRules.personSongs(produced, written).takeIf { it.isNotEmpty() }?.let(::CachedSongs)
        }

        /** Only the order depends on it, so the page also works without. */
        private suspend fun listens(
            ids: List<String>,
            loading: Loading<*>,
        ): Map<String, Long> =
            if (ids.isEmpty()) {
                emptyMap()
            } else {
                try {
                    SongTreeSource.listens(ids)
                } catch (exception: IOException) {
                    Timber.w(exception, "Listen counts failed")
                    loading.hasGaps = true
                    emptyMap()
                }
            }

        /** The song on YouTube Music, or null when nothing there has this title and artist. */
        suspend fun onYouTube(song: TreeSong): SongItem? {
            val hideExplicit = context.dataStore.getAsync(HideExplicitKey, false)
            val query = "${song.artist} ${SongTreeRules.cleanTitle(song.title, song.artist)}"

            fun List<YTItem>.match() =
                filterIsInstance<SongItem>()
                    .filter { !hideExplicit || !it.explicit }
                    .firstOrNull { item -> SongTreeRules.isSong(song, item.title, item.artists.map { it.name }) }
            // Some songs, covers above all, are only there as a video.
            return YouTube
                .search(query, YouTube.SearchFilter.FILTER_SONG)
                .getOrThrow()
                .items
                .match()
                ?: YouTube
                    .searchSummary(query)
                    .getOrThrow()
                    .summaries
                    .flatMap { it.items }
                    .match()
        }

        private fun <T : Any> cached(
            key: String,
            serializer: KSerializer<T>,
            load: suspend (Loading<T>) -> T?,
        ): Flow<TreeState<T>> =
            flow {
                emit(TreeState())
                val file = File(folder, fileName(key))
                val kept = read(file, serializer)
                if (kept != null && System.currentTimeMillis() - file.lastModified() < KEEP_MS) {
                    emit(TreeState(kept, loading = false))
                    return@flow
                }
                loadInto(file, serializer, kept, load)
            }.flowOn(Dispatchers.IO)

        private suspend fun <T : Any> FlowCollector<TreeState<T>>.loadInto(
            file: File,
            serializer: KSerializer<T>,
            kept: T?,
            load: suspend (Loading<T>) -> T?,
        ) {
            var partial = kept
            val loading =
                Loading<T> {
                    partial = it
                    emit(TreeState(it))
                }
            val result =
                try {
                    load(loading)
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Exception) {
                    Timber.w(exception, "Song family tree failed")
                    emit(TreeState(partial, loading = false, failed = true))
                    return
                }
            if (result != null && !loading.hasGaps) write(file, serializer, result)
            emit(TreeState(result, loading = false))
        }

        private fun <T> read(
            file: File,
            serializer: KSerializer<T>,
        ): T? = runCatching { json.decodeFromString(serializer, file.readText()) }.getOrNull()

        private fun <T> write(
            file: File,
            serializer: KSerializer<T>,
            value: T,
        ) {
            runCatching {
                folder.mkdirs()
                val temporary = File.createTempFile("tree", null, folder)
                temporary.writeText(json.encodeToString(serializer, value))
                temporary.renameTo(file)
                folder.listFiles()?.sortedByDescending { it.lastModified() }?.drop(MAX_FILES)?.forEach { it.delete() }
            }.onFailure { Timber.w(it, "Song family tree not kept") }
        }

        private fun fileName(key: String) =
            MessageDigest.getInstance("SHA-256").digest(key.toByteArray()).joinToString("") { "%02x".format(it) } + ".json"

        private companion object {
            const val MAX_CANDIDATES = 3
            const val MAX_BASED_ON = 2
            const val MAX_WRITTEN = 100
            const val MAX_FILES = 300
            const val KEEP_MS = 30L * 24 * 60 * 60 * 1000
        }
    }
