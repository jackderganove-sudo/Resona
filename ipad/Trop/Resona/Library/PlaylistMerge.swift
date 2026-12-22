//
//  PlaylistMerge.swift
//  Resona
//
//  Adds a whole playlist to another one. Songs that are already in the
//  target are skipped, with the same rule as "Remove duplicates" (same
//  video id, or same title + main artist). Same behaviour as PlaylistMerge
//  in Resona for Android.
//

import GRDB
import SwiftUI

enum PlaylistMerge {
    struct Outcome: Equatable, Sendable {
        var added = 0
        var skipped = 0
        var failed = 0

        /// "12 added, 3 already there"
        var text: String {
            if added == 0, failed > 0 { return String(localized: "Could not add the songs") }
            if added == 0 { return String(localized: "All songs are already in this playlist") }
            var parts = [String(format: String(localized: "%d added"), added)]
            if skipped > 0 { parts.append(String(format: String(localized: "%d already there"), skipped)) }
            if failed > 0 { parts.append(String(format: String(localized: "%d could not be added"), failed)) }
            return parts.joined(separator: ", ")
        }
    }

    /// Songs of `source` that are not in `existing` yet, in order and each only once.
    static func missing(existing: [SongItem], source: [SongItem]) -> [SongItem] {
        var ids = Set(existing.map(\.videoId))
        var keys = Set(existing.compactMap { key($0) })
        return source.filter { song in
            let isKnownId = !ids.insert(song.videoId).inserted
            let isKnownTitle = key(song).map { !keys.insert($0).inserted } ?? false
            return !isKnownId && !isKnownTitle
        }
    }

    /// Title + main artist. Titles made only of symbols have none: those compare by id alone.
    private static func key(_ song: SongItem) -> String? {
        func normalized(_ text: String) -> String {
            text.lowercased().filter { $0.isLetter || $0.isNumber }
        }
        let title = normalized(song.title)
        guard !title.isEmpty else { return nil }
        // Stored songs can hold all artists in one name ("A, B").
        let artist = song.artists.first?.name.split(separator: ",").first.map(String.init) ?? ""
        return title + "|" + normalized(artist)
    }

    /// All songs of a library playlist; YouTube playlists are loaded in full.
    @MainActor
    static func songs(of playlist: PlaylistEntity) async throws -> [SongItem] {
        guard playlist.browseId != nil else { return try await storedSongs(playlistId: playlist.id) }
        let (firstPage, rows) = try await SyncBridge.playlistDetail.fetchPlaylistRows(playlistId: playlist.id)
        return PlaylistDetailViewModel.parsePlaylistDetail(firstPage: firstPage, rows: rows, playlistId: playlist.id).songs
    }

    @MainActor
    static func merge(_ source: [SongItem], into target: PlaylistEntity) async throws -> Outcome {
        // Read right before adding: the stored copy of a YouTube playlist can be empty or out of date.
        let existing = try await songs(of: target)
        let new = missing(existing: existing, source: source)
        var outcome = Outcome(skipped: source.count - new.count)
        guard !new.isEmpty else { return outcome }

        if target.browseId == nil {
            try await store(new, in: target.id)
            outcome.added = new.count
            return outcome
        }

        // Never opened on this device: store the songs it already has too, not only the new ones.
        if try await storedSongs(playlistId: target.id).isEmpty {
            try await store(existing, in: target.id)
        }
        try await storeSongs(new)
        for song in new {
            // Local files and Mixcloud/SoundCloud entries do not exist on YouTube.
            guard isYouTubeId(song.videoId) else {
                outcome.failed += 1
                continue
            }
            do {
                try await SyncBridge.mutations.addToPlaylist(playlistId: target.id, songId: song.videoId)
                outcome.added += 1
            } catch {
                outcome.failed += 1
                // Offline, signed out or someone else's playlist: the rest would fail as well.
                if outcome.added == 0, outcome.failed >= 3 {
                    outcome.failed = new.count
                    break
                }
            }
        }
        return outcome
    }

    static func isYouTubeId(_ id: String) -> Bool {
        id.range(of: "^[A-Za-z0-9_-]{11}$", options: .regularExpression) != nil
    }

    private static func storedSongs(playlistId: String) async throws -> [SongItem] {
        try await DatabaseService.shared.fetchAll(
            SongEntity.self,
            sql: """
                SELECT song.* FROM song JOIN playlist_song_map m ON m.song_id = song.id
                WHERE m.playlist_id = ? ORDER BY m.position, m.id
                """,
            arguments: [playlistId]
        ).toSongItems()
    }

