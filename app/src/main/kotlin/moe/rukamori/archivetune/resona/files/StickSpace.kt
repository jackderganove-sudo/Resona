/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.files

/**
 * Which songs go on a stick compressed when not all of them fit as lossless files:
 * the least played ones first, only as many as needed. Twin of StickSpace on the iPad.
 */
object StickSpace {
    /** [copies]: one per playlist that has the song. */
    data class Song(val id: String, val copies: Int, val losslessBytes: Long, val compressedBytes: Long, val plays: Int)

    private const val BLOCK = 64L * 1024
    private const val RESERVE_DIVISOR = 100

    /** Files fill whole blocks of the stick. */
    fun onStick(bytes: Long): Long = (bytes + BLOCK - 1) / BLOCK * BLOCK

    /**
     * [songs] in playlist order, [otherBytes] = songs without a choice, [capacity] = free space plus
     * Resona's own files that may be replaced. Of equally often played songs the later ones go first.
     */
    fun compressed(songs: List<Song>, otherBytes: Long, capacity: Long): Set<String> {
        val room = capacity - capacity / RESERVE_DIVISOR
        var needed = otherBytes + songs.sumOf { onStick(it.losslessBytes) * it.copies }
        val out = LinkedHashSet<String>()
        for (song in songs.asReversed().sortedBy { it.plays }) {
            if (needed <= room) break
            val saved = (onStick(song.losslessBytes) - onStick(song.compressedBytes)) * song.copies
            if (saved <= 0) continue
            needed -= saved
            out += song.id
        }
        return out
    }
}
