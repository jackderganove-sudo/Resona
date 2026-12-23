//
//  HistoryImportStore.swift
//  Resona
//
//  Round 18 point 3: history import (Settings › Content › Import history). Reads Last.fm /
//  Spotify / Google Takeout files or a Last.fm user's scrobbles, assigns every entry to a
//  song (ImportMatching: video ID, library, YouTube Music search; never a guess), shows a
//  preview and only then writes. Every import can be undone. Twin of HistoryImporter.kt.
//  iPadOS has no foreground service: the work runs while the app is open (plus the short
//  background time iOS grants). Logs only counts, never titles.
//

import Combine
import GRDB
import SwiftUI
import UIKit

@MainActor
final class HistoryImportStore: ObservableObject {
    static let shared = HistoryImportStore()

    enum Phase: Sendable, Equatable { case reading, lastfmPages, matching }

    enum Failure: Sendable, Equatable { case noEntries, unknownFormat, lastfmUser, lastfmKey, network, other }

    struct Row: Sendable {
        var songId: String
        var time: Date
        var playedMs: Int64?
        var durationMs: Int64?
        var skipped: Bool
    }

    struct Plan: Sendable {
        var source: HistoryImport.Source
        var label: String
        var preview: ImportMatching.Preview
        var rows: [Row]
        var newSongs: [SongEntity]
    }

    enum State {
        case idle
        case running(Phase, done: Int, total: Int)
        case preview(Plan)
        case importing
        case done(events: Int, skips: Int)
        case failed(Failure)

        var isBusy: Bool {
            switch self {
            case .running, .importing: return true
            default: return false
            }
        }
    }

    @Published private(set) var state: State = .idle
    @Published private(set) var imports: [HistoryImportRecord] = []
    private var task: Task<Void, Never>?
    private var backgroundTask: UIBackgroundTaskIdentifier = .invalid

    private struct Failed: Error { var reason: Failure }

    // MARK: Start / stop

    func analyzeFiles(_ urls: [URL]) {
        start { report in
            var all: [HistoryImport.Entry] = []
            var source: HistoryImport.Source?
            var names: [String] = []
            for (index, url) in urls.enumerated() {
                try Task.checkCancellation()
                await report(.running(.reading, done: index, total: urls.count))
                let access = url.startAccessingSecurityScopedResource()
                defer { if access { url.stopAccessingSecurityScopedResource() } }
                guard let data = try? Data(contentsOf: url) else { throw Failed(reason: .unknownFormat) }
                let head = String(decoding: data.prefix(4096), as: UTF8.self)
                guard let format = HistoryImport.detect(fileName: url.lastPathComponent, head: head) else { throw Failed(reason: .unknownFormat) }
                source = source ?? HistoryImport.source(of: format)
                all += HistoryImport.parse(format, data: data).entries
                names.append(url.lastPathComponent)
            }
            let label = (names.first ?? "") + (names.count > 1 ? " +\(names.count - 1)" : "")
            return (all.sorted { $0.timeMs < $1.timeMs }, source ?? .lastfm, label)
        }
    }

    func analyzeLastFm(user: String) {
        let name = user.trimmingCharacters(in: .whitespaces)
        start { report in
            (try await Self.readLastFm(user: name, report: report), .lastfm, "Last.fm: \(name)")
        }
    }

    func cancel() {
        task?.cancel()
        task = nil
        state = .idle
        endBackground()
    }

    func reset() {
        guard !state.isBusy else { return }
        state = .idle
    }

    private func start(_ read: @escaping @Sendable (@escaping @Sendable (State) async -> Void) async throws -> ([HistoryImport.Entry], HistoryImport.Source, String)) {
        guard !state.isBusy else { return }
        state = .running(.reading, done: 0, total: 1)
        beginBackground()
        task = Task.detached(priority: .userInitiated) { [weak self] in
            let report: @Sendable (State) async -> Void = { s in await MainActor.run { self?.state = s } }
            do {
                let (entries, source, label) = try await read(report)
                guard !entries.isEmpty else { throw Failed(reason: .noEntries) }
                let plan = try await Self.match(entries: entries, source: source, label: label, report: report)
                await report(.preview(plan))
                Log.db.info("History import preview: \(entries.count) entries")
            } catch is CancellationError {
                await report(.idle)
            } catch let failed as Failed {
                await report(.failed(failed.reason))
            } catch {
                Log.db.error("History import failed: \(error.localizedDescription)")
                await report(.failed(.other))
            }
            await MainActor.run { self?.endBackground() }
        }
    }

