package dev.jackderganove.resona.desktop.data

import moe.rukamori.archivetune.history.HistoryMixes
import java.io.File
import java.sql.Connection
import java.sql.DriverManager
import java.sql.ResultSet
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneId
import dev.jackderganove.resona.sync.SyncIds
import java.util.UUID

/**
 * Local library of the desktop app (SQLite). Same history columns as Android/iPad since
 * Round 18 (source, duration, skipped, import id); every row also gets a `uid` so the home
 * network sync (Round 19 point 3) can merge without duplicates.
 * All access is serialised on this object; the app calls it from Dispatchers.IO.
 */
class Database(file: File) : AutoCloseable {
    private val conn: Connection = DriverManager.getConnection("jdbc:sqlite:" + file.absolutePath)

    init {
        conn.createStatement().use { it.execute("PRAGMA journal_mode=WAL") }
        conn.createStatement().use { it.execute("PRAGMA foreign_keys=ON") }
        migrate()
    }

    private fun userVersion(): Int = conn.createStatement().use { st -> st.executeQuery("PRAGMA user_version").use { if (it.next()) it.getInt(1) else 0 } }

    private fun exec(sql: String) = conn.createStatement().use { it.execute(sql) }

    @Synchronized
    private fun migrate() {
        if (userVersion() < 1) {
            conn.autoCommit = false
            try {
                exec(
                    """CREATE TABLE IF NOT EXISTS song (
                        id TEXT PRIMARY KEY NOT NULL, title TEXT NOT NULL, artists TEXT NOT NULL,
                        album TEXT, duration_ms INTEGER, thumbnail TEXT, source TEXT NOT NULL DEFAULT 'youtube',
                        liked_at INTEGER, updated_at INTEGER NOT NULL)""",
                )
                exec(
                    """CREATE TABLE IF NOT EXISTS event (
                        id INTEGER PRIMARY KEY AUTOINCREMENT, uid TEXT NOT NULL UNIQUE,
                        song_id TEXT NOT NULL REFERENCES song(id) ON DELETE CASCADE,
                        timestamp INTEGER NOT NULL, play_time INTEGER NOT NULL, duration_ms INTEGER,
                        source TEXT NOT NULL DEFAULT 'youtube', skipped INTEGER NOT NULL DEFAULT 0,
                        import_id INTEGER, device TEXT)""",
                )
                exec("CREATE INDEX IF NOT EXISTS event_song ON event(song_id)")
                exec("CREATE INDEX IF NOT EXISTS event_time ON event(timestamp)")
                exec(
                    """CREATE TABLE IF NOT EXISTS listen_skip (
                        id INTEGER PRIMARY KEY AUTOINCREMENT, uid TEXT NOT NULL UNIQUE,
                        song_id TEXT NOT NULL REFERENCES song(id) ON DELETE CASCADE,
                        timestamp INTEGER NOT NULL, play_time INTEGER NOT NULL, duration_ms INTEGER,
                        source TEXT NOT NULL DEFAULT 'youtube', import_id INTEGER, device TEXT)""",
                )
                exec("CREATE INDEX IF NOT EXISTS listen_skip_song ON listen_skip(song_id)")
                exec(
                    """CREATE TABLE IF NOT EXISTS playlist (
                        id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, created_at INTEGER NOT NULL,
                        updated_at INTEGER NOT NULL)""",
                )
                exec(
                    """CREATE TABLE IF NOT EXISTS playlist_song (
                        playlist_id TEXT NOT NULL REFERENCES playlist(id) ON DELETE CASCADE,
                        position INTEGER NOT NULL, song_id TEXT NOT NULL REFERENCES song(id),
                        PRIMARY KEY (playlist_id, position))""",
                )
                exec("PRAGMA user_version = 1")
                conn.commit()
            } catch (t: Throwable) {
                conn.rollback()
                throw t
            } finally {
                conn.autoCommit = true
            }
        }
        if (userVersion() < 2) {
            // Round 19 point 3: home network sync (paired devices, like/playlist sync state).
            conn.autoCommit = false
            try {
                exec(
                    """CREATE TABLE IF NOT EXISTS sync_peer (
                        device_id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, platform TEXT NOT NULL,
                        key BLOB NOT NULL, paired_at INTEGER NOT NULL, last_sync INTEGER)""",
                )
                exec("CREATE TABLE IF NOT EXISTS sync_like (song_id TEXT PRIMARY KEY NOT NULL, liked INTEGER NOT NULL, changed_at INTEGER NOT NULL)")
                exec(
                    """CREATE TABLE IF NOT EXISTS sync_playlist (
                        id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL, song_ids TEXT NOT NULL,
                        changed_at INTEGER NOT NULL, deleted INTEGER NOT NULL DEFAULT 0)""",
                )
                exec("CREATE TABLE IF NOT EXISTS meta (key TEXT PRIMARY KEY NOT NULL, value TEXT NOT NULL)")
                exec("PRAGMA user_version = 2")
                conn.commit()
            } catch (t: Throwable) {
                conn.rollback()
                throw t
            } finally {
                conn.autoCommit = true
            }
        }
        if (userVersion() < 3) {
            // Round 19: every device with every other: peers get an address and cursors.
            exec("ALTER TABLE sync_peer ADD COLUMN host TEXT")
            exec("ALTER TABLE sync_peer ADD COLUMN port INTEGER")
            exec("ALTER TABLE sync_peer ADD COLUMN their_cursor INTEGER NOT NULL DEFAULT 0")
            exec("ALTER TABLE sync_peer ADD COLUMN my_cursor INTEGER NOT NULL DEFAULT 0")
            exec("PRAGMA user_version = 3")
        }
        if (userVersion() < 4) {
            // Round 19 completion: downloads as files, history import (like Android/iPad), sync log.
            exec("CREATE TABLE IF NOT EXISTS download (song_id TEXT PRIMARY KEY NOT NULL, path TEXT NOT NULL, size INTEGER NOT NULL, created_at INTEGER NOT NULL)")
            exec(
                """CREATE TABLE IF NOT EXISTS history_import (
                    id INTEGER PRIMARY KEY AUTOINCREMENT, source TEXT NOT NULL, file_name TEXT NOT NULL,
                    created_at INTEGER NOT NULL, imported INTEGER NOT NULL, unmatched INTEGER NOT NULL)""",
            )
            exec(
                """CREATE TABLE IF NOT EXISTS sync_log (
                    id INTEGER PRIMARY KEY AUTOINCREMENT, time INTEGER NOT NULL, peer TEXT NOT NULL,
                    kind TEXT NOT NULL, detail TEXT NOT NULL)""",
            )
            exec("PRAGMA user_version = 4")
        }
    }

