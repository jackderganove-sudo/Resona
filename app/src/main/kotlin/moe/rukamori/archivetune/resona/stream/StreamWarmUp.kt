/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.stream

import android.content.Context
import android.net.ConnectivityManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.first
import moe.rukamori.archivetune.constants.AudioQuality
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.innertube.PlaybackAuthState
import moe.rukamori.archivetune.playback.stream.AudioStreamRequest
import moe.rukamori.archivetune.playback.stream.ResolveAudioStreamUseCase
import moe.rukamori.archivetune.playback.stream.StreamPurpose
import moe.rukamori.archivetune.utils.isLowDataModeActive
import timber.log.Timber
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Resona: signed in, YouTube can refuse the links of the first token generators after an app
 * start. That only shows when a stream is looked up, so the first song paid for it (Pixel,
 * 23.12.2026: three generators refused, 6.2 s; the songs after it 0.6 to 1.2 s). Looking up
 * recently played songs right after the start moves that search into the background. Only the
 * link is resolved: nothing is played, downloaded or reported to the listening history.
 */
@Singleton
class StreamWarmUp
    @Inject
    constructor(
        @ApplicationContext private val context: Context,
        private val database: MusicDatabase,
        private val resolveAudioStream: ResolveAudioStreamUseCase,
    ) {
        suspend fun run(authState: PlaybackAuthState) {
            if (!authState.hasLoginCookie || !isOnline() || context.isLowDataModeActive()) return
            val recentIds = database.recentSongs(RECENT_SONGS).first().map { it.id }
            val warm =
                warmUp(
                    mediaIds = candidates(recentIds),
                    resolve = { mediaId ->
                        resolveAudioStream.preload(
                            AudioStreamRequest(
                                mediaId = mediaId,
                                quality = AudioQuality.AUTO,
                                networkMetered = false,
                                purpose = StreamPurpose.PLAYBACK,
                                authState = authState,
                                allowModules = false,
                            ),
                        )
                    },
                    cameFromRuntime = resolveAudioStream::cameFromRuntime,
                )
            Timber.tag(TAG).d("Stream warm-up finished, tokens accepted=%s", warm)
        }

        private fun isOnline(): Boolean =
            context.getSystemService(ConnectivityManager::class.java)?.activeNetwork != null

        internal companion object {
            private const val TAG = "StreamWarmUp"
            private const val RECENT_SONGS = 10
            private const val MAX_SONGS = 2
            private val YOUTUBE_ID = Regex("[A-Za-z0-9_-]{11}")

            fun candidates(recentIds: List<String>): List<String> =
                recentIds.filter { YOUTUBE_ID.matches(it) }.take(MAX_SONGS)

            /**
             * Looks up one song after the other until the runtime delivered a link, which means
             * that YouTube accepted a token generator. Returns whether that happened.
             */
            suspend fun warmUp(
                mediaIds: List<String>,
                resolve: suspend (String) -> Unit,
                cameFromRuntime: (String) -> Boolean,
            ): Boolean {
                for (mediaId in mediaIds) {
                    try {
                        resolve(mediaId)
                        if (cameFromRuntime(mediaId)) return true
                    } catch (cancellation: CancellationException) {
                        throw cancellation
                    } catch (failure: Exception) {
                        Timber.tag(TAG).w(failure, "Stream warm-up failed for %s", mediaId)
                    }
                }
                return false
            }
        }
    }
