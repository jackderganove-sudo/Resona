/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.queue

import android.os.Bundle
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.media3.common.MediaItem
import androidx.media3.common.Timeline
import androidx.media3.exoplayer.ExoPlayer
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.extensions.getQueueWindows
import moe.rukamori.archivetune.extensions.metadata
import moe.rukamori.archivetune.extensions.toMediaItem
import moe.rukamori.archivetune.playback.isQueueRecommendation
import moe.rukamori.archivetune.playback.queueEntryId
import moe.rukamori.archivetune.playback.withQueueEntry
import moe.rukamori.archivetune.resona.party.isPartyWish
import moe.rukamori.archivetune.resona.similar.SimilarSongs
import moe.rukamori.archivetune.resona.sources.isOtherSourceMediaId
import moe.rukamori.archivetune.utils.isLocalMediaId
import timber.log.Timber
import java.util.UUID
import kotlin.random.Random

/** Extras switch: the guest DJ is offered in the queue and in the shuffle menu. */
val GuestDjFeatureKey = booleanPreferencesKey("resona_guest_dj")

/** The guest DJ is playing along; stays on for the next playlists too. Starts off. */
val GuestDjOnKey = booleanPreferencesKey("resona_guest_dj_on")

private const val GUEST = "resona.queue.guest_dj"

/** Slipped in by the guest DJ, not part of the playlist. */
internal val MediaItem.isGuestDjSong: Boolean
    get() = mediaMetadata.extras?.getBoolean(GUEST, false) == true

internal fun MediaItem.withGuestDj(): MediaItem =
    buildUpon()
        .setMediaMetadata(
            mediaMetadata
                .buildUpon()
                .setExtras(Bundle(mediaMetadata.extras ?: Bundle()).apply { putBoolean(GUEST, true) })
                .build(),
        ).build()

/** When and with what the guest DJ steps in. Pure, so it can be tested. */
object GuestDjRules {
    /** Own songs between two guests. */
    const val EVERY = 3

    /** How many songs ahead guests are already picked. */
    const val AHEAD = 6

    private const val CHOICES = 8
    private const val MIN_SECONDS = 60
    private const val MAX_SECONDS = 600

    enum class Kind {
        OWN,
        GUEST,
        SUGGESTED,

        /** Wished by a party guest: nothing is slipped in before or between the wishes. */
        WISH,
    }

    data class Entry(
        val kind: Kind,
        /** A guest was already picked after this song. */
        val served: Boolean = false,
        /** Nothing fitting can be found for this song. */
        val unfit: Boolean = false,
    )

    /**
     * Index of the song after which the next guest belongs, or null when there is no place now.
     * Never before [from], never at the end of the playlist and not among suggested songs.
     */
    fun nextPlace(queue: List<Entry>, from: Int): Int? {
        if (from !in queue.indices) return null
        var own = 0
        for (index in 0..minOf(queue.lastIndex - 1, from + AHEAD)) {
            val entry = queue[index]
            when (entry.kind) {
                Kind.GUEST -> own = 0
                Kind.SUGGESTED -> if (index >= from) return null
                Kind.OWN -> own++
                Kind.WISH -> Unit
            }
            if (entry.served) own = 0
            if (own >= EVERY && index >= from && entry.kind == Kind.OWN && !entry.unfit && queue[index + 1].kind == Kind.OWN) return index
        }
        return null
    }

    data class Candidate(val id: String, val title: String, val artist: String, val seconds: Int)

    /** One of the best fitting songs that are not in the queue, if possible by an artist who is not next to it. */
    fun pick(
        candidates: List<Candidate>,
        queue: List<Candidate>,
        blocked: Set<String>,
        neighbours: Set<String>,
        random: Random = Random.Default,
    ): Candidate? {
        val ids = queue.mapTo(HashSet()) { it.id }
        val songs = queue.mapTo(HashSet()) { it.songKey() }
        val fitting =
            candidates.filter {
                it.id !in ids && it.id !in blocked && it.songKey() !in songs &&
                    (it.seconds <= 0 || it.seconds in MIN_SECONDS..MAX_SECONDS)
            }
        return fitting
            .filter { it.artist !in neighbours }
            .ifEmpty { fitting }
            .take(CHOICES)
            .randomOrNull(random)
    }