    // ---- downloads ----

    @Synchronized
    fun setDownload(songId: String, path: String, size: Long) {
        conn.prepareStatement("INSERT OR REPLACE INTO download(song_id, path, size, created_at) VALUES(?,?,?,?)").use { st ->
            st.setString(1, songId)
            st.setString(2, path)
            st.setLong(3, size)
            st.setLong(4, System.currentTimeMillis())
            st.executeUpdate()
        }
    }

    @Synchronized
    fun removeDownload(songId: String) {
        conn.prepareStatement("DELETE FROM download WHERE song_id = ?").use { it.setString(1, songId); it.executeUpdate() }
    }

    /** song id → file path of downloaded songs. */
    @Synchronized
    fun downloads(): Map<String, String> =
        conn.createStatement().use { st -> st.executeQuery("SELECT song_id, path FROM download").use { rs -> buildMap { while (rs.next()) put(rs.getString(1), rs.getString(2)) } } }

    @Synchronized
    fun downloadedTracks(): List<Track> =
        conn.createStatement().use { st ->
            st.executeQuery("SELECT s.* FROM download d JOIN song s ON s.id = d.song_id ORDER BY d.created_at DESC").use { rs -> buildList { while (rs.next()) add(rs.track()) } }
        }

    // ---- history import ----

    data class ImportRow(val id: Long, val source: String, val fileName: String, val createdAt: Long, val imported: Int, val unmatched: Int)

