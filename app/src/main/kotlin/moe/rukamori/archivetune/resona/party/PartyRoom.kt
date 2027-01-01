/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.party

import android.os.Bundle
import androidx.media3.common.MediaItem

private const val WISH = "resona.queue.party_wish"

/** Wished by a party guest: comes in the order of the wishes, whatever else changes the queue. */
internal val MediaItem.isPartyWish: Boolean
    get() = mediaMetadata.extras?.getBoolean(WISH, false) == true

internal fun MediaItem.withPartyWish(): MediaItem =
    buildUpon()
        .setMediaMetadata(
            mediaMetadata
                .buildUpon()
                .setExtras(Bundle(mediaMetadata.extras ?: Bundle()).apply { putBoolean(WISH, true) })
                .build(),
        ).build()

/** A song as the guests see it. */
data class PartySong(
    val id: String,
    val title: String,
    val artist: String,
    val cover: String?,
    val durationSec: Int?,
)

enum class WishState {
    /** The host has to say yes first. */
    WAITING,
    QUEUED,
    PLAYING,
    PLAYED,
    DECLINED,

    /** Taken out of the queue, by the guest, the host or a new queue. */
    REMOVED,
    ;

    val isOpen get() = this == WAITING || this == QUEUED || this == PLAYING
}

data class PartyWish(
    val id: Long,
    val song: PartySong,
    val guestId: String,
    val guestName: String,
    val state: WishState,
    /** Id of the queue entry as soon as the wish is in the queue. */
    val entryId: String? = null,
    /** Songs that play before this one, 0 = next. Only while [WishState.QUEUED]. */
    val songsBefore: Int? = null,
)

/** One entry of the play queue. A speaker may hand back entries without an id. */
data class QueueSpot(
    val entryId: String?,
    val songId: String,
)

enum class WishAnswer { ADDED, ASKED, TOO_MANY, ALREADY_WISHED, NOT_POSSIBLE }

/**
 * The wishes of one party. Only rules, no player and no network, so all of it can be tested.
 * Every guest may have [limit] open wishes (0 = any number); a song is only wished once at a time.
 */
