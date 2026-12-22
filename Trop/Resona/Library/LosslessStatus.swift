//
//  LosslessStatus.swift
//  Resona
//
//  Which songs of the whole library or of one playlist are imported as lossless files
//  ("Local music") and which are still missing. Opened from Local music (with a playlist
//  picker) and from the menu of a playlist. Twin of resona/lossless in Resona-Android;
//  matching rules in LosslessMatching.
//

import GRDB
import SwiftUI

/// A song with its import state; `file` is the imported file that belongs to it.
struct LosslessSong: Identifiable, Sendable {
    let song: SongItem
    let state: LosslessMatching.State
    let file: SongItem?
    var id: String { song.videoId }
}

enum LosslessStatusLoader {
    /// Whole library: library, liked and songs of the saved playlists.
    static func librarySongs() async throws -> [SongItem] {
        try await songs(sql: """
            SELECT * FROM song
            WHERE is_episode = 0 AND title != ''
              AND (in_library IS NOT NULL OR liked = 1 OR id IN (
                  SELECT song_id FROM playlist_song_map
                  WHERE playlist_id IN (SELECT id FROM playlist WHERE bookmarked_at IS NOT NULL)))
            ORDER BY title COLLATE NOCASE, id
            """)
    }

    static func playlistSongs(_ playlistId: String) async throws -> [SongItem] {
        let entities = try await DatabaseService.shared.fetchAll(
            SongEntity.self,
            sql: "SELECT song.* FROM song JOIN playlist_song_map m ON m.song_id = song.id WHERE m.playlist_id = ? AND song.is_episode = 0 ORDER BY m.position",
            arguments: [playlistId]
        )
        return entities.map(item)
    }

    static func playlists() async throws -> [PlaylistEntity] {
        try await DatabaseService.shared.fetchAll(
            PlaylistEntity.self,
            sql: "SELECT * FROM playlist WHERE bookmarked_at IS NOT NULL ORDER BY name COLLATE NOCASE"
        )
    }

    private static func songs(sql: String) async throws -> [SongItem] {
        try await DatabaseService.shared.fetchAll(SongEntity.self, sql: sql).map(item)
    }

    private static func item(_ entity: SongEntity) -> SongItem {
        var item = SongItem(entity: entity)
        item.isVideo = entity.isVideo
        return item
    }

    static func compare(_ songs: [SongItem], with tracks: [LocalTrack]) async -> [LosslessSong] {
        await Task.detached(priority: .userInitiated) {
            let files = tracks.map(localFile)
            let index = LosslessMatching.Index(files)
            let items = Dictionary(tracks.map { ($0.id, $0.songItem) }, uniquingKeysWith: { first, _ in first })
            let own = Dictionary(files.map { ($0.id, $0) }, uniquingKeysWith: { first, _ in first })
            var seen: Set<String> = []
            return songs.compactMap { song -> LosslessSong? in
                guard ResonaSources.source(of: song.videoId) == .youtube, seen.insert(song.videoId).inserted else { return nil }
                // A playlist can contain the imported file itself.
                if let file = own[song.videoId] {
                    return LosslessSong(song: song, state: file.lossless ? .lossless : .lossy, file: song)
                }
                let match = index.match(.init(title: song.title, artists: song.artists.map(\.name),
                                              durationSeconds: song.duration, isVideo: song.isMusicVideo))
                return LosslessSong(song: song, state: match.state, file: match.fileId.flatMap { items[$0] })
            }
        }.value
    }

    private static func localFile(_ track: LocalTrack) -> LosslessMatching.LocalFile {
        let url = LocalMusicLibrary.folder.appendingPathComponent(track.fileName)
        let size = (try? url.resourceValues(forKeys: [.fileSizeKey]))?.fileSize ?? 0
        return .init(id: track.id, title: track.title, artists: track.artist.isEmpty ? [] : [track.artist],
                     durationSeconds: track.duration,
                     lossless: LosslessMatching.isLossless(format: url.pathExtension, sizeBytes: Int64(size), durationSeconds: track.duration))
    }
}

struct LosslessStatusView: View {
    /// Set when opened from a playlist: only its songs, no picker.
    var playlist: PlaylistDetailInfo?

    private enum Filter: CaseIterable { case all, missing, imported }

    private struct LoadKey: Equatable {
        var playlistId: String?
        var trackIds: [String]
    }

    @Environment(\.m3) private var m3
    private let library = LocalMusicLibrary.shared
    @State private var playlists: [PlaylistEntity] = []
    /// nil = whole library.
    @State private var playlistId: String?
    /// nil while loading.
    @State private var songs: [LosslessSong]?
    @State private var filter: Filter = .all

    var body: some View {
        let all = songs ?? []
        let imported = all.filter { $0.state == .lossless }
        let missing = all.filter { $0.state != .lossless }
        let shown = filter == .all ? all : (filter == .missing ? missing : imported)
        List {
            header(imported: imported.count, missing: missing.count)
                .listRowBackground(Color.clear)
                .listRowSeparator(.hidden)
            if songs == nil {
                ProgressView()
                    .frame(maxWidth: .infinity)
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
            } else if shown.isEmpty {
                Text(emptyText(noSongs: all.isEmpty))
                    .font(.m3(.bodyMedium))
                    .foregroundStyle(m3.onSurfaceVariant)
                    .listRowBackground(Color.clear)
                    .listRowSeparator(.hidden)
            }
            ForEach(Array(shown.enumerated()), id: \.element.id) { index, item in
                Button {
                    // Imported songs play from the file, the others as usual.
                    PlaybackQueue.play(shown.map { $0.file ?? $0.song }, startIndex: index, log: Log.downloadManager, context: "Lossless status")
                } label: {
                    row(item)
                }
                .buttonStyle(.plain)
                .listRowBackground(Color.clear)
            }
        }
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .miniPlayerTracksScroll()
        .navigationTitle("Lossless status")
        .task {
            if playlist == nil { playlists = (try? await LosslessStatusLoader.playlists()) ?? [] }
        }
        .task(id: LoadKey(playlistId: playlistId, trackIds: library.tracks.map(\.id))) { await load() }
        .accessibilityIdentifier("losslessStatus")
    }