    /** Writes matched plays of one import (marked with its id: not synced, removable as a whole). */
    @Synchronized
    fun addImport(source: String, fileName: String, plays: List<Triple<Track, Long, Pair<Long, Boolean>>>, unmatched: Int): Long =
        transaction {
            val id =
                conn.prepareStatement("INSERT INTO history_import(source, file_name, created_at, imported, unmatched) VALUES(?,?,?,?,?)", java.sql.Statement.RETURN_GENERATED_KEYS).use { st ->
                    st.setString(1, source)
                    st.setString(2, fileName)
                    st.setLong(3, System.currentTimeMillis())
                    st.setInt(4, plays.size)
                    st.setInt(5, unmatched)
                    st.executeUpdate()
                    st.generatedKeys.use { it.next(); it.getLong(1) }
                }
            for ((t, ts, rest) in plays) {
                upsertSong(t)
                val (played, skipped) = rest
                conn.prepareStatement(
                    "INSERT OR IGNORE INTO event(uid, song_id, timestamp, play_time, duration_ms, source, skipped, import_id) VALUES(?,?,?,?,?,?,?,?)",
                ).use { st ->
                    st.setString(1, "imp-$id-" + SyncIds.eventUid(t.id, ts, played))
                    st.setString(2, t.id)
                    st.setLong(3, ts)
                    st.setLong(4, played)
                    st.setObject(5, t.durationMs)
                    st.setString(6, source)
                    st.setInt(7, if (skipped) 1 else 0)
                    st.setLong(8, id)
                    st.executeUpdate()
                }
            }
            id
        }

    @Synchronized
    fun imports(): List<ImportRow> =
        conn.createStatement().use { st ->
            st.executeQuery("SELECT * FROM history_import ORDER BY created_at DESC").use { rs ->
                buildList { while (rs.next()) add(ImportRow(rs.getLong("id"), rs.getString("source"), rs.getString("file_name"), rs.getLong("created_at"), rs.getInt("imported"), rs.getInt("unmatched"))) }
            }
        }

    /** Undo an import: its plays disappear, the rest of the history stays. */
    @Synchronized
    fun undoImport(id: Long) =
        transaction {
            conn.prepareStatement("DELETE FROM event WHERE import_id = ?").use { it.setLong(1, id); it.executeUpdate() }
            conn.prepareStatement("DELETE FROM history_import WHERE id = ?").use { it.setLong(1, id); it.executeUpdate() }
        }

    /** Song id → play times (ms), for import de-duplication. */
    @Synchronized
    fun playTimesBySong(): Map<String, List<Long>> =
        conn.createStatement().use { st ->
            st.executeQuery("SELECT song_id, timestamp FROM event ORDER BY timestamp").use { rs ->
                val m = HashMap<String, MutableList<Long>>()
                while (rs.next()) m.getOrPut(rs.getString(1)) { mutableListOf() } += rs.getLong(2)
                m
            }
        }

    /** All known songs (import matching against the library first). */
    @Synchronized
    fun allSongs(): List<Track> =
        conn.createStatement().use { st -> st.executeQuery("SELECT * FROM song").use { rs -> buildList { while (rs.next()) add(rs.track()) } } }

    // ---- sync log ("last synced", conflicts) ----

    data class SyncLogRow(val time: Long, val peer: String, val kind: String, val detail: String)

    @Synchronized
    fun clearSyncLog() {
        conn.createStatement().use { it.executeUpdate("DELETE FROM sync_log") }
    }

    @Synchronized
    fun addSyncLog(peer: String, kind: String, detail: String) {
        conn.prepareStatement("INSERT INTO sync_log(time, peer, kind, detail) VALUES(?,?,?,?)").use { st ->
            st.setLong(1, System.currentTimeMillis())
            st.setString(2, peer)
            st.setString(3, kind)
            st.setString(4, detail)
            st.executeUpdate()
        }
        exec("DELETE FROM sync_log WHERE id NOT IN (SELECT id FROM sync_log ORDER BY id DESC LIMIT 300)")
    }

