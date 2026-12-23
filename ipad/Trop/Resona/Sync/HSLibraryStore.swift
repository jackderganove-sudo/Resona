//
//  HSLibraryStore.swift
//  Resona
//
//  Round 19 point 4: the iPad library as a sync client (GRDB). Twin of AndroidSyncStore.kt.
//  Like/playlist sync state lives in two extra tables (resona_sync_like, resona_sync_playlist),
//  created on first use. Event uids are derived from song id, time (ms) and play time, so a play
//  that came from another device is recognised by those three values. Logs only counts.
//

import Foundation
import GRDB

struct HSLibraryStore: HSStore {
    let db: Database
    let device: HSDevice

    /// Likes written by the last apply, forwarded to YouTube afterwards (HomeSyncStore).
    final class Applied { var likes: [HSLike] = [] }
    let applied: Applied

    init(db: Database, device: HSDevice, applied: Applied = Applied()) throws {
        self.db = db
        self.device = device
        self.applied = applied
        try db.execute(sql: "CREATE TABLE IF NOT EXISTS resona_sync_like(song_id TEXT PRIMARY KEY NOT NULL, liked INTEGER NOT NULL, changed_at INTEGER NOT NULL)")
        try db.execute(sql: """
            CREATE TABLE IF NOT EXISTS resona_sync_playlist(id TEXT PRIMARY KEY NOT NULL, name TEXT NOT NULL,
            song_ids TEXT NOT NULL, changed_at INTEGER NOT NULL, deleted INTEGER NOT NULL)
            """)
    }

    static func ms(_ date: Date) -> Int64 { Int64((date.timeIntervalSince1970 * 1000).rounded()) }

    static func date(_ ms: Int64) -> Date { Date(timeIntervalSince1970: TimeInterval(ms) / 1000) }

    func refreshTracking(now: Int64) throws {
        var liked: [String: Int64?] = [:]
        for id in try String.fetchAll(db, sql: "SELECT id FROM song WHERE liked = 1") { liked[id] = .some(nil) }
        let oldLikes = try likeStates()
        let newLikes = HSMerge.trackLikes(stored: oldLikes, currentLiked: liked, now: now)
        try saveLikes(newLikes.values.filter { $0 != oldLikes[$0.songId] })

        let old = try playlistStates()
        let newPlaylists = HSMerge.trackPlaylists(stored: old, current: try localPlaylists(), now: now)
        try savePlaylists(newPlaylists.values.filter { $0 != old[$0.id] })
    }

    /// Own playlists (not YouTube playlists), songs in order.
    private func localPlaylists() throws -> [(id: String, name: String, songIds: [String])] {
        let rows = try Row.fetchAll(db, sql: "SELECT id, name FROM playlist WHERE browse_id IS NULL AND is_editable = 1 ORDER BY rowid")
        return try rows.map { row in
            let id: String = row["id"]
            let songs = try String.fetchAll(db, sql: "SELECT song_id FROM playlist_song_map WHERE playlist_id = ? ORDER BY position, id", arguments: [id])
            return (id: id, name: row["name"], songIds: songs)
        }
    }

    func likeStates() throws -> [String: HSLike] {
        var out: [String: HSLike] = [:]
        for row in try Row.fetchAll(db, sql: "SELECT song_id, liked, changed_at FROM resona_sync_like") {
            let id: String = row["song_id"]
            out[id] = HSLike(songId: id, liked: row["liked"], changedAt: row["changed_at"])
        }
        return out
    }

    private func saveLikes(_ likes: [HSLike]) throws {
        for l in likes {
            try db.execute(sql: "INSERT OR REPLACE INTO resona_sync_like(song_id, liked, changed_at) VALUES(?,?,?)",
                           arguments: [l.songId, l.liked, l.changedAt])
        }
    }

    func playlistStates() throws -> [String: HSPlaylist] {
        var out: [String: HSPlaylist] = [:]
        for row in try Row.fetchAll(db, sql: "SELECT id, name, song_ids, changed_at, deleted FROM resona_sync_playlist") {
            let id: String = row["id"]
            let json: String = row["song_ids"]
            let ids = (try? JSONDecoder().decode([String].self, from: Data(json.utf8))) ?? []
            out[id] = HSPlaylist(id: id, name: row["name"], songIds: ids, changedAt: row["changed_at"], deleted: row["deleted"])
        }
        return out
    }