    private func load() async {
        let source: [SongItem]
        if let playlist {
            source = playlist.songs
        } else if let playlistId {
            source = (try? await LosslessStatusLoader.playlistSongs(playlistId)) ?? []
        } else {
            source = (try? await LosslessStatusLoader.librarySongs()) ?? []
        }
        let compared = await LosslessStatusLoader.compare(source, with: library.tracks)
        guard !Task.isCancelled else { return }
        songs = compared
    }

    private func header(imported: Int, missing: Int) -> some View {
        VStack(alignment: .leading, spacing: 12) {
            if let playlist {
                Text(playlist.title).font(.m3(.titleMedium)).foregroundStyle(m3.onSurface)
            } else {
                sourcePicker
            }
            let total = imported + missing
            if total > 0 {
                Text(String(format: String(localized: "%d of %d songs imported as lossless"), imported, total))
                    .font(.m3(.titleMedium))
                    .foregroundStyle(m3.onSurface)
                ProgressView(value: Double(imported), total: Double(total)).tint(m3.primary)
            }
            if library.tracks.isEmpty {
                Text("No local files yet. Import your lossless files under “Local music”, then you see here which songs are still missing.")
                    .font(.m3(.bodyMedium))
                    .foregroundStyle(m3.onSurfaceVariant)
            }
            if total > 0 {
                ScrollView(.horizontal, showsIndicators: false) {
                    HStack(spacing: 10) {
                        chip(.all, String(format: String(localized: "All (%d)"), total))
                        chip(.missing, String(format: String(localized: "Missing (%d)"), missing))
                        chip(.imported, String(format: String(localized: "Imported (%d)"), imported))
                    }
                }
            }
        }
        .padding(.vertical, 4)
    }

    private var sourcePicker: some View {
        Menu {
            Button("Whole library") { select(nil) }
            ForEach(playlists, id: \.id) { entry in
                Button { select(entry.id) } label: { Text(verbatim: entry.name) }
            }
        } label: {
            HStack(spacing: 6) {
                if let name = playlists.first(where: { $0.id == playlistId })?.name {
                    Text(verbatim: name).lineLimit(1)
                } else {
                    Text("Whole library")
                }
                Image(systemName: "chevron.up.chevron.down").font(.system(size: 12, weight: .semibold))
            }
            .font(.m3(.titleMedium))
            .foregroundStyle(m3.primary)
            .contentShape(Rectangle())
        }
        .accessibilityIdentifier("losslessStatus.source")
    }

    private func select(_ id: String?) {
        guard id != playlistId else { return }
        songs = nil
        playlistId = id
    }

    private func chip(_ value: Filter, _ title: String) -> some View {
        M3Chip(title: title, isSelected: filter == value) { filter = value }
    }

    private func emptyText(noSongs: Bool) -> LocalizedStringKey {
        if noSongs { return "No saved songs here. Open or sync the playlist once so that Resona knows its songs." }
        return filter == .missing ? "Everything is imported as lossless." : "None of these songs is imported as lossless yet."
    }

    private func row(_ item: LosslessSong) -> some View {
        HStack(spacing: 12) {
            AsyncImageView(url: item.song.thumbnailUrl)
                .frame(width: 48, height: 48)
                .clipShape(RoundedRectangle(cornerRadius: 8, style: .continuous))
            VStack(alignment: .leading, spacing: 2) {
                Text(item.song.title).font(.m3(.bodyLarge)).foregroundStyle(m3.onSurface).lineLimit(1)
                Text(item.song.artists.map(\.name).joined(separator: ", "))
                    .font(.m3(.bodySmall)).foregroundStyle(m3.onSurfaceVariant).lineLimit(1)
            }
            Spacer(minLength: 0)
            stateLabel(item.state)
        }
        .contentShape(Rectangle())
    }

    private func stateLabel(_ state: LosslessMatching.State) -> some View {
        HStack(spacing: 6) {
            switch state {
            case .lossless: Text("Imported")
            case .lossy: Text("Compressed only")
            case .missing: Text("Missing")
            }
            Image(systemName: state == .lossless ? "checkmark.circle.fill" : "circle")
        }
        .font(.m3(.labelMedium))
        .foregroundStyle(state == .lossless ? m3.primary : (state == .lossy ? m3.tertiary : m3.onSurfaceVariant))
        .fixedSize()
    }
}

/// The same page for one playlist, as a sheet from its menu.
struct LosslessStatusSheet: View {
    let playlist: PlaylistDetailInfo
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            LosslessStatusView(playlist: playlist)
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) { Button("Close") { dismiss() } }
                }
        }
        .presentationBackground { ResonaGlassBackground() }
    }
}