    private func beginBackground() {
        guard backgroundTask == .invalid else { return }
        backgroundTask = UIApplication.shared.beginBackgroundTask(withName: "HistoryImport") { [weak self] in
            Task { @MainActor in self?.endBackground() }
        }
    }

    private func endBackground() {
        guard backgroundTask != .invalid else { return }
        UIApplication.shared.endBackgroundTask(backgroundTask)
        backgroundTask = .invalid
    }

    // MARK: Last.fm

    nonisolated private static func readLastFm(user: String, report: @escaping @Sendable (State) async -> Void) async throws -> [HistoryImport.Entry] {
        let key = LastFMDefaults.apiKey
        guard !key.isEmpty else { throw Failed(reason: .lastfmKey) }
        var out: [HistoryImport.Entry] = []
        var page = 1, pages = 1
        while page <= pages {
            try Task.checkCancellation()
            await report(.running(.lastfmPages, done: page - 1, total: pages))
            var components = URLComponents(string: LastFMDefaults.baseUrl)!
            components.queryItems = [
                URLQueryItem(name: "method", value: "user.getrecenttracks"), URLQueryItem(name: "user", value: user),
                URLQueryItem(name: "api_key", value: key), URLQueryItem(name: "format", value: "json"),
                URLQueryItem(name: "limit", value: "200"), URLQueryItem(name: "page", value: String(page)),
            ]
            var body: Data?
            for attempt in 0..<3 {
                if let (data, response) = try? await URLSession.shared.data(from: components.url!), let http = response as? HTTPURLResponse {
                    if http.statusCode == 404 { throw Failed(reason: .lastfmUser) }
                    if http.statusCode == 200 { body = data; break }
                }
                try await Task.sleep(nanoseconds: UInt64(attempt + 1) * 1_000_000_000)
            }
            guard let body else { throw Failed(reason: .network) }
            if page == 1 { pages = HistoryImport.lastFmTotalPages(body) ?? 1 }
            out += HistoryImport.parseLastFmJson(body).entries
            page += 1
            try await Task.sleep(nanoseconds: 200_000_000)
        }
        return out.sorted { $0.timeMs < $1.timeMs }
    }

    // MARK: Matching

    nonisolated private static func search(title: String, artist: String) async -> [SongItem]? {
        guard let json = try? await InnerTubeClient.tropShared.search(query: "\(title) \(artist)", params: SpotifyMatcher.songsFilter, client: .webRemix) else {
            return nil
        }
        let songs = SearchParser.parseSearchResults(from: json).flatMap(\.items).compactMap { item -> SongItem? in
            if case .song(let song) = item { return song }
            return nil
        }
        return Array(songs.prefix(8))
    }

    nonisolated private static func entity(for song: SongItem) -> SongEntity {
        let now = Date()
        return SongEntity(id: song.videoId, title: song.title,
                          artistName: song.artists.isEmpty ? nil : song.artists.map(\.name).joined(separator: ", "),
                          albumName: song.album, duration: song.duration,
                          thumbnailUrl: song.thumbnailUrl ?? ArtworkURLs.fallback(for: song.videoId),
                          liked: false, totalPlayTime: 0, inLibrary: nil, libraryAddToken: "", libraryRemoveToken: "",
                          isEpisode: false, isUploaded: false, isVideo: song.isMusicVideo, createDate: now, modifyDate: now)
    }

