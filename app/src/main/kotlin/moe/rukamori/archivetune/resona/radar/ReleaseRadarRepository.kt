/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.radar

import android.content.Context
import android.util.AtomicFile
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.constants.HideExplicitKey
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.ArtistEntity
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.getAsync
import moe.rukamori.archivetune.utils.reportException
import java.io.File
import java.io.FileNotFoundException
import java.time.LocalDate
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

data class RadarProgress(val done: Int, val total: Int)

/** Checks the artists for new releases and keeps the result in filesDir/resona/release-radar.json. */
@Singleton
class ReleaseRadarRepository
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val database: MusicDatabase,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val json = Json { ignoreUnknownKeys = true }
        private val file = AtomicFile(File(context.filesDir, "resona/release-radar.json"))
        private val stateLock = Mutex()
        private val checkLock = Any()
        private var running: Deferred<Boolean>? = null

        private val _state = MutableStateFlow<RadarState?>(null)

        /** Null until the file was read. */
        val state: StateFlow<RadarState?> = _state.asStateFlow()

        private val _progress = MutableStateFlow<RadarProgress?>(null)

        /** Null while no check runs. */
        val progress: StateFlow<RadarProgress?> = _progress.asStateFlow()

        private val _failed = MutableStateFlow(false)

        /** The last check could not read anything. */
        val failed: StateFlow<Boolean> = _failed.asStateFlow()

        init {
            scope.launch { load() }
        }

        private suspend fun load(): RadarState =
            stateLock.withLock {
                _state.value ?: read().also { _state.value = it }
            }

        private fun read(): RadarState =
            try {
                json.decodeFromString(file.readFully().decodeToString())
            } catch (_: FileNotFoundException) {
                RadarState()
            } catch (exception: Exception) {
                reportException(exception)
                RadarState()
            }

        private suspend fun change(transform: (RadarState) -> RadarState) {
            load()
            stateLock.withLock {
                val old = _state.value ?: RadarState()
                val new = transform(old)
                if (new == old) return
                val output = file.startWrite()
                try {
                    output.write(json.encodeToString(new).encodeToByteArray())
                    file.finishWrite(output)
                } catch (exception: Exception) {
                    file.failWrite(output)
                    throw exception
                }
                _state.value = new
            }
        }

        suspend fun checkIfStale() {
            if (ReleaseRadar.isDue(load(), followed().map { it.id }.toSet(), System.currentTimeMillis())) check()
        }

        private suspend fun followed(): List<ArtistEntity> = database.artistsBookmarkedByPlayTimeAsc().first().map { it.artist }.reversed()

        /** False when nothing could be read. Callers share a running check; leaving the page does not stop it. */
        suspend fun check(): Boolean =
            synchronized(checkLock) {
                running?.takeIf { it.isActive } ?: scope.async { runCheck() }.also { running = it }
            }.await()

        fun markNotified(ids: Set<String>) = changeLater { release -> if (release.id in ids) release.copy(notified = true) else release }

        /** The page was opened: nothing on it needs a notification any more. */
        fun markAllNotified() = changeLater { it.copy(notified = true) }

        /** The page was left: the "New" marks go. */
        fun markSeen() = changeLater { it.copy(isNew = false) }

        private fun changeLater(transform: (RadarRelease) -> RadarRelease) {
            scope.launch {
                try {
                    change { state -> state.copy(releases = state.releases.map(transform)) }
                } catch (exception: CancellationException) {
                    throw exception
                } catch (exception: Exception) {
                    reportException(exception)
                }
            }
        }

        private suspend fun runCheck(): Boolean =
            try {
                _failed.value = false
                val success = checkArtists()
                _failed.value = !success
                success
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                reportException(exception)
                _failed.value = true
                false
            } finally {
                _progress.value = null
            }

        private suspend fun checkArtists(): Boolean {
            val before = load()
            val today = LocalDate.now()
            val blocked = database.getBlockedArtistIds().toSet()
            val hideExplicit = context.dataStore.getAsync(HideExplicitKey, false)
            val since = System.currentTimeMillis() - MOST_PLAYED_DAYS * 24 * 60 * 60 * 1000
            val followed = followed()
            val artists =
                ReleaseRadar.pickArtists(
                    mostPlayed = database.mostPlayedArtists(since, limit = MOST_PLAYED).first().map { it.artist },
                    followed = followed,
                    id = ArtistEntity::id,
                ).filter { it.id !in blocked && !it.isLocal }

            val lookup = Lookup(before, today, hideExplicit)
            val failuresInARow = AtomicInteger()
            _progress.value = RadarProgress(0, artists.size)
            val upcoming =
                coroutineScope {
                    val announced =
                        async {
                            try {
                                ReleaseRadar.matchUpcoming(ReleaseRadarSource.announced(), artists.associate { it.id to it.name }, today)
                            } catch (exception: CancellationException) {
                                throw exception
                            } catch (_: Exception) {
                                // The radar works without the preview.
                                null
                            }
                        }
                    val gate = Semaphore(PARALLEL)
                    artists
                        .map { artist ->
                            async {
                                gate.withPermit {
                                    // Offline or refused by YouTube: do not try the other hundred too.
                                    if (failuresInARow.get() < GIVE_UP_AFTER) {
                                        try {
                                            lookup.read(artist)
                                            failuresInARow.set(0)
                                        } catch (exception: CancellationException) {
                                            throw exception
                                        } catch (_: Exception) {
                                            failuresInARow.incrementAndGet()
                                        }
                                    }
                                }
                                _progress.update { it?.copy(done = it.done + 1) }
                            }
                        }.awaitAll()
                    announced.await()
                }
            if (artists.isNotEmpty() && lookup.readArtists.isEmpty()) return false

            change { current ->
                ReleaseRadar.merge(
                    old = current,
                    found = lookup.found.values.toList(),
                    foundOld = lookup.old.keys.toSet(),
                    readArtists = lookup.readArtists.keys.toSet(),
                    blockedArtists = blocked,
                    upcoming = upcoming,
                    artistCount = if (artists.isEmpty()) 0 else lookup.readArtists.size,
                    today = today,
                    now = System.currentTimeMillis(),
                ).copy(followedArtists = followed.map { it.id }.toSet())
            }
            return true
        }

        /** Reads one artist after the other and looks up the day of each release not seen before. */
        private class Lookup(
            before: RadarState,
            private val today: LocalDate,
            private val hideExplicit: Boolean,
        ) {
            private val known = before.releases.map { it.id }.toSet()
            private val knownOld = before.oldReleases
            private val oldest = ReleaseRadar.oldestDay(today)
            val found = ConcurrentHashMap<String, RadarRelease>()
            val old = ConcurrentHashMap<String, Unit>()
            val readArtists = ConcurrentHashMap<String, Unit>()

            suspend fun read(artist: ArtistEntity) {
                val shelves =
                    YouTube
                        .artist(artist.id)
                        .getOrThrow()
                        .sections
                        .map { section -> section.items.filterIsInstance<AlbumItem>() }
                        .filter { it.isNotEmpty() }
                // YouTube sometimes leaves all albums out. That says nothing about the artist.
                if (shelves.isEmpty()) return
                shelves.forEach { shelf -> readShelf(artist, shelf) }
                readArtists[artist.id] = Unit
            }

            /** Albums or singles, newest first. */
            private suspend fun readShelf(
                artist: ArtistEntity,
                shelf: List<AlbumItem>,
            ) {
                var tooOld = 0
                shelf
                    .filter { ReleaseRadar.mayBeRecent(it.year, today) && !(hideExplicit && it.explicit) }
                    // The same single as a clean and an explicit version.
                    .groupBy { ReleaseRadar.normalize(it.title) }
                    .map { (_, versions) -> versions.firstOrNull { it.explicit } ?: versions.first() }
                    .take(MAX_LOOKUPS)
                    .forEach { album ->
                        if (tooOld >= STOP_AFTER_OLD) return
                        when {
                            album.id in known || found.containsKey(album.id) -> tooOld = 0
                            album.id in knownOld || old.containsKey(album.id) -> tooOld++
                            else -> {
                                val release = lookUp(artist, album) ?: return@forEach
                                if (release.releasedOn < oldest.toEpochDay()) {
                                    old[album.id] = Unit
                                    tooOld++
                                } else {
                                    found[album.id] = release
                                    tooOld = 0
                                }
                            }
                        }
                    }
            }

            /** Null when YouTube names no day; the next check tries again. */
            private suspend fun lookUp(
                artist: ArtistEntity,
                album: AlbumItem,
            ): RadarRelease? {
                val songs = YouTube.album(album.browseId).getOrThrow().songs
                // An album can open with a single from months ago, so its last song counts too.
                val day =
                    listOfNotNull(songs.firstOrNull()?.id, songs.lastOrNull()?.id)
                        .distinct()
                        .mapNotNull { ReleaseRadarSource.releaseDate(it, today) }
                        .maxOrNull() ?: return null
                return RadarRelease(
                    id = album.id,
                    playlistId = album.playlistId,
                    title = album.title,
                    artistId = artist.id,
                    artistName = artist.name,
                    thumbnail = album.thumbnail,
                    explicit = album.explicit,
                    type = ReleaseRadar.typeOf(songs.size),
                    releasedOn = day.toEpochDay(),
                )
            }
        }

        private companion object {
            const val MOST_PLAYED = 40
            const val MOST_PLAYED_DAYS = 180L
            const val PARALLEL = 2
            const val GIVE_UP_AFTER = 8
            const val MAX_LOOKUPS = 8
            const val STOP_AFTER_OLD = 2
        }
    }
