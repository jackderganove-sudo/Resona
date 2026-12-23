//
// Event.swift
// Trop
//
// Created by 686udjie on 30/06/2026.
//

import Foundation
import GRDB

struct Event: Codable, Hashable, FetchableRecord, PersistableRecord {
    var id: Int?
    var songId: String
    var timestamp: Date
    var playTime: Int64
    // Round 18 point 1: where the play came from and how it ended (ListenRules).
    var source: String = ListenRules.sourceYouTube
    /// Song length when played (ms), nil when unknown.
    var durationMs: Int64?
    /// Reached the history threshold but ended before half of the song.
    var skipped = false
    /// Set for imported plays (history_import.id), nil for plays in the app.
    var importId: Int64?

    static let databaseTableName = "event"

    enum CodingKeys: String, CodingKey {
        case id
        case songId = "song_id"
        case timestamp
        case playTime = "play_time"
        case source
        case durationMs = "duration_ms"
        case skipped
        case importId = "import_id"
    }

    init(id: Int?, songId: String, timestamp: Date, playTime: Int64, source: String = ListenRules.sourceYouTube,
         durationMs: Int64? = nil, skipped: Bool = false, importId: Int64? = nil) {
        self.id = id
        self.songId = songId
        self.timestamp = timestamp
        self.playTime = playTime
        self.source = source
        self.durationMs = durationMs
        self.skipped = skipped
        self.importId = importId
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decodeIfPresent(Int.self, forKey: .id)
        songId = try c.decode(String.self, forKey: .songId)
        timestamp = try c.decode(Date.self, forKey: .timestamp)
        playTime = try c.decode(Int64.self, forKey: .playTime)
        source = try c.decodeIfPresent(String.self, forKey: .source) ?? ListenRules.sourceYouTube
        durationMs = try c.decodeIfPresent(Int64.self, forKey: .durationMs)
        skipped = try c.decodeIfPresent(Bool.self, forKey: .skipped) ?? false
        importId = try c.decodeIfPresent(Int64.self, forKey: .importId)
    }
}

/// Round 18 point 1: a play that ended below the history threshold (a skip). Kept apart
/// from `event`, so statistics stay as before; the history mixes count these negatively.
struct ListenSkip: Codable, Hashable, FetchableRecord, PersistableRecord {
    var id: Int64?
    var songId: String
    var timestamp: Date
    var playTime: Int64
    var durationMs: Int64?
    var source: String
    var importId: Int64?

    static let databaseTableName = "listen_skip"

    enum CodingKeys: String, CodingKey {
        case id
        case songId = "song_id"
        case timestamp
        case playTime = "play_time"
        case durationMs = "duration_ms"
        case source
        case importId = "import_id"
    }
}

/// Round 18 point 3: one history import (Last.fm, Spotify, YouTube), undoable as a whole.
struct HistoryImportRecord: Codable, Hashable, Identifiable, FetchableRecord, PersistableRecord {
    var id: Int64?
    /// lastfm, spotify or youtube (HistoryImport.Source).
    var source: String
    var label: String
    var createdAt: Date
    var eventCount: Int
    var skipCount: Int
    var firstTimestamp: Date?
    var lastTimestamp: Date?

    static let databaseTableName = "history_import"

    enum CodingKeys: String, CodingKey {
        case id, source, label
        case createdAt = "created_at"
        case eventCount = "event_count"
        case skipCount = "skip_count"
        case firstTimestamp = "first_timestamp"
        case lastTimestamp = "last_timestamp"
    }
}