    /** The same song in another version ("… (Remastered)", "… - Live") counts as the same song. */
    private fun Candidate.songKey(): String =
        title
            .lowercase()
            .substringBefore(" (")
            .substringBefore(" [")
            .substringBefore(" - ")
            .trim() + "|" + artist.lowercase()

    /** Puts [guests] back between [own] songs after these were put in a new order. */
    fun <T> spread(own: List<T>, guests: List<T>): List<T> {
        val waiting = ArrayDeque(guests)
        return buildList(own.size + guests.size) {
            own.forEachIndexed { index, song ->
                add(song)
                if ((index + 1) % EVERY == 0) waiting.removeFirstOrNull()?.let(::add)
            }
            addAll(waiting)
        }
    }

    /** A playlist, not one single album and not a radio. */
    fun fits(ownAlbums: List<String?>): Boolean = ownAlbums.size >= 2 && (ownAlbums.first() == null || ownAlbums.distinct().size > 1)
}

/** Songs of a queue that the guest DJ may mix with. */
internal fun List<Timeline.Window>.suitsGuestDj(): Boolean {
    val own = filterNot { it.mediaItem.isQueueRecommendation || it.mediaItem.isGuestDjSong || it.mediaItem.isPartyWish }.mapNotNull { it.mediaItem.metadata }
    return own.none { it.isPodcast } && own.any { it.id.canSeedGuests() } && GuestDjRules.fits(own.map { it.album?.id })
}

private fun String.canSeedGuests(): Boolean = !isLocalMediaId() && !isOtherSourceMediaId()

/**
 * "Gast-DJ": the playlist keeps playing, and after every few songs one that fits but is not in it
 * is slipped in. Picks only a little ahead, so that guests fit the songs they stand between.
 * Main thread only.
 */