    @Synchronized
    fun syncLog(limit: Int = 100): List<SyncLogRow> =
        conn.prepareStatement("SELECT time, peer, kind, detail FROM sync_log ORDER BY id DESC LIMIT ?").use { st ->
            st.setInt(1, limit)
            st.executeQuery().use { rs -> buildList { while (rs.next()) add(SyncLogRow(rs.getLong(1), rs.getString(2), rs.getString(3), rs.getString(4))) } }
        }

    /** Runs [block] in one transaction (nested calls join the outer one). */
    @Synchronized
    fun <T> transaction(block: () -> T): T {
        if (!conn.autoCommit) return block()
        conn.autoCommit = false
        try {
            val r = block()
            conn.commit()
            return r
        } catch (t: Throwable) {
            conn.rollback()
            throw t
        } finally {
            conn.autoCommit = true
        }
    }

    internal val connection: Connection get() = conn

    @Synchronized
    fun meta(key: String): String? =
        conn.prepareStatement("SELECT value FROM meta WHERE key = ?").use { st ->
            st.setString(1, key)
            st.executeQuery().use { if (it.next()) it.getString(1) else null }
        }

    @Synchronized
    fun setMeta(key: String, value: String) {
        conn.prepareStatement("INSERT INTO meta(key, value) VALUES(?, ?) ON CONFLICT(key) DO UPDATE SET value = excluded.value").use { st ->
            st.setString(1, key)
            st.setString(2, value)
            st.executeUpdate()
        }
    }

    @Synchronized
    fun upsertSong(t: Track, now: Long = System.currentTimeMillis()) {
        conn.prepareStatement(
            """INSERT INTO song(id, title, artists, album, duration_ms, thumbnail, source, updated_at)
               VALUES(?,?,?,?,?,?,?,?)
               ON CONFLICT(id) DO UPDATE SET title=excluded.title, artists=excluded.artists,
                 album=COALESCE(excluded.album, song.album), duration_ms=COALESCE(excluded.duration_ms, song.duration_ms),
                 thumbnail=COALESCE(excluded.thumbnail, song.thumbnail), source=excluded.source, updated_at=excluded.updated_at""",
        ).use { st ->
            st.setString(1, t.id)
            st.setString(2, t.title)
            st.setString(3, t.artists)
            st.setString(4, t.album)
            st.setObject(5, t.durationMs)
            st.setString(6, t.thumbnail)
            st.setString(7, t.source)
            st.setLong(8, now)
            st.executeUpdate()
        }
    }

    @Synchronized
    fun insertEvent(t: Track, timestampMs: Long, playedMs: Long, durationMs: Long?, skipped: Boolean, device: String? = null): String {
        upsertSong(t)
        val uid = SyncIds.eventUid(t.id, timestampMs, playedMs)
        conn.prepareStatement(
            "INSERT OR IGNORE INTO event(uid, song_id, timestamp, play_time, duration_ms, source, skipped, device) VALUES(?,?,?,?,?,?,?,?)",
        ).use { st ->
            st.setString(1, uid)
            st.setString(2, t.id)
            st.setLong(3, timestampMs)
            st.setLong(4, playedMs)
            st.setObject(5, durationMs)
            st.setString(6, t.source)
            st.setInt(7, if (skipped) 1 else 0)
            st.setString(8, device)
            st.executeUpdate()
        }
        return uid
    }

    @Synchronized
    fun insertSkip(t: Track, timestampMs: Long, playedMs: Long, durationMs: Long?, device: String? = null): String {
        upsertSong(t)
        val uid = SyncIds.skipUid(t.id, timestampMs, playedMs)
        conn.prepareStatement(
            "INSERT OR IGNORE INTO listen_skip(uid, song_id, timestamp, play_time, duration_ms, source, device) VALUES(?,?,?,?,?,?,?)",
        ).use { st ->
            st.setString(1, uid)
            st.setString(2, t.id)
            st.setLong(3, timestampMs)
            st.setLong(4, playedMs)
            st.setObject(5, durationMs)
            st.setString(6, t.source)
            st.setString(7, device)
            st.executeUpdate()
        }
        return uid
    }