    private func savePlaylists(_ list: [HSPlaylist]) throws {
        for p in list {
            let json = String(decoding: try JSONEncoder().encode(p.songIds), as: UTF8.self)
            try db.execute(sql: "INSERT OR REPLACE INTO resona_sync_playlist(id, name, song_ids, changed_at, deleted) VALUES(?,?,?,?,?)",
                           arguments: [p.id, p.name, json, p.changedAt, p.deleted])
        }
    }

    /// Cursor = (last event id << 32) | last skip id, like the other platforms.
    func changesSince(_ cursor: Int64) throws -> (HSBundle, Int64) {
        let afterEvent = cursor >> 32
        let afterSkip = cursor & 0xFFFF_FFFF
        var maxEvent = afterEvent
        var maxSkip = afterSkip
        var events: [HSEvent] = []
        for row in try Row.fetchAll(db, sql: """
            SELECT id, song_id, timestamp, play_time, duration_ms, skipped, source FROM event
            WHERE id > ? AND import_id IS NULL ORDER BY id
            """, arguments: [afterEvent]) {
            let id: Int64 = row["id"]
            maxEvent = max(maxEvent, id)
            let song: String = row["song_id"]
            let ts = Self.ms(row["timestamp"])
            let played: Int64 = row["play_time"]
            events.append(HSEvent(uid: HSIds.eventUid(songId: song, timestampMs: ts, playedMs: played), songId: song,
                                    timestamp: ts, playedMs: played, durationMs: row["duration_ms"],
                                    skipped: row["skipped"] ?? false, source: row["source"] ?? "youtube"))
        }
        maxEvent = max(maxEvent, try Int64.fetchOne(db, sql: "SELECT COALESCE(MAX(id), 0) FROM event") ?? 0)
        var skips: [HSSkip] = []
        for row in try Row.fetchAll(db, sql: """
            SELECT id, song_id, timestamp, play_time, duration_ms, source FROM listen_skip
            WHERE id > ? AND import_id IS NULL ORDER BY id
            """, arguments: [afterSkip]) {
            let id: Int64 = row["id"]
            maxSkip = max(maxSkip, id)
            let song: String = row["song_id"]
            let ts = Self.ms(row["timestamp"])
            let played: Int64 = row["play_time"]
            skips.append(HSSkip(uid: HSIds.skipUid(songId: song, timestampMs: ts, playedMs: played), songId: song,
                                  timestamp: ts, playedMs: played, durationMs: row["duration_ms"], source: row["source"] ?? "youtube"))
        }
        maxSkip = max(maxSkip, try Int64.fetchOne(db, sql: "SELECT COALESCE(MAX(id), 0) FROM listen_skip") ?? 0)
        return (HSBundle(events: events, skips: skips), (maxEvent << 32) | (maxSkip & 0xFFFF_FFFF))
    }

    func songs(_ ids: [String]) throws -> [HSSong] {
        var out: [HSSong] = []
        for chunk in stride(from: 0, to: ids.count, by: 500).map({ Array(ids[$0..<min($0 + 500, ids.count)]) }) {
            let marks = Array(repeating: "?", count: chunk.count).joined(separator: ",")
            for row in try Row.fetchAll(db, sql: """
                SELECT id, title, artist_name, album_name, duration, thumbnail_url FROM song WHERE id IN (\(marks))
                """, arguments: StatementArguments(chunk)) {
                let seconds: Int = row["duration"] ?? 0
                out.append(HSSong(id: row["id"], title: row["title"], artists: row["artist_name"] ?? "", album: row["album_name"],
                                    durationMs: seconds > 0 ? Int64(seconds) * 1000 : nil, thumbnail: row["thumbnail_url"]))
            }
        }
        return out
    }