class PartyRoom(
    @Volatile var limit: Int = DEFAULT_LIMIT,
) {
    private val wishes = ArrayList<PartyWish>()
    private var nextId = 1L

    @Synchronized
    fun all(): List<PartyWish> = wishes.toList()

    @Synchronized
    fun find(id: Long): PartyWish? = wishes.firstOrNull { it.id == id }

    /** Why [song] cannot be wished right now, null when it can. */
    @Synchronized
    fun refuses(
        guestId: String,
        song: PartySong,
    ): WishAnswer? {
        val open = wishes.filter { it.state.isOpen }
        return when {
            open.any { it.song.id == song.id } -> WishAnswer.ALREADY_WISHED
            // A song that plays already no longer counts, so the guest can wish the next one.
            limit > 0 && open.count { it.guestId == guestId && it.state != WishState.PLAYING } >= limit -> WishAnswer.TOO_MANY
            open.size >= MAX_OPEN -> WishAnswer.TOO_MANY
            else -> null
        }
    }

    /** Adds a wish as [WishState.WAITING]; null when [refuses] has a reason. */
    @Synchronized
    fun add(
        guestId: String,
        guestName: String,
        song: PartySong,
    ): PartyWish? {
        if (refuses(guestId, song) != null) return null
        val wish = PartyWish(nextId++, song, guestId, cleanName(guestName), WishState.WAITING)
        wishes += wish
        forgetOldest()
        return wish
    }

    /** The wish is in the queue now. False when it was taken back in the meantime. */
    @Synchronized
    fun queued(
        id: Long,
        entryId: String,
    ): Boolean = change(id, WishState.WAITING) { it.copy(state = WishState.QUEUED, entryId = entryId) }

    @Synchronized
    fun decline(id: Long): Boolean = change(id, WishState.WAITING) { it.copy(state = WishState.DECLINED) }

    /** Forgets a wish that could not be put into the queue at all. */
    @Synchronized
    fun drop(id: Long) {
        wishes.removeAll { it.id == id }
    }

    /** Takes a wish back that does not play yet; returns it as it was before. */
    @Synchronized
    fun takeBack(
        id: Long,
        guestId: String? = null,
    ): PartyWish? {
        val wish = find(id) ?: return null
        if (guestId != null && wish.guestId != guestId) return null
        if (wish.state != WishState.WAITING && wish.state != WishState.QUEUED) return null
        replace(wish.copy(state = WishState.REMOVED, songsBefore = null))
        return wish
    }

    /** Compares the wishes with the play queue. [before] has already played, [upcoming] comes in this order. */
    @Synchronized
    fun onQueue(
        before: List<QueueSpot>,
        current: QueueSpot?,
        upcoming: List<QueueSpot>,
    ) {
        for (wish in wishes.toList()) {
            if (wish.entryId == null || wish.state == WishState.REMOVED) continue
            val ahead = upcoming.indexOfFirst { it.isOf(wish) }
            val state =
                when {
                    current?.isOf(wish) == true -> WishState.PLAYING
                    ahead >= 0 -> WishState.QUEUED
                    wish.state == WishState.PLAYING || wish.state == WishState.PLAYED -> WishState.PLAYED
                    before.any { it.isOf(wish) } -> WishState.PLAYED
                    else -> WishState.REMOVED
                }
            replace(wish.copy(state = state, songsBefore = ahead.takeIf { state == WishState.QUEUED }))
        }
    }

    private fun QueueSpot.isOf(wish: PartyWish) = if (entryId != null) entryId == wish.entryId else songId == wish.song.id

    /** Entry ids of all wishes that are still to come. */
    @Synchronized
    fun queuedEntryIds(): Set<String> = wishes.filter { it.state == WishState.QUEUED }.mapNotNullTo(HashSet()) { it.entryId }

    private fun change(
        id: Long,
        from: WishState,
        to: (PartyWish) -> PartyWish,
    ): Boolean {
        val wish = find(id)?.takeIf { it.state == from } ?: return false
        replace(to(wish))
        return true
    }

    private fun replace(wish: PartyWish) {
        val index = wishes.indexOfFirst { it.id == wish.id }
        if (index >= 0) wishes[index] = wish
    }

    private fun forgetOldest() {
        while (wishes.size > MAX_KEPT) {
            val oldest = wishes.indexOfFirst { !it.state.isOpen }
            if (oldest < 0) return
            wishes.removeAt(oldest)
        }
    }

    companion object {
        const val DEFAULT_LIMIT = 3
        const val MAX_OPEN = 200
        private const val MAX_KEPT = 500
        private const val MAX_NAME = 24

        /** One line, no control or direction characters, not longer than fits. */
        fun cleanName(name: String): String =
            name
                .filterNot { it.isISOControl() || Character.getType(it) == Character.FORMAT.toInt() }
                .replace(Regex("\\s+"), " ")
                .trim()
                .let { if (it.codePointCount(0, it.length) > MAX_NAME) it.substring(0, it.offsetByCodePoints(0, MAX_NAME)).trim() else it }

        fun upcomingEntryIds(wishes: List<PartyWish>): List<String> =
            wishes.filter { it.state == WishState.QUEUED }.sortedBy { it.songsBefore ?: 0 }.mapNotNull { it.entryId }

        /** What guests see: now playing, then the queue in its order, then what waits for the host. */
        fun sorted(wishes: List<PartyWish>): List<PartyWish> =
            wishes.sortedWith(
                compareBy<PartyWish> {
                    when (it.state) {
                        WishState.PLAYING -> 0
                        WishState.QUEUED -> 1
                        WishState.WAITING -> 2
                        else -> 3
                    }
                }.thenBy { it.songsBefore ?: 0 }
                    .thenBy { if (it.state.isOpen) it.id else -it.id },
            )
    }
}

/** At most [max] calls per guest within [windowMs]. */
class PartyRateLimit(
    private val max: Int,
    private val windowMs: Long,
    private val now: () -> Long = { System.nanoTime() / 1_000_000 },
) {
    private val calls = HashMap<String, ArrayDeque<Long>>()

    @Synchronized
    fun allows(who: String): Boolean {
        val time = now()
        if (calls.size > MAX_GUESTS) calls.values.removeAll { it.isEmpty() || time - it.last() >= windowMs }
        val recent = calls.getOrPut(who) { ArrayDeque() }
        while (recent.isNotEmpty() && time - recent.first() >= windowMs) recent.removeFirst()
        if (recent.size >= max) return false
        recent.addLast(time)
        return true
    }

    private companion object {
        const val MAX_GUESTS = 500
    }
}