    private fun ResultSet.track(prefix: String = ""): Track =
        Track(
            id = getString(prefix + "id"),
            title = getString(prefix + "title"),
            artists = getString(prefix + "artists"),
            album = getString(prefix + "album"),
            durationMs = getLong(prefix + "duration_ms").takeIf { !wasNull() },
            thumbnail = getString(prefix + "thumbnail"),
            source = getString(prefix + "source"),
        )

    @Synchronized
    fun recentHistory(limit: Int = 200): List<HistoryEntry> =
        conn.prepareStatement(
            """SELECT s.*, e.timestamp AS e_ts, e.play_time AS e_played, e.skipped AS e_skipped
               FROM event e JOIN song s ON s.id = e.song_id ORDER BY e.timestamp DESC LIMIT ?""",
        ).use { st ->
            st.setInt(1, limit)
            st.executeQuery().use { rs ->
                buildList {
                    while (rs.next()) add(HistoryEntry(rs.track(), rs.getLong("e_ts"), rs.getLong("e_played"), rs.getInt("e_skipped") != 0))
                }
            }
        }

    /** Events plus skips below the threshold (as skipped), for [HistoryMixes]. Times in the local zone. */
    @Synchronized
    fun historyPlays(zone: ZoneId = ZoneId.systemDefault()): List<HistoryMixes.Play> =
        conn.createStatement().use { st ->
            st.executeQuery(
                """SELECT song_id, timestamp, play_time, duration_ms, skipped FROM event
                   UNION ALL SELECT song_id, timestamp, play_time, duration_ms, 1 FROM listen_skip""",
            ).use { rs ->
                buildList {
                    while (rs.next()) {
                        add(
                            HistoryMixes.Play(
                                songId = rs.getString(1),
                                time = LocalDateTime.ofInstant(Instant.ofEpochMilli(rs.getLong(2)), zone),
                                playedMs = rs.getLong(3),
                                durationMs = rs.getLong(4).takeIf { !rs.wasNull() },
                                skipped = rs.getInt(5) != 0,
                            ),
                        )
                    }
                }
            }
        }

    @Synchronized
    fun songs(ids: List<String>): List<Track> {
        if (ids.isEmpty()) return emptyList()
        val byId = HashMap<String, Track>()
        ids.distinct().chunked(500).forEach { chunk ->
            conn.prepareStatement("SELECT * FROM song WHERE id IN (" + chunk.joinToString(",") { "?" } + ")").use { st ->
                chunk.forEachIndexed { i, id -> st.setString(i + 1, id) }
                st.executeQuery().use { rs -> while (rs.next()) rs.track().let { byId[it.id] = it } }
            }
        }
        return ids.mapNotNull { byId[it] }
    }

    @Synchronized
    fun setLiked(t: Track, liked: Boolean, now: Long = System.currentTimeMillis()) {
        upsertSong(t, now)
        conn.prepareStatement("UPDATE song SET liked_at = ?, updated_at = ? WHERE id = ?").use { st ->
            if (liked) st.setLong(1, now) else st.setNull(1, java.sql.Types.INTEGER)
            st.setLong(2, now)
            st.setString(3, t.id)
            st.executeUpdate()
        }
    }

    /** Title of a song in the library (for the sync log), or null. */
    @Synchronized
    fun songTitle(id: String): String? =
        conn.prepareStatement("SELECT title FROM song WHERE id = ?").use { st ->
            st.setString(1, id)
            st.executeQuery().use { rs -> if (rs.next()) rs.getString(1) else null }
        }

    @Synchronized
    fun isLiked(id: String): Boolean =
        conn.prepareStatement("SELECT liked_at FROM song WHERE id = ?").use { st ->
            st.setString(1, id)
            st.executeQuery().use { rs ->
                if (!rs.next()) return@use false
                rs.getLong(1)
                !rs.wasNull()
            }
        }

    @Synchronized
    fun likedSongs(): List<Track> =
        conn.createStatement().use { st ->
            st.executeQuery("SELECT * FROM song WHERE liked_at IS NOT NULL ORDER BY liked_at DESC").use { rs ->
                buildList { while (rs.next()) add(rs.track()) }
            }
        }

