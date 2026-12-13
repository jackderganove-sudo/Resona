/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.db.entities

import androidx.compose.runtime.Immutable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import java.time.LocalDateTime

@Immutable
@Entity(
    tableName = "event",
    foreignKeys = [
        ForeignKey(
            entity = SongEntity::class,
            parentColumns = ["id"],
            childColumns = ["songId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class Event(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(index = true) val songId: String,
    val timestamp: LocalDateTime,
    val playTime: Long,
    // Round 18 point 1: where the play came from and how it ended (ListenRules).
    @ColumnInfo(defaultValue = "youtube") val source: String = "youtube",
    /** Song length when played (ms), null when unknown. */
    val durationMs: Long? = null,
    /** Reached the history threshold but ended before half of the song. */
    @ColumnInfo(defaultValue = "0") val skipped: Boolean = false,
    /** Set for imported plays (history_import.id), null for plays in the app. */
    @ColumnInfo(index = true) val importId: Long? = null,
)