    nonisolated private static func match(entries: [HistoryImport.Entry], source: HistoryImport.Source, label: String,
                                          report: @escaping @Sendable (State) async -> Void) async throws -> Plan {
        let db = DatabaseService.shared
        var newSongs: [String: SongEntity] = [:]
        var songIdByEntry = [String?](repeating: nil, count: entries.count)

        // 1. Video IDs (Takeout): taken directly; songs not in the database get a row.
        let videoIds = Array(Set(entries.compactMap(\.videoId)))
        let known: Set<String> = try await db.read { d in
            var found = Set<String>()
            for chunk in DatabaseService.chunked(videoIds) {
                found.formUnion(try String.fetchAll(d, sql: "SELECT id FROM song WHERE id IN (\(DatabaseService.placeholders(count: chunk.count)))",
                                                    arguments: StatementArguments(chunk)))
            }
            return found
        }
        for (i, e) in entries.enumerated() {
            guard let id = e.videoId else { continue }
            songIdByEntry[i] = id
            if !known.contains(id), newSongs[id] == nil {
                var song = SongItem(videoId: id, title: e.title.isEmpty ? id : e.title,
                                    artists: e.artist.isEmpty ? [] : [YTArtist(name: e.artist)], duration: 0, isExplicit: false)
                song.thumbnailUrl = "https://i.ytimg.com/vi/\(id)/hqdefault.jpg"
                newSongs[id] = entity(for: song)
            }
        }

        // 2. Title/artist (Last.fm, Spotify): library first, then YouTube Music search, cached.
        let groups = Dictionary(grouping: entries.indices.filter { entries[$0].videoId == nil }) {
            ImportMatching.key(title: entries[$0].title, artist: entries[$0].artist)
        }
        if !groups.isEmpty {
            let library: [String: [SongEntity]] = try await db.read { d in
                Dictionary(grouping: try SongEntity.fetchAll(d, sql: "SELECT * FROM song WHERE is_episode = 0 AND title != ''")) {
                    ImportMatching.normalizeTitle($0.title)
                }
            }
            var done = 0
            var failuresInRow = 0
            let retryAfter = Date().addingTimeInterval(-7 * 24 * 3600)
            for (key, members) in groups {
                try Task.checkCancellation()
                await report(.running(.matching, done: done, total: groups.count))
                done += 1
                let sample = entries[members[0]]
                let cachedMatch: (String?, Date)? = try await db.read { d in
                    guard let row = try GRDB.Row.fetchOne(d, sql: "SELECT song_id, checked_at FROM import_match WHERE key = ?", arguments: [key]) else { return nil }
                    return (row["song_id"], row["checked_at"])
                }
                var songId: String?
                if let cachedMatch, cachedMatch.0 != nil || cachedMatch.1 > retryAfter {
                    songId = cachedMatch.0
                } else {
                    let local = (library[ImportMatching.normalizeTitle(sample.title)] ?? []).map {
                        ImportMatching.Candidate(id: $0.id, title: $0.title, artists: [$0.artistName ?? ""], durationSeconds: $0.duration > 0 ? $0.duration : nil)
                    }
                    songId = ImportMatching.pick(title: sample.title, artist: sample.artist, durationMs: sample.durationMs, candidates: local)?.id
                    var searched = true
                    if songId == nil {
                        if let results = await search(title: sample.title, artist: sample.artist) {
                            failuresInRow = 0
                            let candidates = results.map {
                                ImportMatching.Candidate(id: $0.videoId, title: $0.title, artists: $0.artists.map(\.name), durationSeconds: $0.duration > 0 ? $0.duration : nil)
                            }
                            if let hit = ImportMatching.pick(title: sample.title, artist: sample.artist, durationMs: sample.durationMs, candidates: candidates),
                               let item = results.first(where: { $0.videoId == hit.id }) {
                                songId = hit.id
                                let exists = try await db.read { d in try SongEntity.fetchOne(d, key: hit.id) != nil }
                                if !exists { newSongs[hit.id] = entity(for: item) }
                            }
                        } else {
                            searched = false
                            failuresInRow += 1
                            if failuresInRow >= 5 { throw Failed(reason: .network) }
                        }
                        try await Task.sleep(nanoseconds: 120_000_000)
                    }
                    if searched {
                        let value = songId
                        try await db.write { d in
                            try d.execute(sql: "INSERT OR REPLACE INTO import_match (key, song_id, checked_at) VALUES (?, ?, ?)",
                                          arguments: [key, value, Date()])
                        }
                    }
                }
                if let songId { for i in members { songIdByEntry[i] = songId } }
            }
        }

        // 3. Song lengths for the "skipped" rule and the listening time.
        let ids = Array(Set(songIdByEntry.compactMap { $0 }))
        var durations: [String: Int64] = try await db.read { d in
            try DatabaseService.fetchSongMapByIds(ids, db: d).compactMapValues { $0.duration > 0 ? Int64($0.duration) * 1000 : nil }
        }
        for (id, song) in newSongs where song.duration > 0 { durations[id] = Int64(song.duration) * 1000 }

        // 4. Duplicates against the history and inside the file.
        let existing: [String: [Int64]] = try await db.read { d in
            var map: [String: [Int64]] = [:]
            for row in try GRDB.Row.fetchAll(d, sql: "SELECT song_id, timestamp FROM event") {
                guard let id: String = row["song_id"], let t: Date = row["timestamp"] else { continue }
                map[id, default: []].append(Int64(t.timeIntervalSince1970 * 1000))
            }
            return map.mapValues { $0.sorted() }
        }
        let matchedIdx = entries.indices.filter { songIdByEntry[$0] != nil }
        let planned = matchedIdx.map { (songIdByEntry[$0]!, entries[$0].timeMs) }
        let keep = ImportMatching.dedupe(existing: existing, planned: planned).map { matchedIdx[$0] }
        let rows = keep.map { i -> Row in
            let e = entries[i], id = songIdByEntry[i]!
            return Row(songId: id, time: Date(timeIntervalSince1970: Double(e.timeMs) / 1000), playedMs: e.playedMs,
                       durationMs: durations[id], skipped: e.skipped)
        }
        var counts: [String: (String, String, Int)] = [:]
        for i in entries.indices where songIdByEntry[i] == nil {
            let e = entries[i]
            let k = e.title + "\u{1F}" + e.artist
            counts[k] = (e.title, e.artist, (counts[k]?.2 ?? 0) + 1)
        }
        let unmatched = counts.values.sorted { $0.2 != $1.2 ? $0.2 > $1.2 : $0.0 < $1.0 }
            .map { ImportMatching.Preview.Unmatched(title: $0.0, artist: $0.1, count: $0.2) }
        let preview = ImportMatching.Preview(total: entries.count, matched: matchedIdx.count, duplicates: matchedIdx.count - keep.count,
                                             firstMs: entries.map(\.timeMs).min(), lastMs: entries.map(\.timeMs).max(), unmatched: unmatched)
        let used = Set(rows.map(\.songId))
        return Plan(source: source, label: label, preview: preview, rows: rows, newSongs: newSongs.values.filter { used.contains($0.id) })
    }

