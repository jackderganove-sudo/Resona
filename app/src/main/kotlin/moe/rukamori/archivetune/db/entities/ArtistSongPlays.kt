/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.db.entities

import java.time.LocalDateTime

/** Everything the play history knows about one song of an artist. */
data class ArtistSongPlays(
    val songId: String,
    val firstPlayed: LocalDateTime,
    /** Plays that were not ended early. */
    val fullPlays: Int,
    val totalMs: Long,
    /** Plays from an imported history, whose real listening time is often unknown. */
    val importedPlays: Int,
)
