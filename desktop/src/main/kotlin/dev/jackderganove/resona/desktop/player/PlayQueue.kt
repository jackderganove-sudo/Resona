package dev.jackderganove.resona.desktop.player

import dev.jackderganove.resona.desktop.data.Track

/** Immutable play queue; every operation returns a new queue (easy to expose as state and to test). */
data class PlayQueue(
    val tracks: List<Track> = emptyList(),
    val index: Int = -1,
) {
    val current: Track? get() = tracks.getOrNull(index)
    val hasNext: Boolean get() = index + 1 < tracks.size
    val hasPrevious: Boolean get() = index > 0

    fun next(): PlayQueue = if (hasNext) copy(index = index + 1) else this

    fun previous(): PlayQueue = if (hasPrevious) copy(index = index - 1) else this

    fun jumpTo(i: Int): PlayQueue = if (i in tracks.indices) copy(index = i) else this

    /** Appends tracks that are not already queued after the current one. */
    fun enqueue(more: List<Track>): PlayQueue {
        val upcoming = tracks.drop(index + 1).map { it.id }.toHashSet()
        val add = more.filter { upcoming.add(it.id) }
        return if (tracks.isEmpty()) PlayQueue(add, if (add.isEmpty()) -1 else 0) else copy(tracks = tracks + add)
    }

    fun playNext(t: Track): PlayQueue =
        if (tracks.isEmpty()) PlayQueue(listOf(t), 0) else copy(tracks = tracks.take(index + 1) + t + tracks.drop(index + 1))

    fun removeAt(i: Int): PlayQueue {
        if (i !in tracks.indices || i == index) return this
        val list = tracks.toMutableList().apply { removeAt(i) }
        return copy(tracks = list, index = if (i < index) index - 1 else index)
    }

    fun move(from: Int, to: Int): PlayQueue {
        if (from !in tracks.indices || to !in tracks.indices || from == to) return this
        val list = tracks.toMutableList()
        val t = list.removeAt(from)
        list.add(to, t)
        val cur = tracks[index]
        return copy(tracks = list, index = list.indexOfFirst { it === cur })
    }

    /** Keeps the current track and shuffles everything after it. */
    fun shuffleUpcoming(random: kotlin.random.Random = kotlin.random.Random): PlayQueue =
        copy(tracks = tracks.take(index + 1) + tracks.drop(index + 1).shuffled(random))

    /** Inserts [t] at visible position [position] (1-based, clamped like Android's QueueExtras.insertIndex). */
    fun insertAt(t: Track, position: Int): PlayQueue {
        if (tracks.isEmpty()) return PlayQueue(listOf(t), 0)
        val i = position.coerceIn(1, tracks.size + 1) - 1
        val list = tracks.toMutableList().apply { add(i, t) }
        return copy(tracks = list, index = if (i <= index) index + 1 else index)
    }

    /** Removes everything after the current track. */
    fun clearUpcoming(): PlayQueue = if (index < 0) this else copy(tracks = tracks.take(index + 1))

    /** Milliseconds left: rest of the current song + everything after it (speed-aware), like QueueExtras.remainingMs. */
    fun remainingMs(positionS: Double, durationS: Double, speed: Double = 1.0): Long {
        val after = tracks.drop(index + 1).sumOf { (it.durationMs ?: 0L).coerceAtLeast(0L) }
        val rest = ((durationS - positionS) * 1000).toLong().coerceAtLeast(0L) + after
        val sp = if (speed.isFinite() && speed > 0) speed else 1.0
        return (rest / sp).toLong()
    }
}
