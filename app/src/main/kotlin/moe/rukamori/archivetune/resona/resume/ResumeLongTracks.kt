/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.resume

import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.Player
import kotlinx.coroutines.CoroutineDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.extensions.metadata
import java.io.File

/** What the settings say. */
data class ResumeSettings(
    val enabled: Boolean,
    /** Off while the listening history is paused: then no places are noted either. */
    val remember: Boolean,
)

/** Shown for a moment after going on. */
data class ResumeNotice(
    val mediaId: String,
    val positionMs: Long,
)

/**
 * Notes where long mixes and podcasts are stopped and goes on there when they are started again from
 * the beginning. Everything on the main thread except the file.
 */
class ResumeLongTracks(
    private val player: Player,
    private val scope: CoroutineScope,
    directory: File,
    settings: Flow<ResumeSettings>,
    /** False where somebody else decides about the position (Together, the recap). */
    private val mayResume: () -> Boolean,
) : Player.Listener {
    private val file = ResumePointFile(directory)
    private val fileDispatcher: CoroutineDispatcher = Dispatchers.IO.limitedParallelism(1)
    private var points: Map<String, ResumePoint> = emptyMap()
    private var current = ResumeSettings(enabled = false, remember = false)
    private val loading: Job

    /** Duration of the playing item; after a change the player only knows the next one's. */
    private var knownId: String? = null
    private var knownDurationMs = 0L
    private var tickJob: Job? = null
    private var resumeJob: Job? = null
    private var noticeJob: Job? = null

    private val _notice = MutableStateFlow<ResumeNotice?>(null)
    val notice = _notice.asStateFlow()

    init {
        loading =
            scope.launch {
                val stored = withContext(fileDispatcher) { file.read() }
                points = stored + points
            }
        scope.launch { settings.collect { current = it } }
    }

    fun startFromBeginning() {
        val shown = _notice.value ?: return
        _notice.value = null
        if (player.currentMediaItem?.mediaId == shown.mediaId) {
            forget(shown.mediaId)
            player.seekTo(0L)
        }
    }

    override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
        resumeJob?.cancel()
        if (_notice.value?.mediaId != mediaItem?.mediaId) _notice.value = null
        if (mediaItem == null || reason == Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT) return
        // Afterwards: whoever starts the item may still set a position or press play.
        resumeJob =
            scope.launch {
                loading.join()
                resume(mediaItem.mediaId, crossfading = reason == Player.MEDIA_ITEM_TRANSITION_REASON_AUTO)
            }
    }

    private fun resume(id: String, crossfading: Boolean) {
        val point = points[id] ?: return
        if (!current.enabled || !mayResume() || !player.playWhenReady || player.currentMediaItem?.mediaId != id) return
        // Started at a place of its own, for example a restored queue.
        if (player.currentPosition > if (crossfading) CROSSFADE_MS else START_MS) return
        val start = ResumeRules.startAt(point)
        player.seekTo(start)
        val notice = ResumeNotice(id, start)
        _notice.value = notice
        noticeJob?.cancel()
        noticeJob =
            scope.launch {
                delay(NOTICE_MS)
                _notice.compareAndSet(notice, null)
            }
    }

    override fun onIsPlayingChanged(isPlaying: Boolean) {
        tickJob?.cancel()
        note()
        if (!isPlaying) return
        tickJob =
            scope.launch {
                while (isActive) {
                    delay(TICK_MS)
                    note()
                }
            }
    }

    override fun onPositionDiscontinuity(oldPosition: Player.PositionInfo, newPosition: Player.PositionInfo, reason: Int) {
        val left = oldPosition.mediaItem ?: return
        if (left.mediaId != newPosition.mediaItem?.mediaId || reason == Player.DISCONTINUITY_REASON_REMOVE) {
            // Another item, or the same one started anew from a list.
            note(left, oldPosition.positionMs)
        } else if (
            reason == Player.DISCONTINUITY_REASON_SEEK &&
            oldPosition.positionMs >= ResumeRules.EDGE_MS &&
            newPosition.positionMs < ResumeRules.EDGE_MS
        ) {
            // Back to the start on purpose.
            forget(left.mediaId)
        }
    }

    /** Notes the place of the playing item. Also called before the service ends. */
    fun note() {
        val item = player.currentMediaItem ?: return
        player.duration.takeIf { it != C.TIME_UNSET && it > 0 }?.let {
            knownId = item.mediaId
            knownDurationMs = it
        }
        note(item, player.currentPosition)
    }

    private fun note(item: MediaItem, positionMs: Long) {
        if (!current.enabled || !current.remember) return
        val metadata = item.metadata
        val durationMs =
            if (knownId == item.mediaId) knownDurationMs else (metadata?.duration ?: 0).coerceAtLeast(0) * 1_000L
        update(
            ResumeRules.after(
                points = points,
                id = item.mediaId,
                positionMs = positionMs,
                durationMs = durationMs,
                isPodcast = metadata?.isPodcast == true,
                now = System.currentTimeMillis(),
            ),
        )
    }

    private fun forget(id: String) = update(points - id)

    private fun update(next: Map<String, ResumePoint>) {
        if (next == points) return
        points = next
        scope.launch(fileDispatcher) {
            loading.join()
            file.write(points)
        }
    }

    private companion object {
        const val START_MS = 3_000L
        const val CROSSFADE_MS = 15_000L
        const val TICK_MS = 10_000L
        const val NOTICE_MS = 8_000L
    }
}