    func addSongs(_ songs: [HSSong]) throws {
        let now = Date()
        for s in songs {
            if try Bool.fetchOne(db, sql: "SELECT 1 FROM song WHERE id = ?", arguments: [s.id]) != nil { continue }
            let entity = SongEntity(id: s.id, title: s.title, artistName: s.artists.isEmpty ? nil : s.artists,
                                    albumName: s.album, duration: Int((s.durationMs ?? 0) / 1000), thumbnailUrl: s.thumbnail,
                                    liked: false, totalPlayTime: 0, inLibrary: nil, libraryAddToken: "", libraryRemoveToken: "",
                                    isEpisode: false, isUploaded: false, isVideo: false, createDate: now, modifyDate: now)
            try entity.insert(db)
        }
    }

    func addEvents(_ events: [HSEvent]) throws -> Int {
        var added = 0
        for e in events {
            let ts = Self.date(e.timestamp)
            try db.execute(sql: """
                INSERT INTO event(song_id, timestamp, play_time, source, duration_ms, skipped)
                SELECT ?,?,?,?,?,? WHERE EXISTS (SELECT 1 FROM song WHERE id = ?)
                AND NOT EXISTS (SELECT 1 FROM event WHERE song_id = ? AND timestamp = ? AND play_time = ?)
                """, arguments: [e.songId, ts, e.playedMs, e.source, e.durationMs, e.skipped, e.songId, e.songId, ts, e.playedMs])
            added += db.changesCount
        }
        return added
    }

    func addSkips(_ skips: [HSSkip]) throws -> Int {
        var added = 0
        for e in skips {
            let ts = Self.date(e.timestamp)
            try db.execute(sql: """
                INSERT INTO listen_skip(song_id, timestamp, play_time, duration_ms, source)
                SELECT ?,?,?,?,? WHERE EXISTS (SELECT 1 FROM song WHERE id = ?)
                AND NOT EXISTS (SELECT 1 FROM listen_skip WHERE song_id = ? AND timestamp = ? AND play_time = ?)
                """, arguments: [e.songId, ts, e.playedMs, e.durationMs, e.source, e.songId, e.songId, ts, e.playedMs])
            added += db.changesCount
        }
        return added
    }

    func applyLikes(_ likes: [HSLike]) throws {
        let now = Date()
        for l in likes {
            // modify_date = now keeps the like through the YouTube liked-songs mirror's grace time
            try db.execute(sql: "UPDATE song SET liked = ?, modify_date = ? WHERE id = ?", arguments: [l.liked, now, l.songId])
        }
        applied.likes += likes
        try saveLikes(likes)
    }

    func logConflicts(peer: String, conflicts: [HSConflict]) throws {
        HSLog.shared.addConflicts(peer: peer, conflicts)
    }

    func applyPlaylists(_ playlists: [HSPlaylist]) throws {
        for p in playlists {
            let row = try Row.fetchOne(db, sql: "SELECT browse_id FROM playlist WHERE id = ?", arguments: [p.id])
            let exists = row != nil
            if let row, (row["browse_id"] as String?) != nil { continue } // never touch YouTube playlists
            if p.deleted {
                if exists {
                    try db.execute(sql: "DELETE FROM playlist_song_map WHERE playlist_id = ?", arguments: [p.id])
                    try db.execute(sql: "DELETE FROM playlist WHERE id = ?", arguments: [p.id])
                }
                continue
            }
            if exists {
                try db.execute(sql: "UPDATE playlist SET name = ? WHERE id = ?", arguments: [p.name, p.id])
                try db.execute(sql: "DELETE FROM playlist_song_map WHERE playlist_id = ?", arguments: [p.id])
            } else {
                try PlaylistEntity(id: p.id, browseId: nil, name: p.name, thumbnailUrl: nil, isEditable: true,
                                   bookmarkedAt: Self.date(p.changedAt), remoteSongCount: nil).insert(db)
            }
            var position = 0
            for sid in p.songIds {
                try db.execute(sql: """
                    INSERT INTO playlist_song_map(playlist_id, song_id, position) SELECT ?,?,? WHERE EXISTS (SELECT 1 FROM song WHERE id = ?)
                    """, arguments: [p.id, sid, position, sid])
                if db.changesCount > 0 { position += 1 }
            }
            try db.execute(sql: "UPDATE playlist SET remote_song_count = ? WHERE id = ?", arguments: [position, p.id])
        }
        try savePlaylists(playlists)
    }
}
