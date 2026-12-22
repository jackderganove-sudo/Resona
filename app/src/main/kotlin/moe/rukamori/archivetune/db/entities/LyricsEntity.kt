/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.db.entities

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "lyrics")
data class LyricsEntity(
    @PrimaryKey val id: String,
    val lyrics: String,
    @ColumnInfo(defaultValue = "'REMOTE'")
    val source: String = Source.REMOTE.value,
    @ColumnInfo(defaultValue = "0")
    val updatedAt: Long = System.currentTimeMillis(),
    val provider: String? = null,
    val providerUrl: String? = null,
    val providerAuthor: String? = null,
    val providerAuthorUrl: String? = null,
) {
    fun hasTranslationSource(): Boolean =
        source == Source.TRANSLATION.value ||
            source == Source.AI_TRANSLATION.value

    fun isStaleRemoteNotFound(now: Long = System.currentTimeMillis()): Boolean =
        lyrics == LYRICS_NOT_FOUND &&
            source == Source.REMOTE.value &&
            now - updatedAt >= NOT_FOUND_RETRY_INTERVAL_MS

    /**
     * Resona: lyrics from the audio file are only the substitute until an online source was asked;
     * [EMBEDDED_ONLINE_CHECKED] marks those without online lyrics, they are asked again after a day.
     */
    fun isEmbeddedAwaitingRemote(now: Long = System.currentTimeMillis()): Boolean =
        source == Source.EMBEDDED.value &&
            (provider != EMBEDDED_ONLINE_CHECKED || now - updatedAt >= NOT_FOUND_RETRY_INTERVAL_MS)

    companion object {
        const val LYRICS_NOT_FOUND = "LYRICS_NOT_FOUND"
        const val EMBEDDED_ONLINE_CHECKED = "EMBEDDED_ONLINE_CHECKED"
        const val NOT_FOUND_RETRY_INTERVAL_MS = 24L * 60L * 60L * 1000L
    }

    enum class Source(
        val value: String,
    ) {
        REMOTE("REMOTE"),
        EMBEDDED("EMBEDDED"),
        USER_SELECTION("USER_SELECTION"),
        USER_EDIT("USER_EDIT"),
        TRANSLATION("TRANSLATION"),
        AI_TRANSLATION("AI_TRANSLATION"),
    }
}

fun LyricsEntity?.needsRemoteFetch(now: Long = System.currentTimeMillis()): Boolean =
    this == null || isStaleRemoteNotFound(now) || isEmbeddedAwaitingRemote(now)

/**
 * Resona: the row to store for lyrics found in the audio file of song [id], or null to keep [this].
 * Lyrics from the internet, picked, edited or translated ones are never replaced by the file's.
 */
fun LyricsEntity?.withEmbeddedLyrics(
    id: String,
    embedded: String,
): LyricsEntity? {
    val fromFile = LyricsEntity(id = id, lyrics = embedded, source = LyricsEntity.Source.EMBEDDED.value)
    return when {
        this == null -> fromFile
        source == LyricsEntity.Source.EMBEDDED.value -> copy(lyrics = embedded).takeIf { lyrics != embedded }
        lyrics == LyricsEntity.LYRICS_NOT_FOUND && source == LyricsEntity.Source.REMOTE.value ->
            fromFile.copy(updatedAt = updatedAt, provider = LyricsEntity.EMBEDDED_ONLINE_CHECKED)
        else -> null
    }
}
