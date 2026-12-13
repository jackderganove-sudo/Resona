/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.sources

import androidx.media3.common.MediaItem
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.playback.queues.Queue
import moe.rukamori.archivetune.resona.radio.RadioNoRepeat
import moe.rukamori.archivetune.sources.SourceItem

/**
 * Round 17: a Mixcloud mix with radio after it. The radio takes popular mixes of the
 * seed's tags (only metadata; each mix's stream is resolved when it plays) and follows
 * "radio without repeats": mixes played recently or already queued never come back.
 */
class MixcloudRadioQueue(
    private val seed: SourceItem,
    private val title: String? = null,
) : Queue {
    override val preloadItem: MediaMetadata = seed.toMediaMetadata()
    override val isRadio: Boolean = true

    private val queued = linkedSetOf(ResonaSources.mediaIdFor(seed))
    private var seedKey = seed.key
    private var exhausted = false

    override suspend fun getInitialStatus(): Queue.Status =
        Queue.Status(title ?: seed.title, listOf(preloadItem.toMediaItem()), 0)

    override fun hasNextPage(): Boolean = !exhausted

    override suspend fun nextPage(): List<MediaItem> {
        val blocked = RadioNoRepeat.blockedNow(RadioNoRepeat.Config())
        repeat(RadioNoRepeat.MAX_RELOADS) {
            val related = runCatching { ResonaSources.mixcloud.related(seedKey, limit = 20) }.getOrDefault(emptyList())
            val fresh = RadioNoRepeat.fresh(
                candidates = related,
                id = { ResonaSources.mediaIdFor(it) },
                blocked = blocked,
                alreadyQueued = queued,
            )
            if (fresh.isNotEmpty()) {
                fresh.forEach { queued += ResonaSources.mediaIdFor(it) }
                seedKey = fresh.last().key
                return fresh.map { it.toMediaMetadata().toMediaItem() }
            }
            seedKey = related.lastOrNull()?.key ?: return@repeat
        }
        exhausted = true
        return emptyList()
    }
}

/** Plays one item list (e.g. a DJ's mixes) starting at [startIndex], without radio. */
fun mixcloudListQueue(items: List<SourceItem>, startIndex: Int, title: String?) =
    moe.rukamori.archivetune.playback.queues.ListQueue(
        title = title,
        items = items.map { it.toMediaMetadata().toMediaItem() },
        startIndex = startIndex,
    )