    private static func row(_ song: SongItem) -> SongEntity {
        SongEntity.merging(existing: nil, id: song.videoId, title: song.title, artistName: song.artists.first?.name,
                           albumName: song.album, duration: song.duration, thumbnailUrl: song.thumbnailUrl)
    }

    private static func storeSongs(_ songs: [SongItem]) async throws {
        let rows = songs.map(row)
        try await DatabaseService.shared.write { db in
            for row in rows { try row.insert(db, onConflict: .ignore) }
        }
    }

    /// Appends `songs` to the stored playlist.
    private static func store(_ songs: [SongItem], in playlistId: String) async throws {
        let rows = songs.map(row)
        try await DatabaseService.shared.write { db in
            let last = try Int.fetchOne(db, sql: "SELECT MAX(position) FROM playlist_song_map WHERE playlist_id = ?",
                                        arguments: [playlistId]) ?? -1
            for (offset, row) in rows.enumerated() {
                try row.insert(db, onConflict: .ignore)
                try PlaylistSongMap(id: nil, playlistId: playlistId, songId: row.id, position: last + 1 + offset, setVideoId: nil)
                    .insert(db, onConflict: .ignore)
            }
            try db.execute(sql: """
                UPDATE playlist SET remote_song_count =
                    (SELECT COUNT(*) FROM playlist_song_map WHERE playlist_id = playlist.id)
                WHERE id = ?
                """, arguments: [playlistId])
        }
    }
}

// MARK: - Target picker

/// "Add to Playlist" for a whole playlist: tap a target, the row shows what was added.
struct PlaylistMergeSheet: View {
    let title: String
    /// The source playlist; it is not offered as a target.
    let sourceId: String
    let loadSongs: @MainActor () async throws -> [SongItem]

    private enum RowState: Equatable {
        case working
        case done(PlaylistMerge.Outcome)
        case failed
    }

    @Environment(\.dismiss) private var dismiss
    @State private var playlists: [PlaylistEntity]?
    @State private var states: [String: RowState] = [:]

    var body: some View {
        NavigationStack {
            Group {
                if let playlists {
                    if playlists.isEmpty {
                        ContentUnavailableView(
                            "No Playlists",
                            systemImage: "music.note.list",
                            description: Text("Create another playlist first, then you can add this one to it.")
                        )
                    } else {
                        List {
                            Section {
                                ForEach(playlists, id: \.id) { row($0) }
                            } header: {
                                Text("Only songs that are not in there yet are added.")
                                    .textCase(nil)
                            }
                        }
                    }
                } else {
                    ProgressView()
                        .frame(maxWidth: .infinity, maxHeight: .infinity)
                }
            }
            .navigationTitle(String(format: String(localized: "Add “%@” to"), title))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Done") { dismiss() }
                }
            }
            .task {
                let all = (try? await DatabaseService.shared.fetchPlaylists(limit: 500)) ?? []
                playlists = all.filter { $0.id != sourceId }
            }
        }
        .appSheetChrome()
    }

    private func row(_ playlist: PlaylistEntity) -> some View {
        Button {
            add(to: playlist)
        } label: {
            HStack {
                VStack(alignment: .leading, spacing: 2) {
                    Text(playlist.name)
                        .foregroundStyle(.m3OnSurface)
                    if let subtitle = subtitle(playlist) {
                        Text(subtitle)
                            .font(.footnote)
                            .foregroundStyle(.m3OnSurfaceVariant)
                    }
                }
                Spacer()
                switch states[playlist.id] {
                case .working:
                    ProgressView()
                case .done(let outcome) where outcome.added > 0 || outcome.failed == 0:
                    Image(systemName: "checkmark")
                        .foregroundStyle(.green)
                case .done, .failed:
                    Image(systemName: "exclamationmark.triangle")
                        .foregroundStyle(.orange)
                case nil:
                    EmptyView()
                }
            }
        }
        .disabled(states[playlist.id] == .working)
    }

    private func subtitle(_ playlist: PlaylistEntity) -> String? {
        switch states[playlist.id] {
        case .working: String(localized: "Adding songs…")
        case .done(let outcome): outcome.text
        case .failed: String(localized: "Could not add the songs")
        case nil: playlist.remoteSongCount.map(L10n.songs)
        }
    }

    /// Keeps running when the sheet is closed, so no playlist stays half filled.
    private func add(to playlist: PlaylistEntity) {
        guard states[playlist.id] != .working else { return }
        states[playlist.id] = .working
        Task { @MainActor in
            do {
                states[playlist.id] = .done(try await PlaylistMerge.merge(try await loadSongs(), into: playlist))
            } catch {
                states[playlist.id] = .failed
            }
        }
    }
}
