/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.lossless

import android.content.Context
import android.net.Uri
import android.util.LruCache
import androidx.core.net.toUri
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.conflate
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.transform
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.FormatEntity
import moe.rukamori.archivetune.db.entities.Song
import moe.rukamori.archivetune.history.LosslessMatching
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.resona.sources.isOtherSourceMediaId
import moe.rukamori.archivetune.utils.isLocalMediaId
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

internal fun Song.toLosslessFile() =
    LosslessMatching.LocalFile(
        id = id,
        title = song.title,
        artists = artists.map { it.name },
        durationSeconds = song.duration,
        lossless = format?.let { LosslessMatching.isLossless(it.mimeType, it.contentLength, song.duration) } == true,
    )

/**
 * Plays the imported lossless file of a YouTube song wherever the song is started. Only the audio is
 * swapped: the queue item keeps its id, so likes, history, lyrics and playlists stay with the song.
 */
@OptIn(ExperimentalCoroutinesApi::class)
@Singleton
class LosslessFiles
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val database: MusicDatabase,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)

        /** Queue items as they get prepared: songs from search or radio may not be in the database yet. */
        private val queued = LruCache<String, MediaMetadata>(QUEUED_SONGS)
        private val failed: MutableSet<String> = ConcurrentHashMap.newKeySet()

        /** Song id → file id of the songs whose file is opened instead of the stream. */
        private val playing = MutableStateFlow<Map<String, String>>(emptyMap())

        /** Null until the imported files are known. */
        private val index: StateFlow<LosslessMatching.Index?> =
            database
                .localSongs()
                .conflate()
                // The query runs again on every change of the song table.
                .transform { files ->
                    emit(files.map { it.toLosslessFile() }.filter { it.lossless })
                    delay(REFRESH_MS)
                }.distinctUntilChanged()
                .map { LosslessMatching.Index(it) }
                .stateIn(scope, SharingStarted.Eagerly, null)

        fun remember(metadata: MediaMetadata?) {
            if (metadata != null) queued.put(metadata.id, metadata)
        }

        /** Waits until the imported files are known, for work that must not miss any (the PS5 stick). */
        suspend fun awaitFiles() {
            index.first { it != null }
        }

        /** Id of the file to play instead of [mediaId], or null. Not for the main thread. */
        fun find(mediaId: String): String? {
            if (mediaId in failed || mediaId.isLocalMediaId() || mediaId.isOtherSourceMediaId()) return null
            val files =
                index.value ?: runBlocking { withTimeoutOrNull(INDEX_TIMEOUT_MS) { index.first { it != null } } } ?: return null
            val wanted =
                queued.get(mediaId)?.takeUnless { it.isPodcast }?.let {
                    LosslessMatching.Wanted(it.title, it.artists.map { artist -> artist.name }, it.duration, it.isMusicVideo)
                } ?: runBlocking { database.song(mediaId).first() }?.takeUnless { it.song.isPodcast }?.let {
                    LosslessMatching.Wanted(it.song.title, it.artists.map { artist -> artist.name }, it.song.duration, it.song.isMusicVideo)
                } ?: return null
            return files.match(wanted).takeIf { it.state == LosslessMatching.State.LOSSLESS }?.fileId
        }

        /** The readable file for a playback of [mediaId] that starts now, or null for the usual source. */
        fun open(mediaId: String): Uri? {
            val file = find(mediaId)?.takeIf(::isReadable)
            playing.update { map ->
                when {
                    file == null -> map - mediaId
                    else -> (map - mediaId).entries.toList().takeLast(MAX_PLAYING).associate { it.key to it.value } + (mediaId to file)
                }
            }
            return file?.toUri()
        }

        fun isPlaying(mediaId: String): Boolean = mediaId in playing.value

        /** The file could not be played: the stream is used until the app restarts. */
        fun markFailed(mediaId: String) {
            failed += mediaId
            playing.update { it - mediaId }
        }

        /**
         * Format of what is really playing for [mediaId]: that of the file if it stands in. The loudness
         * stays that of the song, so that normalization keeps the volume even between songs.
         */
        fun format(mediaId: String?): Flow<FormatEntity?> {
            if (mediaId == null) return database.format(null)
            return playing.map { it[mediaId] }.distinctUntilChanged().flatMapLatest { file ->
                val source = file ?: mediaId
                combine(
                    database.format(source),
                    database.format(mediaId),
                    database.song(source).map { it?.song?.duration ?: 0 }.distinctUntilChanged(),
                ) { format, own, duration ->
                    format?.copy(
                        id = mediaId,
                        bitrate = PlayingQuality.bitrate(format.bitrate, format.contentLength, duration),
                        loudnessDb = format.loudnessDb ?: own?.loudnessDb,
                        perceptualLoudnessDb = format.perceptualLoudnessDb ?: own?.perceptualLoudnessDb,
                        playbackUrl = own?.playbackUrl,
                    )
                }.distinctUntilChanged()
            }
        }

        fun isReadable(file: String): Boolean =
            runCatching { context.contentResolver.openFileDescriptor(file.toUri(), "r")?.use { true } }.getOrNull() == true

        private companion object {
            const val QUEUED_SONGS = 2_000
            const val MAX_PLAYING = 32
            const val REFRESH_MS = 3_000L
            const val INDEX_TIMEOUT_MS = 1_500L
        }
    }
