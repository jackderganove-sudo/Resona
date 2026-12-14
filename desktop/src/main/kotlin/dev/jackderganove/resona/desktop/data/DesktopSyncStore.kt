package dev.jackderganove.resona.desktop.data

import dev.jackderganove.resona.sync.DeviceInfo
import dev.jackderganove.resona.sync.SyncBundle
import dev.jackderganove.resona.sync.SyncEvent
import dev.jackderganove.resona.sync.SyncLike
import dev.jackderganove.resona.sync.SyncMerge
import dev.jackderganove.resona.sync.SyncPlaylist
import dev.jackderganove.resona.sync.SyncSkip
import dev.jackderganove.resona.sync.SyncSong
import dev.jackderganove.resona.sync.SyncStore
import kotlinx.serialization.builtins.ListSerializer
import kotlinx.serialization.builtins.serializer
import kotlinx.serialization.json.Json
import java.sql.ResultSet

/**
 * The desktop library as a sync hub (Round 19 point 3). Cursor = (last event id shl 32) or
 * last skip id, so one number covers both tables.
 */
class DesktopSyncStore(
    private val db: Database,
    override val device: DeviceInfo,
) : SyncStore {
    private val conn get() = db.connection
    private val ids = ListSerializer(String.serializer())

    override fun <T> transaction(block: () -> T): T = db.transaction(block)

    override fun logConflicts(peer: String, conflicts: List<dev.jackderganove.resona.sync.SyncConflict>) =
        conflicts.forEach { db.addSyncLog(peer, "conflict", "${it.kind}|${it.resolution}|${it.id}|${it.name}") }

    override fun refreshTracking(now: Long) =
        synchronized(db) {
            db.transaction {
                val liked = HashMap<String, Long?>()
                query("SELECT id, liked_at FROM song WHERE liked_at IS NOT NULL") { liked[it.getString(1)] = it.getLong(2) }
                val oldLikes = likeStates()
                val newLikes = SyncMerge.trackLikes(oldLikes, liked, now)
                saveLikes(newLikes.values.filter { it != oldLikes[it.songId] })

                val current =
                    db.playlists().map { p -> p.id to (p.name to db.playlistTracks(p.id).map { it.id }) }
                val newPlaylists = SyncMerge.trackPlaylists(playlistStates(), current, now)
                val old = playlistStates()
                savePlaylists(newPlaylists.values.filter { it != old[it.id] })
            }
        }

    private fun query(sql: String, vararg args: Any?, row: (ResultSet) -> Unit) {
        conn.prepareStatement(sql).use { st ->
            args.forEachIndexed { i, a -> st.setObject(i + 1, a) }
            st.executeQuery().use { rs -> while (rs.next()) row(rs) }
        }
    }

    override fun likeStates(): Map<String, SyncLike> =
        synchronized(db) {
            buildMap { query("SELECT song_id, liked, changed_at FROM sync_like") { put(it.getString(1), SyncLike(it.getString(1), it.getInt(2) != 0, it.getLong(3))) } }
        }

    private fun saveLikes(likes: Collection<SyncLike>) {
        if (likes.isEmpty()) return
        conn.prepareStatement(
            "INSERT INTO sync_like(song_id, liked, changed_at) VALUES(?,?,?) ON CONFLICT(song_id) DO UPDATE SET liked = excluded.liked, changed_at = excluded.changed_at",
        ).use { st ->
            for (l in likes) {
                st.setString(1, l.songId)
                st.setInt(2, if (l.liked) 1 else 0)
                st.setLong(3, l.changedAt)
                st.addBatch()
            }
            st.executeBatch()
        }
    }

    override fun playlistStates(): Map<String, SyncPlaylist> =
        synchronized(db) {
            buildMap {
                query("SELECT id, name, song_ids, changed_at, deleted FROM sync_playlist") {
                    put(it.getString(1), SyncPlaylist(it.getString(1), it.getString(2), Json.decodeFromString(ids, it.getString(3)), it.getLong(4), it.getInt(5) != 0))
                }
            }
        }

    private fun savePlaylists(list: Collection<SyncPlaylist>) {
        if (list.isEmpty()) return
        conn.prepareStatement(
            """INSERT INTO sync_playlist(id, name, song_ids, changed_at, deleted) VALUES(?,?,?,?,?)
               ON CONFLICT(id) DO UPDATE SET name = excluded.name, song_ids = excluded.song_ids, changed_at = excluded.changed_at, deleted = excluded.deleted""",
        ).use { st ->
            for (p in list) {
                st.setString(1, p.id)
                st.setString(2, p.name)
                st.setString(3, Json.encodeToString(ids, p.songIds))
                st.setLong(4, p.changedAt)
                st.setInt(5, if (p.deleted) 1 else 0)
                st.addBatch()
            }
            st.executeBatch()
        }
    }

    override fun changesSince(cursor: Long): Pair<SyncBundle, Long> =
        synchronized(db) {
            val afterEvent = cursor ushr 32
            val afterSkip = cursor and 0xFFFF_FFFFL
            var maxEvent = afterEvent
            var maxSkip = afterSkip
            val events = ArrayList<SyncEvent>()
            query("SELECT id, uid, song_id, timestamp, play_time, duration_ms, skipped, source FROM event WHERE id > ? AND import_id IS NULL ORDER BY id", afterEvent) {
                maxEvent = maxOf(maxEvent, it.getLong(1))
                val dur = it.getLong(6).takeIf { _ -> !it.wasNull() }
                events += SyncEvent(it.getString(2), it.getString(3), it.getLong(4), it.getLong(5), dur, it.getInt(7) != 0, it.getString(8))
            }
            // import_id rows still move the cursor
            query("SELECT COALESCE(MAX(id), 0) FROM event") { maxEvent = maxOf(maxEvent, it.getLong(1)) }
            val skips = ArrayList<SyncSkip>()
            query("SELECT id, uid, song_id, timestamp, play_time, duration_ms, source FROM listen_skip WHERE id > ? AND import_id IS NULL ORDER BY id", afterSkip) {
                maxSkip = maxOf(maxSkip, it.getLong(1))
                val dur = it.getLong(6).takeIf { _ -> !it.wasNull() }
                skips += SyncSkip(it.getString(2), it.getString(3), it.getLong(4), it.getLong(5), dur, it.getString(7))
            }
            SyncBundle(events = events, skips = skips) to ((maxEvent shl 32) or (maxSkip and 0xFFFF_FFFFL))
        }

    override fun songs(ids: Collection<String>): List<SyncSong> =
        synchronized(db) {
            db.songs(ids.toList()).map { SyncSong(it.id, it.title, it.artists, it.album, it.durationMs, it.thumbnail, it.source) }
        }

    override fun addSongs(songs: List<SyncSong>) =
        synchronized(db) {
            conn.prepareStatement(
                "INSERT OR IGNORE INTO song(id, title, artists, album, duration_ms, thumbnail, source, updated_at) VALUES(?,?,?,?,?,?,?,?)",
            ).use { st ->
                val now = System.currentTimeMillis()
                for (s in songs) {
                    st.setString(1, s.id)
                    st.setString(2, s.title)
                    st.setString(3, s.artists)
                    st.setString(4, s.album)
                    st.setObject(5, s.durationMs)
                    st.setString(6, s.thumbnail)
                    st.setString(7, s.source)
                    st.setLong(8, now)
                    st.addBatch()
                }
                st.executeBatch()
            }
            Unit
        }

    override fun addEvents(events: List<SyncEvent>): Int =
        synchronized(db) {
            conn.prepareStatement(
                "INSERT OR IGNORE INTO event(uid, song_id, timestamp, play_time, duration_ms, source, skipped) SELECT ?,?,?,?,?,?,? WHERE EXISTS (SELECT 1 FROM song WHERE id = ?)",
            ).use { st ->
                events.sumOf { e ->
                    st.setString(1, e.uid)
                    st.setString(2, e.songId)
                    st.setLong(3, e.timestamp)
                    st.setLong(4, e.playedMs)
                    st.setObject(5, e.durationMs)
                    st.setString(6, e.source)
                    st.setInt(7, if (e.skipped) 1 else 0)
                    st.setString(8, e.songId)
                    st.executeUpdate()
                }
            }
        }

    override fun addSkips(skips: List<SyncSkip>): Int =
        synchronized(db) {
            conn.prepareStatement(
                "INSERT OR IGNORE INTO listen_skip(uid, song_id, timestamp, play_time, duration_ms, source) SELECT ?,?,?,?,?,? WHERE EXISTS (SELECT 1 FROM song WHERE id = ?)",
            ).use { st ->
                skips.sumOf { e ->
                    st.setString(1, e.uid)
                    st.setString(2, e.songId)
                    st.setLong(3, e.timestamp)
                    st.setLong(4, e.playedMs)
                    st.setObject(5, e.durationMs)
                    st.setString(6, e.source)
                    st.setString(7, e.songId)
                    st.executeUpdate()
                }
            }
        }

    override fun applyLikes(likes: List<SyncLike>) =
        synchronized(db) {
            conn.prepareStatement("UPDATE song SET liked_at = ? WHERE id = ?").use { st ->
                for (l in likes) {
                    if (l.liked) st.setLong(1, l.changedAt) else st.setNull(1, java.sql.Types.INTEGER)
                    st.setString(2, l.songId)
                    st.addBatch()
                }
                st.executeBatch()
            }
            saveLikes(likes)
        }

    override fun applyPlaylists(playlists: List<SyncPlaylist>) =
        synchronized(db) {
            for (p in playlists) {
                conn.prepareStatement("DELETE FROM playlist WHERE id = ?").use { st ->
                    st.setString(1, p.id)
                    st.executeUpdate()
                }
                if (!p.deleted) {
                    conn.prepareStatement("INSERT INTO playlist(id, name, created_at, updated_at) VALUES(?,?,?,?)").use { st ->
                        st.setString(1, p.id)
                        st.setString(2, p.name)
                        st.setLong(3, p.changedAt)
                        st.setLong(4, p.changedAt)
                        st.executeUpdate()
                    }
                    conn.prepareStatement(
                        "INSERT INTO playlist_song(playlist_id, position, song_id) SELECT ?,?,? WHERE EXISTS (SELECT 1 FROM song WHERE id = ?)",
                    ).use { st ->
                        var pos = 0
                        for (sid in p.songIds) {
                            st.setString(1, p.id)
                            st.setInt(2, pos)
                            st.setString(3, sid)
                            st.setString(4, sid)
                            if (st.executeUpdate() > 0) pos++
                        }
                    }
                }
            }
            savePlaylists(playlists)
        }
}
