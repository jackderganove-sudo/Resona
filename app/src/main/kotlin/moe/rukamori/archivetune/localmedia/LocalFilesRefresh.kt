/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.localmedia

import android.content.Context
import android.os.Build
import android.os.SystemClock
import android.provider.MediaStore
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Looks for new music files each time Resona is opened, so that a new lossless file counts and plays
 * without visiting the local songs. The full scan reads the tags of every file, so it only runs if the
 * list of files has something new or changed. Files that are only gone (a card that is not mounted yet)
 * don't start one: it would take their songs out of the library.
 */
@Singleton
class LocalFilesRefresh
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val scanLocalMusic: ScanLocalMusicUseCase,
        private val foldersRepository: LocalMusicFoldersRepository,
        private val mediaIndexer: LocalMediaIndexer,
    ) {
        private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        private val prefs by lazy { context.getSharedPreferences("resona_local_files", Context.MODE_PRIVATE) }
        private var job: Job? = null
        private var checkedAt = 0L

        fun onForeground() {
            if (job?.isActive == true) return
            if (checkedAt != 0L && SystemClock.elapsedRealtime() - checkedAt < PAUSE_MS) return
            job =
                scope.launch {
                    try {
                        // The first screen and a restored queue come first.
                        delay(START_DELAY_MS)
                        check()
                        checkedAt = SystemClock.elapsedRealtime()
                    } catch (cancelled: CancellationException) {
                        throw cancelled
                    } catch (error: Exception) {
                        Timber.tag("LocalFilesRefresh").w(error, "Check for new files failed")
                    }
                }
        }

        private suspend fun check() {
            val config = scanLocalMusic.currentConfiguration()
            val allowed = scanLocalMusic.readAccess().hasMediaPermission
            if (!config.autoScanEnabled || (config.requiresMediaPermission && !allowed)) return
            if (allowed && config.requiresMediaPermission) mediaIndexer.indexMissingAudio()
            val files = files(config, allowed)
            val known = prefs.getStringSet(KEY_FILES, null)
            if (known != null && !hasNewFiles(known, files)) return
            scanLocalMusic(config)
            prefs.edit().putStringSet(KEY_FILES, files).apply()
        }

        /** Every music file the scan would look at, with size and date, plus the settings that choose them. */
        @Suppress("DEPRECATION")
        private suspend fun files(
            config: LocalSongScanConfig,
            mediaStore: Boolean,
        ): Set<String> {
            val included = config.sanitizedIncludedFolders.map { LocalMusicFolder.fromEntry(it) }
            val excluded = config.sanitizedExcludedFolders.map { LocalMusicFolder.fromEntry(it) }
            val files =
                hashSetOf(
                    "settings ${config.sanitizedMinimumDurationSeconds} ${config.sanitizedIncludedFolders.sorted()} ${config.sanitizedExcludedFolders.sorted()}",
                )
            if (mediaStore) {
                val withVolume = Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q
                val columns =
                    listOf(
                        MediaStore.Audio.Media._ID,
                        MediaStore.Audio.Media.SIZE,
                        MediaStore.Audio.Media.DATE_MODIFIED,
                        MediaStore.Audio.Media.DISPLAY_NAME,
                        MediaStore.Audio.Media.MIME_TYPE,
                        MediaStore.MediaColumns.DATA,
                    ) + if (withVolume) listOf(MediaStore.MediaColumns.RELATIVE_PATH, MediaStore.MediaColumns.VOLUME_NAME) else emptyList()
                context.contentResolver
                    .query(MediaStore.Audio.Media.EXTERNAL_CONTENT_URI, columns.toTypedArray(), "${MediaStore.Audio.Media.SIZE} > 0", null, null)
                    ?.use {
                        while (it.moveToNext()) {
                            val folder =
                                LocalMusicFolder.fromMediaStore(
                                    if (withVolume) it.getString(6) else null,
                                    it.getString(5),
                                    if (withVolume) it.getString(7) else null,
                                )
                            if (included.isNotEmpty() && included.none { entry -> entry.contains(folder) }) continue
                            if (excluded.any { entry -> entry.contains(folder) }) continue
                            if (!SupportedLocalAudio.isSupported(it.getString(3), it.getString(4))) continue
                            files += "${it.getLong(0)} ${it.getLong(1)} ${it.getLong(2)}"
                        }
                    }
            }
            for (tree in config.sanitizedIncludedFolders.mapNotNull { LocalMusicFolder.treeUri(it) }) {
                foldersRepository.audioDocuments(tree, excluded).forEach { files += "${it.uri} ${it.sizeBytes} ${it.dateModifiedSeconds}" }
            }
            return files
        }

        internal companion object {
            private const val KEY_FILES = "files"
            private const val START_DELAY_MS = 3_000L
            private const val PAUSE_MS = 60_000L

            fun hasNewFiles(
                known: Set<String>,
                now: Set<String>,
            ): Boolean = !known.containsAll(now)
        }
    }
