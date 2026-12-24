/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.queue

import androidx.datastore.preferences.core.booleanPreferencesKey
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runInterruptible
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.history.ImportMatching
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.sources.FailureReason
import moe.rukamori.archivetune.sources.SourceException
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.io.File
import java.io.IOException
import java.io.ObjectInputStream
import java.io.ObjectOutputStream
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import kotlin.math.abs

/** Setting: skip songs that were deleted for good and offer a replacement (on). */
val SkipGoneSongsKey = booleanPreferencesKey("resona_skip_gone_songs")

enum class SongAvailability {
    AVAILABLE,

    /** Deleted for good. */
    GONE,

    /** Private: nobody but its owner can play it. */
    PRIVATE,
    UNKNOWN,
}

/** A song that was skipped because it no longer exists. */
data class GoneSong(
    val song: MediaMetadata,
    val queueEntryId: String?,
)

/**
 * Asks YouTube's public oEmbed address whether a video still exists. A failed stream alone
 * proves nothing: bot checks and token problems also answer "video unavailable" for songs
 * that are fine (Zuckowski, 15.12.2026; oEmbed knows those). Checked on 23.12.2026: unknown
 * id 404, private video 403, embedding forbidden 401, everything else 200.
 */
class SongAvailabilityChecker(
    client: OkHttpClient = OkHttpClient(),
) {
    private val client = client.newBuilder().callTimeout(TIMEOUT_S, TimeUnit.SECONDS).build()
    private val known = ConcurrentHashMap<String, Pair<SongAvailability, Long>>()

    suspend fun check(videoId: String): SongAvailability {
        known[videoId]?.let { (result, at) -> if (System.currentTimeMillis() - at < REMEMBER_MS) return result }
        val url =
            "https://www.youtube.com/oembed".toHttpUrl().newBuilder()
                .addQueryParameter("format", "json")
                .addQueryParameter("url", "https://www.youtube.com/watch?v=$videoId")
                .build()
        val result =
            try {
                runInterruptible(Dispatchers.IO) {
                    client.newCall(Request.Builder().url(url).build()).execute().use { fromStatus(it.code) }
                }
            } catch (e: IOException) {
                Timber.w(e, "Availability of %s unknown", videoId)
                SongAvailability.UNKNOWN
            }
        if (result != SongAvailability.UNKNOWN) known[videoId] = result to System.currentTimeMillis()
        return result
    }

    companion object {
        private const val TIMEOUT_S = 4L
        private const val REMEMBER_MS = 10 * 60_000L

        fun fromStatus(code: Int): SongAvailability =
            when (code) {
                200, 401 -> SongAvailability.AVAILABLE
                403 -> SongAvailability.PRIVATE
                404 -> SongAvailability.GONE
                else -> SongAvailability.UNKNOWN
            }

        /** Mixcloud and SoundCloud say themselves that an item does not exist (any more). */
        fun isGoneAtSource(error: Throwable): Boolean =
            generateSequence(error) { it.cause }
                .take(16)
                .any { it is SourceException && it.reason == FailureReason.NOT_FOUND }
    }
}

/** Skipped songs waiting for a replacement, and the replacements chosen so far (kept on disk). */
class GoneSongs(
    directory: File,
) {
    private val file = directory.resolve("resona_song_replacements.data")
    private val mutex = Mutex()
    private var replacements: Map<String, MediaMetadata>? = null
    private val _open = MutableStateFlow<List<GoneSong>>(emptyList())

    /** Newest first. */
    val open = _open.asStateFlow()

    fun report(gone: GoneSong) = _open.update { list -> listOf(gone) + list.filterNot { it.song.id == gone.song.id } }

    fun close(songId: String) = _open.update { list -> list.filterNot { it.song.id == songId } }

    fun closeAll() = _open.update { emptyList() }

    suspend fun replacementFor(songId: String): MediaMetadata? =
        withContext(Dispatchers.IO) { mutex.withLock { loadLocked()[songId] } }

    suspend fun saveReplacement(songId: String, replacement: MediaMetadata) =
        withContext(Dispatchers.IO) { mutex.withLock { writeLocked(loadLocked() + (songId to replacement)) } }

    private fun loadLocked(): Map<String, MediaMetadata> =
        replacements ?: read().also { replacements = it }

    private fun read(): Map<String, MediaMetadata> {
        if (!file.exists()) return emptyMap()
        return try {
            ObjectInputStream(file.inputStream().buffered()).use { input ->
                (input.readObject() as Map<*, *>).entries
                    .mapNotNull { (id, song) -> if (id is String && song is MediaMetadata) id to song else null }
                    .toMap()
            }
        } catch (e: Exception) {
            Timber.w(e, "Song replacements could not be read")
            emptyMap()
        }
    }

    private fun writeLocked(map: Map<String, MediaMetadata>) {
        replacements = map
        val temp = file.resolveSibling("${file.name}.tmp")
        try {
            ObjectOutputStream(temp.outputStream().buffered()).use { it.writeObject(HashMap(map)) }
            if (!temp.renameTo(file)) error("Could not replace ${file.name}")
        } catch (e: Exception) {
            temp.delete()
            Timber.w(e, "Song replacements could not be saved")
        }
    }
}