    // MARK: Writing

    func commit() {
        guard case .preview(let plan) = state else { return }
        state = .importing
        beginBackground()
        task = Task.detached(priority: .userInitiated) { [weak self] in
            do {
                let (events, skips) = try await DatabaseService.shared.writeReturning { db -> (Int, Int) in
                    for song in plan.newSongs { try song.insert(db, onConflict: .ignore) }
                    let record = HistoryImportRecord(id: nil, source: plan.source.rawValue, label: plan.label, createdAt: Date(),
                                                     eventCount: 0, skipCount: 0, firstTimestamp: plan.rows.map(\.time).min(),
                                                     lastTimestamp: plan.rows.map(\.time).max())
                    try record.insert(db)
                    let importId = db.lastInsertedRowID
                    var events = 0, skips = 0
                    for r in plan.rows {
                        let source = ListenRules.source(of: r.songId)
                        if let played = r.playedMs, played < HistoryImport.importSkipMs {
                            try ListenSkip(id: nil, songId: r.songId, timestamp: r.time, playTime: played, durationMs: r.durationMs,
                                           source: source, importId: importId).insert(db)
                            skips += 1
                        } else {
                            let played = r.playedMs ?? r.durationMs ?? 0
                            let skipped = r.skipped || (r.playedMs.map { ListenRules.isSkipped(playedMs: $0, durationMs: r.durationMs) } ?? false)
                            var event = Event(id: nil, songId: r.songId, timestamp: r.time, playTime: played, source: source,
                                              durationMs: r.durationMs, skipped: skipped, importId: importId)
                            event = try event.inserted(db, onConflict: .ignore)
                            if db.changesCount > 0 { events += 1 }
                        }
                    }
                    try db.execute(sql: "UPDATE history_import SET event_count = ?, skip_count = ? WHERE id = ?", arguments: [events, skips, importId])
                    return (events, skips)
                }
                Log.db.info("History import: \(events) plays, \(skips) skips")
                await MainActor.run { self?.state = .done(events: events, skips: skips) }
            } catch {
                Log.db.error("History import write failed: \(error.localizedDescription)")
                await MainActor.run { self?.state = .failed(.other) }
            }
            await MainActor.run {
                self?.endBackground()
                Task { await self?.loadImports() }
                Task { await HistoryMixesStore.shared.refresh(force: true) }
            }
        }
    }

    func loadImports() async {
        imports = (try? await DatabaseService.shared.read { db in
            try HistoryImportRecord.order(Column("created_at").desc).fetchAll(db)
        }) ?? []
    }

    func undo(_ record: HistoryImportRecord) async {
        guard let id = record.id else { return }
        try? await DatabaseService.shared.write { db in
            try db.execute(sql: "DELETE FROM event WHERE import_id = ?", arguments: [id])
            try db.execute(sql: "DELETE FROM listen_skip WHERE import_id = ?", arguments: [id])
            try db.execute(sql: "DELETE FROM history_import WHERE id = ?", arguments: [id])
        }
        await loadImports()
        await HistoryMixesStore.shared.refresh(force: true)
    }
}
