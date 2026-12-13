package moe.rukamori.archivetune.db.entities

import androidx.compose.runtime.Immutable
import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.ForeignKey
import androidx.room.PrimaryKey
import java.time.LocalDateTime

/**
 * Round 18 point 1: a play that ended below the history threshold (a skip). Kept apart
 * from `event`, so statistics and "most played" stay as before; the history mixes count
 * these negatively.
 */
@Immutable
@Entity(
    tableName = "listen_skip",
    foreignKeys = [
        ForeignKey(
            entity = SongEntity::class,
            parentColumns = ["id"],
            childColumns = ["songId"],
            onDelete = ForeignKey.CASCADE,
        ),
    ],
)
data class ListenSkip(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    @ColumnInfo(index = true) val songId: String,
    val timestamp: LocalDateTime,
    val playTime: Long,
    val durationMs: Long? = null,
    @ColumnInfo(defaultValue = "youtube") val source: String = "youtube",
    @ColumnInfo(index = true) val importId: Long? = null,
)

/** Round 18: one row of the complete history (event or skip) for the history mixes. */
data class HistoryPlayRow(
    val songId: String,
    val timestamp: LocalDateTime,
    val playTime: Long,
    val durationMs: Long?,
    val skipped: Boolean,
)

data class EventTimeRow(
    val songId: String,
    val timestamp: LocalDateTime,
)