/** Looks for the same song under another id: official songs first, then videos. */
object SongReplacements {
    private const val MAX = 5
    private val VERSION_MARKER =
        Regex("\\b(live|remix|karaoke|cover|instrumental|acoustic|sped up|slowed|nightcore|8d|reverb)\\b", RegexOption.IGNORE_CASE)

    data class Candidate(
        val id: String,
        val title: String,
        val artists: List<String>,
        val durationSeconds: Int?,
    )

    suspend fun find(song: MediaMetadata): Result<List<SongItem>> =
        withContext(Dispatchers.IO) {
            try {
                val query = (listOf(song.title) + song.artists.take(1).map { it.name }).joinToString(" ")
                val songs = search(query, YouTube.SearchFilter.FILTER_SONG)
                val best = rank(song, songs)
                Result.success(best.ifEmpty { rank(song, search(query, YouTube.SearchFilter.FILTER_VIDEO)) })
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                Timber.w(e, "No replacement search for %s", song.id)
                Result.failure(e)
            }
        }

    private suspend fun search(query: String, filter: YouTube.SearchFilter): List<SongItem> =
        YouTube.search(query, filter).getOrThrow().items.filterIsInstance<SongItem>().filterNot { it.isPodcast }

    private fun rank(song: MediaMetadata, items: List<SongItem>): List<SongItem> {
        val byId = items.associateBy { it.id }
        val wanted = Candidate(song.id, song.title, song.artists.map { it.name }, song.duration.takeIf { it > 0 })
        return best(wanted, byId.values.map { Candidate(it.id, it.title, it.artists.map { a -> a.name }, it.duration) })
            .map { byId.getValue(it.id) }
    }

    /** Only candidates with the same title and artist; best first. */
    fun best(song: Candidate, candidates: List<Candidate>): List<Candidate> =
        candidates
            .filter { it.id != song.id }
            .mapNotNull { candidate -> score(song, candidate)?.let { candidate to it } }
            .sortedByDescending { it.second }
            .take(MAX)
            .map { it.first }

    /** null = a different song. */
    private fun score(song: Candidate, candidate: Candidate): Int? {
        val wantedTitle = ImportMatching.normalizeTitle(song.title).ifEmpty { song.title.lowercase().trim() }
        val title = ImportMatching.normalizeTitle(candidate.title).ifEmpty { candidate.title.lowercase().trim() }
        val artist = sameArtist(song, candidate)
        // Videos are often called "Artist - Title", on either side.
        val titleScore =
            when {
                title == wantedTitle -> 40
                " $title ".contains(" $wantedTitle ") || " $wantedTitle ".contains(" $title ") -> 20
                else -> return null
            }
        if (!artist && song.artists.isNotEmpty() && !namesArtist(song, candidate)) return null
        var score = titleScore + if (artist) 30 else 0
        val a = song.durationSeconds
        val b = candidate.durationSeconds
        if (a != null && b != null) {
            val difference = abs(a - b)
            score += if (difference <= 3) 20 else if (difference <= 10) 10 else if (difference > 45) -15 else 0
        }
        if (versions(song.title) != versions(candidate.title)) score -= 35
        return score
    }

    private fun versions(title: String): Set<String> =
        VERSION_MARKER.findAll(title).mapTo(HashSet()) { it.value.lowercase() }

    private fun names(candidate: Candidate): Set<String> =
        candidate.artists
            .flatMap { ImportMatching.splitArtists(it.removeSuffix(" - Topic")) }
            .map(ImportMatching::normalizeArtist)
            .filterTo(HashSet()) { it.isNotEmpty() }

    private fun sameArtist(song: Candidate, candidate: Candidate): Boolean =
        names(song).any { it in names(candidate) }

    /** The artist is named in the other one's title ("Artist - Title" uploads). */
    private fun namesArtist(song: Candidate, candidate: Candidate): Boolean =
        names(song).any { it in ImportMatching.normalizeArtist(candidate.title) } ||
            names(candidate).any { it in ImportMatching.normalizeArtist(song.title) }
}
