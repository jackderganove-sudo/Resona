package moe.rukamori.archivetune.db.entities

import androidx.compose.runtime.Immutable
import androidx.room.Entity
import androidx.room.PrimaryKey
import java.time.LocalDateTime

/** Round 18 point 3: one history import (Last.fm, Spotify, YouTube), undoable as a whole. */
@Immutable
@Entity(tableName = "history_import")
data class HistoryImportEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0,
    /** lastfm, spotify or youtube (HistoryImport.Source.key). */
    val source: String,
    val label: String,
    val createdAt: LocalDateTime,
    val eventCount: Int,
    val skipCount: Int,
    val firstTimestamp: LocalDateTime?,
    val lastTimestamp: LocalDateTime?,
)

/** Round 18 point 3: remembered matches title/artist → song, so a repeated import does not search again. */
@Immutable
@Entity(tableName = "import_match")
data class ImportMatchEntity(
    @PrimaryKey val key: String,
    /** Null: searched, nothing acceptable found. */
    val songId: String?,
    val checkedAt: Long,
)