    @Synchronized
    fun createPlaylist(name: String, tracks: List<Track>, now: Long = System.currentTimeMillis()): String {
        val id = UUID.randomUUID().toString()
        transaction {
            tracks.forEach { upsertSong(it, now) }
            conn.prepareStatement("INSERT INTO playlist(id, name, created_at, updated_at) VALUES(?,?,?,?)").use { st ->
                st.setString(1, id)
                st.setString(2, name)
                st.setLong(3, now)
                st.setLong(4, now)
                st.executeUpdate()
            }
            conn.prepareStatement("INSERT INTO playlist_song(playlist_id, position, song_id) VALUES(?,?,?)").use { st ->
                tracks.forEachIndexed { i, t ->
                    st.setString(1, id)
                    st.setInt(2, i)
                    st.setString(3, t.id)
                    st.addBatch()
                }
                st.executeBatch()
            }
        }
        return id
    }

    @Synchronized
    fun playlists(): List<Playlist> =
        conn.createStatement().use { st ->
            st.executeQuery(
                """SELECT p.id, p.name, p.created_at, (SELECT COUNT(*) FROM playlist_song ps WHERE ps.playlist_id = p.id) AS n
                   FROM playlist p ORDER BY p.created_at DESC""",
            ).use { rs -> buildList { while (rs.next()) add(Playlist(rs.getString(1), rs.getString(2), rs.getLong(3), rs.getInt(4))) } }
        }

    @Synchronized
    fun playlistTracks(id: String): List<Track> =
        conn.prepareStatement(
            "SELECT s.* FROM playlist_song ps JOIN song s ON s.id = ps.song_id WHERE ps.playlist_id = ? ORDER BY ps.position",
        ).use { st ->
            st.setString(1, id)
            st.executeQuery().use { rs -> buildList { while (rs.next()) add(rs.track()) } }
        }

    /** Appends [t] to playlist [id] (no duplicates). */
    @Synchronized
    fun addToPlaylist(id: String, t: Track, now: Long = System.currentTimeMillis()) =
        transaction {
            upsertSong(t, now)
            conn.prepareStatement(
                """INSERT INTO playlist_song(playlist_id, position, song_id)
                   SELECT ?, COALESCE((SELECT MAX(position) + 1 FROM playlist_song WHERE playlist_id = ?), 0), ?
                   WHERE NOT EXISTS (SELECT 1 FROM playlist_song WHERE playlist_id = ? AND song_id = ?)""",
            ).use { st ->
                st.setString(1, id)
                st.setString(2, id)
                st.setString(3, t.id)
                st.setString(4, id)
                st.setString(5, t.id)
                st.executeUpdate()
            }
            touchPlaylist(id, now)
        }

    @Synchronized
    fun removeFromPlaylist(id: String, songId: String, now: Long = System.currentTimeMillis()) =
        transaction {
            conn.prepareStatement("DELETE FROM playlist_song WHERE playlist_id = ? AND song_id = ?").use { st ->
                st.setString(1, id)
                st.setString(2, songId)
                st.executeUpdate()
            }
            touchPlaylist(id, now)
        }

    private fun touchPlaylist(id: String, now: Long) =
        conn.prepareStatement("UPDATE playlist SET updated_at = ? WHERE id = ?").use { st ->
            st.setLong(1, now)
            st.setString(2, id)
            st.executeUpdate()
        }

    @Synchronized
    fun deletePlaylist(id: String) {
        conn.prepareStatement("DELETE FROM playlist WHERE id = ?").use { st ->
            st.setString(1, id)
            st.executeUpdate()
        }
    }

    @Synchronized
    fun counts(): Pair<Int, Int> {
        fun count(sql: String) = conn.createStatement().use { st -> st.executeQuery(sql).use { if (it.next()) it.getInt(1) else 0 } }
        return count("SELECT COUNT(*) FROM event") to count("SELECT COUNT(*) FROM listen_skip")
    }

    override fun close() = conn.close()
}