internal class GuestDj(
    private val host: Host,
) {
    interface Host {
        val scope: CoroutineScope

        /** The phone's own player, or null when the queue must not be touched (casting, Together guest, still loading). */
        fun editablePlayer(): ExoPlayer?

        /** Recently played songs and others that must not come now. */
        fun blockedIds(): Set<String>

        suspend fun allowed(items: List<MediaItem>): List<MediaItem>

        /** Puts the player's playing order in the order of these window ids; only with shuffle on. */
        fun applyOrder(player: ExoPlayer, uids: List<Any>)

        fun remove(player: ExoPlayer, windows: List<Timeline.Window>)

        fun changed()
    }

    private var on = false
    private var job: Job? = null

    /** Queue entries that already got a guest (also one that was swiped away) or have none to offer. */
    private val served = HashSet<String>()
    private val unfit = HashSet<String>()

    /** Songs offered before; a removed one does not come back. */
    private val offered = HashSet<String>()

    fun setOn(value: Boolean) {
        if (on == value) return
        on = value
        if (value) {
            restart()
            refresh()
        } else {
            job?.cancel()
            removeUpcoming()
        }
    }

    /** The songs have a new order or the queue is a new one. */
    fun restart() {
        job?.cancel()
        served.clear()
        unfit.clear()
        offered.clear()
    }

    /** Looks for places again; call whenever the queue or the playing song changed. */
    fun refresh() {
        if (!on) return
        job?.cancel()
        job =
            host.scope.launch {
                // Changes come in bursts (a new queue, several skips).
                delay(SETTLE_MS)
                try {
                    while (addOne()) Unit
                } catch (e: CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.w(e, "Guest DJ found nothing")
                }
            }
    }

    /** Returns whether it is worth looking for another place. */
    private suspend fun addOne(): Boolean {
        val player = host.editablePlayer() ?: return false
        val windows = player.getQueueWindows()
        if (!windows.suitsGuestDj()) return false
        val place = nextPlace(player, windows) ?: return false
        val seed = windows[place]
        val seedEntry = seed.mediaItem.queueEntryId ?: return false
        val queue = windows.mapNotNull { it.mediaItem.toCandidate() }
        val neighbours =
            listOfNotNull(windows.getOrNull(place), windows.getOrNull(place + 1))
                .mapNotNullTo(HashSet()) { it.mediaItem.toCandidate()?.artist }
        // Without a network the next song tries again.
        val similar = SimilarSongs.load(seed.mediaItem.mediaId).getOrNull() ?: return false
        val items = host.allowed(similar.map { it.toMediaItem() }).filterNot { it.metadata?.isMusicVideo == true }
        val picked =
            GuestDjRules.pick(
                candidates = items.mapNotNull { it.toCandidate() },
                queue = queue,
                blocked = host.blockedIds() + offered,
                neighbours = neighbours,
            )
        if (picked == null) {
            unfit += seedEntry
            return true
        }
        // The queue may have changed while loading.
        if (!on || host.editablePlayer() !== player) return false
        val now = player.getQueueWindows()
        val at = now.indexOfFirst { it.uid == seed.uid }
        if (at < 0 || at != nextPlace(player, now)) return true
        val guest =
            items
                .first { it.mediaId == picked.id }
                .withQueueEntry(recommended = false, id = UUID.randomUUID().toString())
                .withGuestDj()
        served += seedEntry
        offered += picked.id
        val order = now.map { it.uid }
        player.addMediaItem(now[at].firstPeriodIndex + 1, guest)
        val guestUid = player.getQueueWindows().firstOrNull { it.mediaItem.queueEntryId == guest.queueEntryId }?.uid
        if (guestUid != null) host.applyOrder(player, order.take(at + 1) + guestUid + order.drop(at + 1))
        host.changed()
        return true
    }

    private fun nextPlace(player: ExoPlayer, windows: List<Timeline.Window>): Int? {
        val current = windows.indexOfFirst { it.firstPeriodIndex == player.currentMediaItemIndex }
        if (current < 0) return null
        // The next song is already being loaded or faded in near the end.
        val left = player.duration - player.currentPosition
        val from = if (player.duration > 0 && left < TOO_LATE_MS) current + 1 else current
        return GuestDjRules.nextPlace(
            windows.map { window ->
                val item = window.mediaItem
                GuestDjRules.Entry(
                    kind =
                        when {
                            item.isGuestDjSong -> GuestDjRules.Kind.GUEST
                            item.isPartyWish -> GuestDjRules.Kind.WISH
                            item.isQueueRecommendation -> GuestDjRules.Kind.SUGGESTED
                            else -> GuestDjRules.Kind.OWN
                        },
                    served = item.queueEntryId in served,
                    unfit = item.queueEntryId in unfit || !item.mediaId.canSeedGuests(),
                )
            },
            from,
        )
    }

    private fun removeUpcoming() {
        val player = host.editablePlayer() ?: return
        val windows = player.getQueueWindows()
        val current = windows.indexOfFirst { it.firstPeriodIndex == player.currentMediaItemIndex }
        val guests = windows.drop(current + 1).filter { it.mediaItem.isGuestDjSong }
        if (guests.isEmpty()) return
        host.remove(player, guests)
        host.changed()
    }

    private fun MediaItem.toCandidate(): GuestDjRules.Candidate? =
        metadata?.let { GuestDjRules.Candidate(it.id, it.title, it.artists.firstOrNull()?.name.orEmpty(), it.duration) }

    private companion object {
        const val SETTLE_MS = 1_500L
        const val TOO_LATE_MS = 25_000L
    }
}
