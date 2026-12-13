package moe.rukamori.archivetune.resona.history

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.BuildConfig
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.Event
import moe.rukamori.archivetune.db.entities.HistoryImportEntity
import moe.rukamori.archivetune.db.entities.ImportMatchEntity
import moe.rukamori.archivetune.db.entities.ListenSkip
import moe.rukamori.archivetune.history.HistoryImport
import moe.rukamori.archivetune.history.ImportMatching
import moe.rukamori.archivetune.history.ListenRules
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.models.toMediaMetadata
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import timber.log.Timber
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.coroutines.coroutineContext

/**
 * Round 18 point 3: history import (Settings › Listen history › Import history). Reads
 * Last.fm / Spotify / Google Takeout files or a Last.fm user's scrobbles, assigns every
 * entry to a song (ImportMatching: video ID, library, YouTube Music search; never a guess),
 * shows a preview and only then writes. Every import can be undone as a whole.
 * Runs inside [HistoryImportService] (foreground service) so it survives leaving the app.
 * Logs only counts, never titles.
 */
object HistoryImporter {
    sealed interface State {
        data object Idle : State

        data class Running(
            val phase: Phase,
            val done: Int,
            val total: Int,
        ) : State

        data class Preview(
            val plan: Plan,
        ) : State

        data object Importing : State

        data class Done(
            val events: Int,
            val skips: Int,
        ) : State

        data class Failed(
            val reason: Failure,
        ) : State
    }

    enum class Phase { READING, LASTFM_PAGES, MATCHING }

    enum class Failure { NO_ENTRIES, UNKNOWN_FORMAT, LASTFM_USER, LASTFM_KEY, NETWORK, OTHER }

    class Plan(
        val source: HistoryImport.Source,
        val label: String,
        val preview: ImportMatching.Preview,
        internal val rows: List<Row>,
        internal val newSongs: Map<String, MediaMetadata>,
    )

    data class Row(
        val songId: String,
        /** Local wall-clock time as stored in `event` (Converters: UTC epoch of the local time). */
        val time: LocalDateTime,
        val playedMs: Long?,
        val durationMs: Long?,
        val skipped: Boolean,
    )

    private val mutableState = MutableStateFlow<State>(State.Idle)
    val state: StateFlow<State> = mutableState.asStateFlow()

    fun reset() {
        if (state.value !is State.Running && state.value !is State.Importing) mutableState.value = State.Idle
    }

    private val http by lazy { OkHttpClient() }

    // ------------------------------------------------------------------ analysis

    suspend fun analyze(
        context: Context,
        database: MusicDatabase,
        uris: List<Uri>,
        lastFmUser: String?,
    ) {
        try {
            mutableState.value = State.Running(Phase.READING, 0, uris.size.coerceAtLeast(1))
            val (entries, source, label) =
                if (!lastFmUser.isNullOrBlank()) {
                    Triple(readLastFmUser(lastFmUser.trim()) ?: return, HistoryImport.Source.LASTFM, "Last.fm: ${lastFmUser.trim()}")
                } else {
                    readFiles(context, uris) ?: return
                }
            if (entries.isEmpty()) {
                mutableState.value = State.Failed(Failure.NO_ENTRIES)
                return
            }
            mutableState.value = State.Running(Phase.MATCHING, 0, 1)
            mutableState.value = State.Preview(match(database, entries, source, label))
            Timber.tag("HistoryImport").i("preview: %d entries", entries.size)
        } catch (e: kotlinx.coroutines.CancellationException) {
            mutableState.value = State.Idle
            throw e
        } catch (e: Throwable) {
            Timber.tag("HistoryImport").w(e, "analysis failed")
            mutableState.value = State.Failed(Failure.OTHER)
        }
    }

