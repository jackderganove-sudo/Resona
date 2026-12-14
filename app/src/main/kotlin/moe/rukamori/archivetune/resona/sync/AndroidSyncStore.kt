package moe.rukamori.archivetune.resona.sync

import android.database.Cursor
import androidx.sqlite.db.SupportSQLiteDatabase
import dev.jackderganove.resona.sync.DeviceInfo
import dev.jackderganove.resona.sync.SyncBundle
import dev.jackderganove.resona.sync.SyncEvent
import dev.jackderganove.resona.sync.SyncIds
import dev.jackderganove.resona.sync.SyncLike
import dev.jackderganove.resona.sync.SyncMerge
import dev.jackderganove.resona.sync.SyncPlaylist
import dev.jackderganove.resona.sync.SyncSkip
import dev.jackderganove.resona.sync.SyncSong
import dev.jackderganove.resona.sync.SyncStore
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.db.entities.PlaylistEntity
import moe.rukamori.archivetune.models.MediaMetadata
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Round 19 point 3: the Android library as a sync client. Raw SQL on Room's open helper inside
 * Room transactions (Room's invalidation tracker still sees the changes). The sync state of likes
 * and playlists lives in two extra tables (resona_sync_*) that Room does not manage, so no Room
 * migration is needed.
 *
 * Times: Room stores LocalDateTime as "wall clock read as UTC"; the protocol uses real epoch ms.
 * Event uids are derived (SyncIds) from song id, real time and play time, so plays that came
 * from another device are recognized again by those three values.
 */
class AndroidSyncStore(
    private val database: MusicDatabase,
    override val device: DeviceInfo,
    private val zone: ZoneId = ZoneId.systemDefault(),
) : SyncStore {
    private val db: SupportSQLiteDatabase get() = database.openHelper.writableDatabase
    private val ids = ListSerializer(String.serializer())

    /** Likes written by the last apply, so the caller can forward them to YouTube. */
    val appliedLikes = ArrayList<SyncLike>()

    init {
        db.execSQL("CREATE TABLE IF NOT EXISTS resona_sync_like(song_id TEXT PRIMARY KEY NOT NULL, liked INTEGER NOT NULL, changed_at INTEGER NOT NULL)")
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS resona_sync_playlist(id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, song_ids TEXT NOT NULL, changed_at INTEGER NOT NULL, deleted INTEGER NOT NULL)",
        )
        db.execSQL(
            "UPDATE playlist SET bookmarkedAt = COALESCE(lastUpdateTime, createdAt) WHERE bookmarkedAt IS NULL AND browseId IS NULL " +
                "AND id IN (SELECT id FROM resona_sync_playlist WHERE deleted = 0)",
        )
        db.execSQL(
            "CREATE TABLE IF NOT EXISTS resona_sync_log(id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER NOT NULL, peer TEXT NOT NULL, kind TEXT NOT NULL, detail TEXT NOT NULL)",
        )
    }

    /** One entry of the sync log: kind "sync" / "error" / "conflict", detail as on the desktop. */
    data class LogRow(val time: Long, val peer: String, val kind: String, val detail: String)

    fun addLog(peer: String, kind: String, detail: String) {
        db.execSQL("INSERT INTO resona_sync_log(time, peer, kind, detail) VALUES(?,?,?,?)", arrayOf<Any?>(System.currentTimeMillis(), peer, kind, detail))
        db.execSQL("DELETE FROM resona_sync_log WHERE id NOT IN (SELECT id FROM resona_sync_log ORDER BY id DESC LIMIT 300)")
    }

    fun log(limit: Int = 50): List<LogRow> {
        val out = ArrayList<LogRow>()
        query("SELECT time, peer, kind, detail FROM resona_sync_log ORDER BY id DESC LIMIT $limit") { out += LogRow(it.getLong(0), it.getString(1), it.getString(2), it.getString(3)) }
        return out
    }

    fun clearLog() = db.execSQL("DELETE FROM resona_sync_log")

    /** Title of a song for the log (falls back to the id). */
    fun songTitle(id: String): String {
        var t: String? = null
        query("SELECT title FROM song WHERE id = ?", id) { t = it.getString(0) }
        return t ?: id
    }

    override fun logConflicts(peer: String, conflicts: List<dev.jackderganove.resona.sync.SyncConflict>) =
        conflicts.forEach { addLog(peer, "conflict", "${it.kind}|${it.resolution}|${it.id}|${it.name}") }

    private fun storedToReal(stored: Long): Long = SyncTime.storedToReal(stored, zone)

    private fun realToStored(real: Long): Long = SyncTime.realToStored(real, zone)

    override fun <T> transaction(block: () -> T): T = database.runInTransactionBlocking(block)

    private inline fun query(
        sql: String,
        vararg args: Any?,
        row: (Cursor) -> Unit,
    ) {
        db.query(sql, args).use { c -> while (c.moveToNext()) row(c) }
    }

    private fun Cursor.longOrNull(i: Int): Long? = if (isNull(i)) null else getLong(i)

    override fun refreshTracking(now: Long) =
        transaction {
            val liked = HashMap<String, Long?>()
            query("SELECT id, likedDate FROM song WHERE liked") { liked[it.getString(0)] = it.longOrNull(1)?.let(::storedToReal) }
            val oldLikes = likeStates()
            val newLikes = SyncMerge.trackLikes(oldLikes, liked, now)
            saveLikes(newLikes.values.filter { it != oldLikes[it.songId] })

            val old = playlistStates()
            val newPlaylists = SyncMerge.trackPlaylists(old, localPlaylists(), now)
            savePlaylists(newPlaylists.values.filter { it != old[it.id] })
        }

    /** Own playlists (not YouTube playlists): id → (name, song ids in order). */
    private fun localPlaylists(): List<Pair<String, Pair<String, List<String>>>> {
        val list = ArrayList<Pair<String, String>>()
        query("SELECT id, name FROM playlist WHERE browseId IS NULL AND isEditable ORDER BY rowid") { list += it.getString(0) to it.getString(1) }
        return list.map { (id, name) ->
            val songs = ArrayList<String>()
            query("SELECT songId FROM playlist_song_map WHERE playlistId = ? ORDER BY position, id", id) { songs += it.getString(0) }
            id to (name to songs)
        }
    }

    override fun likeStates(): Map<String, SyncLike> =
        buildMap {
            query("SELECT song_id, liked, changed_at FROM resona_sync_like") {
                put(it.getString(0), SyncLike(it.getString(0), it.getInt(1) != 0, it.getLong(2)))
            }
        }

    private fun saveLikes(likes: Collection<SyncLike>) {
        for (l in likes) {
            db.execSQL(
                "INSERT OR REPLACE INTO resona_sync_like(song_id, liked, changed_at) VALUES(?,?,?)",
                arrayOf<Any?>(l.songId, if (l.liked) 1 else 0, l.changedAt),
            )
        }
    }

    override fun playlistStates(): Map<String, SyncPlaylist> =
        buildMap {
            query("SELECT id, name, song_ids, changed_at, deleted FROM resona_sync_playlist") {
                put(it.getString(0), SyncPlaylist(it.getString(0), it.getString(1), Json.decodeFromString(ids, it.getString(2)), it.getLong(3), it.getInt(4) != 0))
            }
        }

    private fun savePlaylists(list: Collection<SyncPlaylist>) {
        for (p in list) {
            db.execSQL(
                "INSERT OR REPLACE INTO resona_sync_playlist(id, name, song_ids, changed_at, deleted) VALUES(?,?,?,?,?)",
                arrayOf<Any?>(p.id, p.name, Json.encodeToString(ids, p.songIds), p.changedAt, if (p.deleted) 1 else 0),
            )
        }
    }

    /** Cursor = (last event id shl 32) or last skip id, like the desktop hub. */
    override fun changesSince(cursor: Long): Pair<SyncBundle, Long> {
        val afterEvent = cursor ushr 32
        val afterSkip = cursor and 0xFFFF_FFFFL
        var maxEvent = afterEvent
        var maxSkip = afterSkip
        val events = ArrayList<SyncEvent>()
        query(
            "SELECT id, songId, timestamp, playTime, durationMs, skipped, source FROM event WHERE id > ? AND importId IS NULL ORDER BY id",
            afterEvent,
        ) {
            maxEvent = maxOf(maxEvent, it.getLong(0))
            val song = it.getString(1)
            val ts = storedToReal(it.getLong(2))
            val played = it.getLong(3)
            events += SyncEvent(SyncIds.eventUid(song, ts, played), song, ts, played, it.longOrNull(4), it.getInt(5) != 0, it.getString(6) ?: "youtube")
        }
        query("SELECT COALESCE(MAX(id), 0) FROM event") { maxEvent = maxOf(maxEvent, it.getLong(0)) }
        val skips = ArrayList<SyncSkip>()
        query(
            "SELECT id, songId, timestamp, playTime, durationMs, source FROM listen_skip WHERE id > ? AND importId IS NULL ORDER BY id",
            afterSkip,
        ) {
            maxSkip = maxOf(maxSkip, it.getLong(0))
            val song = it.getString(1)
            val ts = storedToReal(it.getLong(2))
            val played = it.getLong(3)
            skips += SyncSkip(SyncIds.skipUid(song, ts, played), song, ts, played, it.longOrNull(4), it.getString(5) ?: "youtube")
        }
        query("SELECT COALESCE(MAX(id), 0) FROM listen_skip") { maxSkip = maxOf(maxSkip, it.getLong(0)) }
        return SyncBundle(events = events, skips = skips) to ((maxEvent shl 32) or (maxSkip and 0xFFFF_FFFFL))
    }

    override fun songs(ids: Collection<String>): List<SyncSong> {
        val out = ArrayList<SyncSong>()
        ids.chunked(500).forEach { chunk ->
            val marks = chunk.joinToString(",") { "?" }
            query(
                """SELECT s.id, s.title, s.duration, s.thumbnailUrl, s.albumName, s.isLocal,
                     (SELECT group_concat(name, ', ') FROM (SELECT a.name AS name FROM song_artist_map m JOIN artist a ON a.id = m.artistId WHERE m.songId = s.id ORDER BY m.position))
                   FROM song s WHERE s.id IN ($marks)""",
                *chunk.toTypedArray(),
            ) {
                val seconds = it.getInt(2)
                out +=
                    SyncSong(
                        id = it.getString(0),
                        title = it.getString(1),
                        artists = it.getString(6).orEmpty(),
                        album = it.getString(4),
                        durationMs = if (seconds > 0) seconds * 1000L else null,
                        thumbnail = it.getString(3),
                        source = if (it.getInt(5) != 0) "local" else "youtube",
                    )
            }
        }
        return out
    }

    override fun addSongs(songs: List<SyncSong>) {
        if (songs.isEmpty()) return
        val known = HashSet<String>()
        songs.map { it.id }.chunked(500).forEach { chunk ->
            query("SELECT id FROM song WHERE id IN (${chunk.joinToString(",") { "?" }})", *chunk.toTypedArray()) { known += it.getString(0) }
        }
        for (s in songs) {
            if (s.id in known) continue
            database.insert(
                MediaMetadata(
                    id = s.id,
                    title = s.title,
                    artists = s.artists.split(", ").filter { it.isNotBlank() }.map { MediaMetadata.Artist(id = null, name = it) },
                    duration = ((s.durationMs ?: -1000L) / 1000L).toInt(),
                    thumbnailUrl = s.thumbnail,
                ),
            ) { it.copy(dateDownload = null, inLibrary = null) }
        }
    }

    override fun addEvents(events: List<SyncEvent>): Int =
        events.sumOf { e ->
            val stmt =
                db.compileStatement(
                    """INSERT INTO event(songId, timestamp, playTime, source, durationMs, skipped)
                       SELECT ?,?,?,?,?,? WHERE EXISTS (SELECT 1 FROM song WHERE id = ?)
                       AND NOT EXISTS (SELECT 1 FROM event WHERE songId = ? AND timestamp = ? AND playTime = ?)""",
                )
            val ts = realToStored(e.timestamp)
            stmt.use {
                it.bindString(1, e.songId)
                it.bindLong(2, ts)
                it.bindLong(3, e.playedMs)
                it.bindString(4, e.source)
                if (e.durationMs != null) it.bindLong(5, e.durationMs!!) else it.bindNull(5)
                it.bindLong(6, if (e.skipped) 1 else 0)
                it.bindString(7, e.songId)
                it.bindString(8, e.songId)
                it.bindLong(9, ts)
                it.bindLong(10, e.playedMs)
                it.executeUpdateDelete()
            }
        }

    override fun addSkips(skips: List<SyncSkip>): Int =
        skips.sumOf { e ->
            val ts = realToStored(e.timestamp)
            db
                .compileStatement(
                    """INSERT INTO listen_skip(songId, timestamp, playTime, durationMs, source)
                       SELECT ?,?,?,?,? WHERE EXISTS (SELECT 1 FROM song WHERE id = ?)
                       AND NOT EXISTS (SELECT 1 FROM listen_skip WHERE songId = ? AND timestamp = ? AND playTime = ?)""",
                ).use {
                    it.bindString(1, e.songId)
                    it.bindLong(2, ts)
                    it.bindLong(3, e.playedMs)
                    if (e.durationMs != null) it.bindLong(4, e.durationMs!!) else it.bindNull(4)
                    it.bindString(5, e.source)
                    it.bindString(6, e.songId)
                    it.bindString(7, e.songId)
                    it.bindLong(8, ts)
                    it.bindLong(9, e.playedMs)
                    it.executeUpdateDelete()
                }
        }

    override fun applyLikes(likes: List<SyncLike>) {
        synchronized(appliedLikes) { appliedLikes += likes }
        for (l in likes) {
            if (l.liked) {
                val ts = realToStored(l.changedAt)
                db.execSQL(
                    "UPDATE song SET liked = 1, likedDate = ?, inLibrary = COALESCE(inLibrary, ?) WHERE id = ?",
                    arrayOf<Any?>(ts, ts, l.songId),
                )
            } else {
                db.execSQL("UPDATE song SET liked = 0, likedDate = NULL WHERE id = ?", arrayOf<Any?>(l.songId))
            }
        }
        saveLikes(likes)
    }

    override fun applyPlaylists(playlists: List<SyncPlaylist>) {
        for (p in playlists) {
            var remote = false
            var exists = false
            query("SELECT browseId FROM playlist WHERE id = ?", p.id) {
                exists = true
                remote = !it.isNull(0)
            }
            if (remote) continue // never touch YouTube playlists
            if (p.deleted) {
                if (exists) {
                    db.execSQL("DELETE FROM playlist_song_map WHERE playlistId = ?", arrayOf<Any?>(p.id))
                    db.execSQL("DELETE FROM playlist WHERE id = ?", arrayOf<Any?>(p.id))
                }
                continue
            }
            if (exists) {
                db.execSQL(
                    "UPDATE playlist SET name = ?, lastUpdateTime = ?, bookmarkedAt = COALESCE(bookmarkedAt, lastUpdateTime, createdAt) WHERE id = ?",
                    arrayOf<Any?>(p.name, realToStored(p.changedAt), p.id),
                )
                db.execSQL("DELETE FROM playlist_song_map WHERE playlistId = ?", arrayOf<Any?>(p.id))
            } else {
                val at = LocalDateTime.ofInstant(Instant.ofEpochMilli(p.changedAt), zone)
                // bookmarkedAt: the library only lists playlists that have it (like newly created ones)
                database.insert(PlaylistEntity(id = p.id, name = p.name, createdAt = at, lastUpdateTime = at, bookmarkedAt = at))
            }
            var pos = 0
            for (sid in p.songIds) {
                val n =
                    db
                        .compileStatement(
                            "INSERT INTO playlist_song_map(playlistId, songId, position) SELECT ?,?,? WHERE EXISTS (SELECT 1 FROM song WHERE id = ?)",
                        ).use {
                            it.bindString(1, p.id)
                            it.bindString(2, sid)
                            it.bindLong(3, pos.toLong())
                            it.bindString(4, sid)
                            it.executeUpdateDelete()
                        }
                if (n > 0) pos++
            }
        }
        savePlaylists(playlists)
    }
}

/** Room stores LocalDateTime as "wall clock read as UTC"; the sync protocol uses real epoch ms. */
object SyncTime {
    fun storedToReal(
        stored: Long,
        zone: ZoneId,
    ): Long = LocalDateTime.ofInstant(Instant.ofEpochMilli(stored), ZoneOffset.UTC).atZone(zone).toInstant().toEpochMilli()

    fun realToStored(
        real: Long,
        zone: ZoneId,
    ): Long = LocalDateTime.ofInstant(Instant.ofEpochMilli(real), zone).atZone(ZoneOffset.UTC).toInstant().toEpochMilli()
}
