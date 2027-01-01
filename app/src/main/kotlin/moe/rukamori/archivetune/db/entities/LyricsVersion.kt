/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.db.entities

/** Stored lyrics without their text: tells whether they changed since they were read. */
data class LyricsVersion(
    val id: String,
    val updatedAt: Long,
    val length: Int,
)
