//
//  HistoryMixesView.swift
//  Resona
//
//  Round 18 point 2: home section "For you from your history" (offline mixes from the
//  local history, HistoryMixes). Same mixes, texts and order as Android
//  (HistoryMixesScreens.kt); hidden while the history is too short.
//

import Combine
import GRDB
import SwiftUI

struct HistoryMixItem: Identifiable, Hashable, Sendable {
    var mix: HistoryMixes.Mix
    var songs: [SongItem]
    var id: String { mix.id }
}

@MainActor
final class HistoryMixesStore: ObservableObject {
    static let shared = HistoryMixesStore()

    /// nil until the first computation; empty while the section stays hidden.
    @Published private(set) var mixes: [HistoryMixItem]?
    private var lastRefresh: Date?
    private var running = false

    /// Recomputes at most once a minute (or always with `force`).
    func refresh(force: Bool = false) async {
        if running { return }
        if !force, let lastRefresh, Date().timeIntervalSince(lastRefresh) < 60 { return }
        running = true
        defer { running = false }
        lastRefresh = Date()
        mixes = (try? await Self.load()) ?? []
    }

    nonisolated static func loadPlays() async throws -> [HistoryMixes.Play] {
        try await DatabaseService.shared.read { db in
            try Row.fetchAll(db, sql: """
                SELECT song_id, timestamp, play_time, duration_ms, skipped FROM event
                UNION ALL
                SELECT song_id, timestamp, play_time, duration_ms, 1 FROM listen_skip
                """).compactMap { row -> HistoryMixes.Play? in
                guard let id: String = row["song_id"], let time: Date = row["timestamp"] else { return nil }
                return HistoryMixes.Play(songId: id, time: time, playedMs: row["play_time"] ?? 0,
                                         durationMs: row["duration_ms"], skipped: (row["skipped"] as Bool?) ?? false)
            }
        }
    }

    nonisolated static func load() async throws -> [HistoryMixItem] {
        let plays = try await loadPlays()
        let computed = HistoryMixes.compute(plays, now: Date())
        guard !computed.isEmpty else { return [] }
        let ids = Array(Set(computed.flatMap(\.songIds)))
        let songs = try await DatabaseService.shared.read { db in try DatabaseService.fetchSongMapByIds(ids, db: db) }
        return computed.compactMap { mix in
            let list = mix.songIds.compactMap { songs[$0] }.filter { !$0.isEpisode }.map(SongItem.init(entity:))
            return list.count >= HistoryMixes.minSongs ? HistoryMixItem(mix: mix, songs: list) : nil
        }
    }

    /// Saves the mix as a normal playlist "<title> · <date>"; returns its name.
    static func saveAsPlaylist(_ item: HistoryMixItem) async throws -> String {
        let name = HistoryMixTexts.playlistName(item.mix, today: Date())
        let id = "history-mix-" + UUID().uuidString
        let songs = item.songs
        try await DatabaseService.shared.write { db in
            let playlist = PlaylistEntity(id: id, browseId: nil, name: name, thumbnailUrl: songs.first?.thumbnailUrl,
                                          isEditable: true, bookmarkedAt: Date(), remoteSongCount: songs.count)
            try playlist.insert(db)
            for (position, song) in songs.enumerated() {
                try PlaylistSongMap(id: nil, playlistId: id, songId: song.videoId, position: position, setVideoId: nil).insert(db)
            }
        }
        return name
    }
}

/// Titles and subtitles, same wording and order as Android (HistoryMixTexts in Kotlin).
enum HistoryMixTexts {
    static func title(_ mix: HistoryMixes.Mix) -> String {
        switch mix.kind {
        case .oneYearAgo: return String(localized: "One year ago")
        case .thisTime: return String(localized: "At this time")
        case .underrated: return String(localized: "Underrated")
        case .longTime: return String(localized: "Long time no hear")
        case .onRepeat: return String(localized: "On repeat")
        case .discovered: return String(localized: "Discovered in \(monthName(mix))")
        }
    }

    static func subtitle(_ mix: HistoryMixes.Mix) -> String {
        switch mix.kind {
        case .oneYearAgo:
            let date = mix.date.map { DateFormatter.localizedString(from: $0, dateStyle: .long, timeStyle: .none) } ?? ""
            return String(localized: "Around \(date)")
        case .thisTime:
            let symbols = Calendar.current.standaloneWeekdaySymbols
            let day = mix.weekday.map { symbols[($0 - 1) % 7] } ?? ""
            let part: String
            switch mix.dayPart ?? .night {
            case .morning: part = String(localized: "\(day) morning")
            case .midday: part = String(localized: "\(day) midday")
            case .afternoon: part = String(localized: "\(day) afternoon")
            case .evening: part = String(localized: "\(day) evening")
            case .night: part = String(localized: "\(day) night")
            }
            return String(localized: "Typical for \(part)")
        case .underrated: return String(localized: "Heard in full, rarely played")
        case .longTime: return String(localized: "Former favourites, not played for over 2 months")
        case .onRepeat: return String(localized: "Your top songs of the last 30 days")
        case .discovered: return String(localized: "First heard that month")
        }
    }

