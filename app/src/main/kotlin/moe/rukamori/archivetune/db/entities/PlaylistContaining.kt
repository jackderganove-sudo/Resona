/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.db.entities

/** A playlist with some of the asked songs: how many of them it holds. */
data class PlaylistContaining(
    val playlistId: String,
    val songCount: Int,
)