    private fun displayName(
        context: Context,
        uri: Uri,
    ): String =
        runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
                if (c.moveToFirst()) c.getString(0) else null
            }
        }.getOrNull() ?: uri.lastPathSegment.orEmpty()

    private suspend fun readFiles(
        context: Context,
        uris: List<Uri>,
    ): Triple<List<HistoryImport.Entry>, HistoryImport.Source, String>? =
        withContext(Dispatchers.IO) {
            val all = ArrayList<HistoryImport.Entry>()
            var source: HistoryImport.Source? = null
            val names = ArrayList<String>()
            uris.forEachIndexed { index, uri ->
                coroutineContext.ensureActive()
                mutableState.value = State.Running(Phase.READING, index, uris.size)
                val name = displayName(context, uri)
                val text = context.contentResolver.openInputStream(uri)?.use { it.readBytes().toString(Charsets.UTF_8) }.orEmpty()
                val format = HistoryImport.detect(name, text.take(4096))
                if (format == null) {
                    mutableState.value = State.Failed(Failure.UNKNOWN_FORMAT)
                    return@withContext null
                }
                source = source ?: HistoryImport.sourceOf(format)
                all += HistoryImport.parse(format, text, ZoneId.systemDefault()).entries
                names += name
            }
            val label = names.first() + if (names.size > 1) " +${names.size - 1}" else ""
            Triple(all.sortedBy { it.timeMs }, source ?: HistoryImport.Source.LASTFM, label)
        }

    /** All scrobbles of a public Last.fm profile (user.getRecentTracks, 200 per page). */
    private suspend fun readLastFmUser(user: String): List<HistoryImport.Entry>? =
        withContext(Dispatchers.IO) {
            val key = BuildConfig.LASTFM_API_KEY
            if (key.isBlank()) {
                mutableState.value = State.Failed(Failure.LASTFM_KEY)
                return@withContext null
            }
            val out = ArrayList<HistoryImport.Entry>()
            var page = 1
            var pages = 1
            while (page <= pages) {
                coroutineContext.ensureActive()
                mutableState.value = State.Running(Phase.LASTFM_PAGES, page - 1, pages)
                val url =
                    "https://ws.audioscrobbler.com/2.0/".toHttpUrl().newBuilder()
                        .addQueryParameter("method", "user.getrecenttracks")
                        .addQueryParameter("user", user)
                        .addQueryParameter("api_key", key)
                        .addQueryParameter("format", "json")
                        .addQueryParameter("limit", "200")
                        .addQueryParameter("page", page.toString())
                        .build()
                var body: String? = null
                for (attempt in 0 until 3) {
                    val result =
                        runCatching {
                            http.newCall(Request.Builder().url(url).header("User-Agent", "Resona").build()).execute().use { r ->
                                r.code to r.body.string()
                            }
                        }.getOrNull()
                    if (result != null && result.first == 404) {
                        mutableState.value = State.Failed(Failure.LASTFM_USER)
                        return@withContext null
                    }
                    if (result != null && result.first == 200) {
                        body = result.second
                        break
                    }
                    delay(1_000L * (attempt + 1))
                }
                if (body == null) {
                    mutableState.value = State.Failed(Failure.NETWORK)
                    return@withContext null
                }
                if (page == 1) pages = HistoryImport.lastFmTotalPages(body) ?: 1
                out += HistoryImport.parseLastFmJson(body).entries
                page++
                delay(200)
            }
            out.sortedBy { it.timeMs }
        }

    private fun localTime(utcMs: Long): LocalDateTime = LocalDateTime.ofInstant(Instant.ofEpochMilli(utcMs), ZoneId.systemDefault())

    private fun LocalDateTime.storedMs(): Long = toInstant(ZoneOffset.UTC).toEpochMilli()

    private suspend fun match(
        database: MusicDatabase,
        entries: List<HistoryImport.Entry>,
        source: HistoryImport.Source,
        label: String,
    ): Plan {
        val newSongs = LinkedHashMap<String, MediaMetadata>()
        val songIdByEntry = arrayOfNulls<String>(entries.size)
        val durations = HashMap<String, Long?>()

        // 1. Video IDs (Takeout): taken directly; songs not in the database get a row.
        val videoIds = entries.mapNotNull { it.videoId }.distinct()
        val known = HashSet<String>()
        videoIds.chunked(500).forEach { known += database.existingSongIds(it) }
        entries.forEachIndexed { i, e ->
            val id = e.videoId ?: return@forEachIndexed
            songIdByEntry[i] = id
            if (id !in known && id !in newSongs) {
                newSongs[id] =
                    MediaMetadata(
                        id = id,
                        title = e.title.ifBlank { id },
                        artists = listOfNotNull(e.artist.takeIf { it.isNotBlank() }?.let { MediaMetadata.Artist(null, it) }),
                        duration = -1,
                        thumbnailUrl = "https://i.ytimg.com/vi/$id/hqdefault.jpg",
                    )
            }
        }

        // 2. Title/artist (Last.fm, Spotify): library first, then YouTube Music search, cached.
        val groups = entries.withIndex().filter { it.value.videoId == null }.groupBy { ImportMatching.key(it.value.title, it.value.artist) }
        if (groups.isNotEmpty()) {
            val library =
                database.allSongsOnce().groupBy { ImportMatching.normalizeTitle(it.song.title) }
            var done = 0
            var failuresInRow = 0
            for ((key, members) in groups) {
                coroutineContext.ensureActive()
                mutableState.value = State.Running(Phase.MATCHING, done++, groups.size)
                val sample = members.first().value
                val duration = sample.durationMs
                val cached = database.importMatch(key)
                val retryAfter = System.currentTimeMillis() - 7L * 24 * 3600 * 1000
                var songId: String? = null
                if (cached != null && (cached.songId != null || cached.checkedAt > retryAfter)) {
                    songId = cached.songId
                } else {
                    val local =
                        library[ImportMatching.normalizeTitle(sample.title)].orEmpty().map { s ->
                            ImportMatching.Candidate(s.id, s.song.title, s.artists.map { it.name }, s.song.duration.takeIf { it > 0 })
                        }
                    songId = ImportMatching.pick(sample.title, sample.artist, duration, local)?.id
                    var searched = true
                    if (songId == null) {
                        val result = search(sample.title, sample.artist)
                        if (result == null) {
                            searched = false
                            failuresInRow++
                            if (failuresInRow >= 5) throw IllegalStateException("search unavailable")
                        } else {
                            failuresInRow = 0
                            val hit =
                                ImportMatching.pick(
                                    sample.title,
                                    sample.artist,
                                    duration,
                                    result.map { ImportMatching.Candidate(it.id, it.title, it.artists.map { a -> a.name }, it.duration) },
                                )
                            if (hit != null) {
                                songId = hit.id
                                result.first { it.id == hit.id }.let { item ->
                                    if (database.existingSongIds(listOf(item.id)).isEmpty()) newSongs[item.id] = item.toMediaMetadata()
                                }
                            }
                        }
                        delay(120)
                    }
                    if (searched) database.upsert(ImportMatchEntity(key, songId, System.currentTimeMillis()))
                }
                if (songId != null) members.forEach { songIdByEntry[it.index] = songId }
            }
        }

        // 3. Song lengths for the "skipped" rule and the listening time.
        val ids = songIdByEntry.filterNotNull().distinct()
        ids.chunked(500).forEach { chunk ->
            database.songsByIdsOnce(chunk).forEach { durations[it.id] = it.song.duration.takeIf { d -> d > 0 }?.times(1000L) }
        }
        newSongs.values.forEach { durations[it.id] = it.duration.takeIf { d -> d > 0 }?.times(1000L) }

        // 4. Duplicates against the history and inside the file.
        val existing =
            database.eventTimes().groupBy({ it.songId }, { it.timestamp.storedMs() }).mapValues { it.value.sorted() }
        val matchedIdx = entries.indices.filter { songIdByEntry[it] != null }
        val planned = matchedIdx.map { songIdByEntry[it]!! to localTime(entries[it].timeMs).storedMs() }
        val keep = ImportMatching.dedupe(existing, planned).map { matchedIdx[it] }
        val rows =
            keep.map { i ->
                val e = entries[i]
                val id = songIdByEntry[i]!!
                Row(id, localTime(e.timeMs), e.playedMs, durations[id], e.skipped)
            }
        val unmatched =
            entries.indices.filter { songIdByEntry[it] == null }
                .groupingBy { entries[it].title to entries[it].artist }.eachCount()
                .entries.sortedByDescending { it.value }
                .map { Triple(it.key.first, it.key.second, it.value) }
        val preview =
            ImportMatching.Preview(
                total = entries.size,
                matched = matchedIdx.size,
                duplicates = matchedIdx.size - keep.size,
                firstMs = entries.minOfOrNull { it.timeMs },
                lastMs = entries.maxOfOrNull { it.timeMs },
                unmatched = unmatched,
            )
        val usedSongs = rows.map { it.songId }.toSet()
        return Plan(source, label, preview, rows, newSongs.filterKeys { it in usedSongs })
    }

    /** YouTube Music song search; null on network trouble (not cached then). */
    private suspend fun search(
        title: String,
        artist: String,
    ): List<SongItem>? =
        withContext(Dispatchers.IO) {
            YouTube.search("$title $artist", YouTube.SearchFilter.FILTER_SONG, useAccountContext = false)
                .getOrNull()?.items?.filterIsInstance<SongItem>()?.filter { !it.isPodcast }?.take(8)
        }

    // ------------------------------------------------------------------ writing

    suspend fun commit(database: MusicDatabase) {
        val plan = (state.value as? State.Preview)?.plan ?: return
        mutableState.value = State.Importing
        try {
            val (events, skips) =
                withContext(Dispatchers.IO) {
                    database.withTransaction {
                        plan.newSongs.values.forEach { insert(it) }
                        val importId =
                            insert(
                                HistoryImportEntity(
                                    source = plan.source.key,
                                    label = plan.label,
                                    createdAt = LocalDateTime.now(),
                                    eventCount = 0,
                                    skipCount = 0,
                                    firstTimestamp = plan.rows.minOfOrNull { it.time },
                                    lastTimestamp = plan.rows.maxOfOrNull { it.time },
                                ),
                            )
                        val eventRows = ArrayList<Event>()
                        val skipRows = ArrayList<ListenSkip>()
                        for (r in plan.rows) {
                            val source = ListenRules.sourceOf(r.songId)
                            if (r.playedMs != null && r.playedMs < HistoryImport.IMPORT_SKIP_MS) {
                                skipRows += ListenSkip(songId = r.songId, timestamp = r.time, playTime = r.playedMs, durationMs = r.durationMs, source = source, importId = importId)
                            } else {
                                val played = r.playedMs ?: r.durationMs ?: 0L
                                val skipped = r.skipped || (r.playedMs != null && ListenRules.isSkipped(r.playedMs, r.durationMs))
                                eventRows += Event(songId = r.songId, timestamp = r.time, playTime = played, source = source, durationMs = r.durationMs, skipped = skipped, importId = importId)
                            }
                        }
                        eventRows.chunked(1_000).forEach { insertEvents(it) }
                        skipRows.chunked(1_000).forEach { insertSkips(it) }
                        updateHistoryImportCounts(importId, eventRows.size, skipRows.size)
                        eventRows.size to skipRows.size
                    }
                }
            Timber.tag("HistoryImport").i("imported: %d plays, %d skips", events, skips)
            mutableState.value = State.Done(events, skips)
        } catch (e: Throwable) {
            Timber.tag("HistoryImport").w(e, "import failed")
            mutableState.value = State.Failed(Failure.OTHER)
        }
    }

    suspend fun undo(
        database: MusicDatabase,
        importId: Long,
    ) = withContext(Dispatchers.IO) {
        database.withTransaction {
            deleteImportedEvents(importId)
            deleteImportedSkips(importId)
            deleteHistoryImport(importId)
        }
    }
}