    /// "Vor einem Jahr · 13.12.2026"
    static func playlistName(_ mix: HistoryMixes.Mix, today: Date) -> String {
        title(mix) + " · " + DateFormatter.localizedString(from: today, dateStyle: .medium, timeStyle: .none)
    }

    private static func monthName(_ mix: HistoryMixes.Mix) -> String {
        guard let month = mix.month else { return "" }
        let cal = Calendar.current
        let name = cal.standaloneMonthSymbols[cal.component(.month, from: month) - 1]
        let year = cal.component(.year, from: month)
        return year == cal.component(.year, from: Date()) ? name : "\(name) \(year)"
    }
}

/// Home shelf: one card per mix, opens the mix sheet.
struct HistoryMixesShelf: View {
    @ObservedObject private var store = HistoryMixesStore.shared
    @State private var open: HistoryMixItem?

    var body: some View {
        Group {
            if let mixes = store.mixes, !mixes.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    Text(String(localized: "For you from your history")).font(.title3.weight(.bold)).padding(.horizontal, 16)
                    ScrollView(.horizontal, showsIndicators: false) {
                        LazyHStack(alignment: .top, spacing: 12) {
                            ForEach(mixes) { item in
                                VStack(alignment: .leading, spacing: 4) {
                                    HistoryMixCollage(songs: item.songs).frame(width: 150, height: 150)
                                    Text(HistoryMixTexts.title(item.mix)).font(.subheadline).lineLimit(1)
                                    Text(HistoryMixTexts.subtitle(item.mix)).font(.caption).foregroundStyle(.secondary).lineLimit(2)
                                }
                                .frame(width: 150)
                                .contentShape(Rectangle())
                                .onTapGesture { open = item }
                                .accessibilityElement(children: .combine)
                                .accessibilityAddTraits(.isButton)
                            }
                        }
                        .padding(.horizontal, 16)
                    }
                }
            }
        }
        .task { await store.refresh() }
        .sheet(item: $open) { item in HistoryMixSheet(item: item).resonaGlassSheet() }
    }
}

/// Four covers in a 2×2 grid (fewer covers: the first one large).
struct HistoryMixCollage: View {
    let songs: [SongItem]

    var body: some View {
        let covers = Array(NSOrderedSet(array: songs.compactMap(\.thumbnailUrl)).array.compactMap { $0 as? String }.prefix(4))
        GeometryReader { geo in
            Group {
                if covers.count < 4 {
                    AsyncImageView(url: covers.first)
                } else {
                    let half = geo.size.width / 2
                    VStack(spacing: 0) {
                        ForEach(0..<2, id: \.self) { row in
                            HStack(spacing: 0) {
                                ForEach(0..<2, id: \.self) { col in
                                    AsyncImageView(url: covers[row * 2 + col]).frame(width: half, height: half).clipped()
                                }
                            }
                        }
                    }
                }
            }
            .frame(width: geo.size.width, height: geo.size.height)
        }
        .background(Color.secondary.opacity(0.15))
        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
    }
}

/// One mix: play, shuffle, save as playlist, song list.
struct HistoryMixSheet: View {
    let item: HistoryMixItem
    @Environment(\.dismiss) private var dismiss
    @State private var savedName: String?

    var body: some View {
        NavigationStack {
            List {
                Section {
                    HStack(spacing: 16) {
                        HistoryMixCollage(songs: item.songs).frame(width: 112, height: 112)
                        VStack(alignment: .leading, spacing: 4) {
                            Text(HistoryMixTexts.title(item.mix)).font(.title2.weight(.bold))
                            Text(HistoryMixTexts.subtitle(item.mix)).font(.subheadline).foregroundStyle(.secondary)
                            Text(String(localized: "\(item.songs.count) songs")).font(.caption).foregroundStyle(.secondary)
                        }
                    }
                    HStack(spacing: 12) {
                        Button { play(shuffle: false) } label: { Label(String(localized: "Play"), systemImage: "play.fill") }
                            .buttonStyle(.borderedProminent)
                        Button { play(shuffle: true) } label: { Label(String(localized: "Shuffle"), systemImage: "shuffle") }
                            .buttonStyle(.bordered)
                        Button {
                            Task { savedName = try? await HistoryMixesStore.saveAsPlaylist(item) }
                        } label: { Label(String(localized: "Save as playlist"), systemImage: "text.badge.plus") }
                            .buttonStyle(.bordered)
                            .accessibilityIdentifier("historyMix.save")
                    }
                    if let savedName {
                        Text(String(localized: "Saved playlist “\(savedName)”")).font(.footnote).foregroundStyle(.secondary)
                    }
                }
                Section {
                    ForEach(Array(item.songs.enumerated()), id: \.element.videoId) { index, song in
                        SongRowView(song: song, onTap: {
                            PlaybackQueue.play(item.songs, startIndex: index, log: Log.homeScreenView, context: "History mix")
                        })
                    }
                }
            }
            .listStyle(.plain)
            .navigationTitle(HistoryMixTexts.title(item.mix))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button { dismiss() } label: { Image(systemName: "xmark") }.accessibilityLabel(String(localized: "Close"))
                }
            }
        }
    }

    private func play(shuffle: Bool) {
        let songs = shuffle ? item.songs.shuffled() : item.songs
        PlaybackQueue.play(songs, startIndex: 0, log: Log.homeScreenView, context: "History mix")
    }
}
