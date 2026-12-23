//
//  StickSync.swift
//  Resona
//
//  PS5 stick on the iPad (round 12, released after the PS5 test: Android's
//  format 2 plays, the PS5 shows no covers for USB music): the same layout and
//  manifest as Resona-Android — chosen
//  playlists as Music/<Playlist>/<Nr> - <Artist> - <Title>.m4a, manifest
//  Music/.resona-sync.json with a format version, FAT32-safe names, only
//  files the manifest knows are moved or deleted. The stick is picked with
//  the document picker (security-scoped bookmark), sync is manual. A song with
//  an imported FLAC gets that file unchanged (best quality, can be switched off).
//

import Foundation
import GRDB

enum StickFileNames {
    private static let forbidden = CharacterSet(charactersIn: "\\/:*?\"<>|").union(.controlCharacters)
    private static let reserved = ["CON", "PRN", "AUX", "NUL"] + (1...9).flatMap { ["COM\($0)", "LPT\($0)"] }

    /// Same rules as Android's ResonaFileNames.safe.
    static func safe(_ name: String, maxLength: Int = 80) -> String {
        var out = name.precomposedStringWithCanonicalMapping
            .components(separatedBy: .whitespacesAndNewlines).filter { !$0.isEmpty }.joined(separator: " ")
        out = String(out.unicodeScalars.map { forbidden.contains($0) ? "_" : Character($0) })
        out = out.trimmingCharacters(in: CharacterSet(charactersIn: ". "))
        if out.utf16.count > maxLength {
            var cut = ""
            for ch in out where (cut + String(ch)).utf16.count <= maxLength { cut.append(ch) }
            out = cut.trimmingCharacters(in: CharacterSet(charactersIn: ". "))
        }
        if out.isEmpty { out = "_" }
        if reserved.contains(out.uppercased()) { out += "_" }
        return out
    }

    static func song(number: Int?, artist: String, title: String, ext: String = "m4a") -> String {
        var parts: [String] = []
        if let number { parts.append(String(format: "%02d", number)) }
        if !artist.trimmingCharacters(in: .whitespaces).isEmpty { parts.append(safe(artist, maxLength: 60)) }
        parts.append(safe(title, maxLength: 90))
        return safe(parts.joined(separator: " - "), maxLength: 160) + "." + ext
    }

    /// Case-insensitive, as FAT32 compares names.
    static func unique(_ name: String, taken: Set<String>) -> String {
        let lower = Set(taken.map { $0.lowercased() })
        guard lower.contains(name.lowercased()) else { return name }
        let dot = name.lastIndex(of: ".") ?? name.endIndex
        let stem = String(name[..<dot]), ext = String(name[dot...])
        var n = 2
        while lower.contains("\(stem) (\(n))\(ext)".lowercased()) { n += 1 }
        return "\(stem) (\(n))\(ext)"
    }
}

/// Manifest in the same JSON format as Android (version, songs, folders, playlists).
struct StickManifest: Codable, Equatable {
    struct Song: Codable, Equatable {
        var path: String
        var size: Int64 = 0
        var title: String = ""
        var artist: String = ""
        var format: Int = 0

        init(path: String, size: Int64 = 0, title: String = "", artist: String = "", format: Int = 0) {
            self.path = path; self.size = size; self.title = title; self.artist = artist; self.format = format
        }

        // Android (kotlinx) leaves default values out of the JSON.
        init(from decoder: Decoder) throws {
            let c = try decoder.container(keyedBy: CodingKeys.self)
            path = try c.decode(String.self, forKey: .path)
            size = try c.decodeIfPresent(Int64.self, forKey: .size) ?? 0
            title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
            artist = try c.decodeIfPresent(String.self, forKey: .artist) ?? ""
            format = try c.decodeIfPresent(Int.self, forKey: .format) ?? 0
        }
    }

    init(version: Int = 1, songs: [String: Song] = [:], folders: [String: String] = [:], playlists: [String: [String]] = [:]) {
        self.version = version; self.songs = songs; self.folders = folders; self.playlists = playlists
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        version = try c.decodeIfPresent(Int.self, forKey: .version) ?? 1
        songs = try c.decodeIfPresent([String: Song].self, forKey: .songs) ?? [:]
        folders = try c.decodeIfPresent([String: String].self, forKey: .folders) ?? [:]
        playlists = try c.decodeIfPresent([String: [String]].self, forKey: .playlists) ?? [:]
    }

    var version = 1
    var songs: [String: Song] = [:]
    var folders: [String: String] = [:]
    var playlists: [String: [String]] = [:]

    /// iPad files (ffmpeg, "M4A " brand, stco, JPEG cover) already have Android's format 2.
    static let currentFormat = 2

    static func decode(_ data: Data?) -> StickManifest {
        guard let data, let m = try? JSONDecoder().decode(StickManifest.self, from: data) else { return StickManifest() }
        return m
    }

    func encoded() -> Data {
        let encoder = JSONEncoder()
        encoder.outputFormatting = [.prettyPrinted, .sortedKeys]
        return (try? encoder.encode(self)) ?? Data()
    }
}

enum StickStep: Equatable {
    case add(songId: String, path: String)
    case move(songId: String, from: String, to: String)
    case delete(songId: String, path: String)
    case renameFolder(playlistId: String, from: String, to: String)
    case deleteFolder(playlistId: String, folder: String)
}

/// Port of Android's ResonaFilePlan for the stick (one copy per playlist).
enum StickPlan {
    struct Playlist { let id: String; let name: String; let songIds: [String] }
    struct SongInfo {
        let title: String
        let artist: String
        /// Another one only if the file on the stick is an imported FLAC or MP3.
        var ext = "m4a"
    }

    static func plan(old: StickManifest, playlists: [Playlist], info: (String) -> SongInfo?) -> ([StickStep], StickManifest) {
        var steps: [StickStep] = []
        var folders: [String: String] = [:]
        var takenFolders = Set<String>()
        for p in playlists {
            let name = StickFileNames.unique(StickFileNames.safe(p.name), taken: takenFolders)
            takenFolders.insert(name)
            folders[p.id] = name
        }
        var deleted = Set<String>()
        var renamed: [String: String] = [:]
        for (id, oldName) in old.folders {
            if let newName = folders[id] {
                if newName != oldName { steps.append(.renameFolder(playlistId: id, from: oldName, to: newName)); renamed[oldName] = newName }
            } else {
                steps.append(.deleteFolder(playlistId: id, folder: oldName)); deleted.insert(oldName)
            }
        }
        var wanted: [(key: String, path: String)] = []
        var takenNames: [String: Set<String>] = [:]
        for p in playlists {
            let folder = folders[p.id]!
            var seen = Set<String>()
            for (index, songId) in p.songIds.enumerated() where !seen.contains(songId) {
                seen.insert(songId)
                guard let song = info(songId) else { continue }
                let name = StickFileNames.unique(StickFileNames.song(number: index + 1, artist: song.artist, title: song.title, ext: song.ext),
                                                 taken: takenNames[folder, default: []])
                takenNames[folder, default: []].insert(name)
                wanted.append(("\(p.id)/\(songId)", "\(folder)/\(name)"))
            }
        }
        let wantedPaths = Dictionary(wanted.map { ($0.key, $0.path) }, uniquingKeysWith: { a, _ in a })
        func afterRename(_ path: String) -> String {
            guard let slash = path.firstIndex(of: "/") else { return path }
            let folder = String(path[..<slash])
            return renamed[folder].map { $0 + path[slash...] } ?? path
        }
        var songs: [String: StickManifest.Song] = [:]
        var deletes: [StickStep] = [], moves: [StickStep] = [], adds: [StickStep] = []
        for (key, song) in old.songs {
            let path = afterRename(song.path)
            let songId = String(key.split(separator: "/").last ?? "")
            if let target = wantedPaths[key], fileExtension(target) != fileExtension(path) {
                // Another format is another file: added again below.
                deletes.append(.delete(songId: songId, path: path))
            } else if let target = wantedPaths[key] {
                var moved = song
                moved.path = target
                if target != path { moves.append(.move(songId: songId, from: path, to: target)) }
                if song.format < StickManifest.currentFormat, target == path { adds.append(.add(songId: songId, path: target)) }
                songs[key] = moved
            } else if !deleted.contains(String(song.path.split(separator: "/").first ?? "")) {
                deletes.append(.delete(songId: songId, path: path))
            }
        }
        for (key, path) in wanted where songs[key] == nil {
            let songId = String(key.split(separator: "/").last ?? "")
            adds.append(.add(songId: songId, path: path))
            let song = info(songId)
            songs[key] = StickManifest.Song(path: path, title: song?.title ?? "", artist: song?.artist ?? "")
        }
        let renames = steps.filter { if case .renameFolder = $0 { return true } else { return false } }
        let dropFolders = steps.filter { if case .deleteFolder = $0 { return true } else { return false } }
        let manifest = StickManifest(songs: songs, folders: folders,
                                     playlists: Dictionary(uniqueKeysWithValues: playlists.map { ($0.id, $0.songIds) }))
        return (renames + deletes + moves + dropFolders + adds, manifest)
    }

    private static func fileExtension(_ path: String) -> String { (path as NSString).pathExtension.lowercased() }
}

/// Manual sync with a stick picked in the document picker (bookmark kept).
@MainActor
final class StickSync {
    static let shared = StickSync()
    private let bookmarkKey = "resona.ps5Stick.bookmark"
    private let nameKey = "resona.ps5Stick.name"
    private let playlistsKey = "resona.ps5Stick.playlists"
    private let bestQualityKey = "resona.ps5Stick.bestQuality"
    private let compressKey = "resona.ps5Stick.compressIfFull"

    struct Result {
        var copied = 0
        var missing = 0
        /// Songs with a lossless file that are on the stick compressed.
        var compressed = 0
    }

    private struct Source {
        var url: URL
        /// Written as AAC, because the file itself does not fit.
        var convert = false

        var ext: String { convert ? "m4a" : url.pathExtension.lowercased() }
    }

    /// Imported formats that go on the stick unchanged; the PS5 reads no WAV, AIFF or OGG from USB.
    nonisolated static let directExtensions: Set<String> = ["flac", "mp3", "m4a"]

    /// Imported FLAC files instead of the downloads where there is one (default on).
    var bestQuality: Bool {
        get { UserDefaults.standard.object(forKey: bestQualityKey) as? Bool ?? true }
        set { UserDefaults.standard.set(newValue, forKey: bestQualityKey) }
    }

    /// Least played songs compressed when the stick is too small for all lossless files (default on).
    var compressIfFull: Bool {
        get { UserDefaults.standard.object(forKey: compressKey) as? Bool ?? true }
        set { UserDefaults.standard.set(newValue, forKey: compressKey) }
    }

    var selectedPlaylists: Set<String> {
        get { Set(UserDefaults.standard.stringArray(forKey: playlistsKey) ?? []) }
        set { UserDefaults.standard.set(Array(newValue), forKey: playlistsKey) }
    }

    func remember(stick url: URL) {
        guard url.startAccessingSecurityScopedResource() else { return }
        defer { url.stopAccessingSecurityScopedResource() }
        if let data = try? url.bookmarkData(options: [], includingResourceValuesForKeys: nil, relativeTo: nil) {
            UserDefaults.standard.set(data, forKey: bookmarkKey)
            UserDefaults.standard.set(url.lastPathComponent, forKey: nameKey)
        }
    }

    /// Name of the chosen stick, also while it is unplugged; nil only if none is chosen.
    var stickName: String? {
        if let name = stickURL?.lastPathComponent { return name }
        guard UserDefaults.standard.data(forKey: bookmarkKey) != nil else { return nil }
        return UserDefaults.standard.string(forKey: nameKey) ?? "USB"
    }

    var stickURL: URL? {
        guard let data = UserDefaults.standard.data(forKey: bookmarkKey) else { return nil }
        var stale = false
        return try? URL(resolvingBookmarkData: data, options: [], relativeTo: nil, bookmarkDataIsStale: &stale)
    }

    /// The file for the stick: the matching imported FLAC (other lossless formats are not on
    /// Sony's list for USB music, so those songs keep the download), the imported file itself
    /// if the playlist contains one, or the download (ffmpeg .m4a = format 2).
    private func source(for songId: String) async -> URL? {
        if bestQuality, let url = await LosslessPlayback.shared.fileURL(for: songId), url.pathExtension.lowercased() == "flac" {
            return url
        }
        guard let url = await DownloadManager.shared.localURL(for: songId) else { return nil }
        let ext = url.pathExtension.lowercased()
        return ext == "m4a" || (LocalMusicLibrary.isLocal(songId) && Self.directExtensions.contains(ext)) ? url : nil
    }

    /// Really on the stick, not only in the cache: iPadOS has no eject for apps, so "done" must mean it can be unplugged.
    private func flush(_ url: URL) {
        guard let handle = try? FileHandle(forWritingTo: url) else { return }
        try? handle.synchronize()
        try? handle.close()
    }

    private func fileSize(_ url: URL) -> Int64 {
        (try? FileManager.default.attributesOfItem(atPath: url.path)[.size] as? Int64) ?? 0
    }

    /// Replaces lossless files in `sources` by compressed ones until everything fits; returns how many.
    private func compressToFit(_ sources: inout [String: Source], playlists: [StickPlan.Playlist],
                               durations: [String: Int], capacity: Int64) async -> Int {
        let plays: [String: Int] = (try? await DatabaseService.shared.read { db in
            try Row.fetchAll(db, sql: "SELECT song_id, COUNT(*) AS plays FROM event WHERE skipped = 0 GROUP BY song_id")
                .reduce(into: [:]) { $0[$1["song_id"] as String] = $1["plays"] as Int }
        }) ?? [:]
        var copies: [String: Int] = [:]
        var order: [String] = []
        for playlist in playlists {
            for id in Set(playlist.songIds) { copies[id, default: 0] += 1 }
            order += playlist.songIds
        }
        var seen = Set<String>()
        var choice: [StickSpace.Song] = []
        var downloads: [String: URL] = [:]
        var other: Int64 = 0
        for id in order where seen.insert(id).inserted {
            guard let source = sources[id] else { continue }
            let bytes = fileSize(source.url)
            guard source.ext == "flac" else {
                other += StickSpace.onStick(bytes) * Int64(copies[id] ?? 1)
                continue
            }
            if let url = await DownloadManager.shared.localURL(for: id), url.pathExtension.lowercased() == "m4a" { downloads[id] = url }
            // AAC at 256 kbit/s if there is no download yet.
            let estimate = durations[id].flatMap { $0 > 0 ? Int64($0) * 33_000 + 100_000 : nil } ?? 8 * 1024 * 1024
            choice.append(.init(id: id, copies: copies[id] ?? 1, losslessBytes: bytes,
                                compressedBytes: downloads[id].map { fileSize($0) } ?? estimate, plays: plays[id] ?? 0))
        }
        let compressed = StickSpace.compressed(choice, otherBytes: other, capacity: capacity)
        for id in compressed {
            if let url = downloads[id] { sources[id] = Source(url: url) } else { sources[id]?.convert = true }
        }
        return compressed.count
    }

    /// Copies the chosen playlists' downloaded files; missing downloads are skipped (counted).
    func sync(allowDrop: Bool, progress: @escaping (Int, Int) -> Void) async throws -> Result {
        guard let root = stickURL else { throw CocoaError(.fileNoSuchFile) }
        guard root.startAccessingSecurityScopedResource() else { throw CocoaError(.fileReadNoPermission) }
        defer { root.stopAccessingSecurityScopedResource() }
        let fm = FileManager.default
        let music = root.appendingPathComponent("Music", isDirectory: true)
        try fm.createDirectory(at: music, withIntermediateDirectories: true)
        let manifestURL = music.appendingPathComponent(".resona-sync.json")
        let old = StickManifest.decode(try? Data(contentsOf: manifestURL))

        let selected = selectedPlaylists
        let rows: [(String, String, String, String, String?, Int?)] = try await DatabaseService.shared.read { db in
            try Row.fetchAll(db, sql: """
                SELECT p.id AS pid, p.name AS pname, m.song_id AS sid, s.title AS title, s.artist_name AS artist, s.duration AS duration
                FROM playlist p JOIN playlist_song_map m ON m.playlist_id = p.id JOIN song s ON s.id = m.song_id
                ORDER BY p.id, m.position
                """).map { row -> (String, String, String, String, String?, Int?) in
                    (row["pid"], row["pname"], row["sid"], row["title"], row["artist"], row["duration"])
                }
        }
        var order: [String] = []
        var byPlaylist: [String: (name: String, songs: [String])] = [:]
        var infos: [String: StickPlan.SongInfo] = [:]
        var durations: [String: Int] = [:]
        for (pid, name, sid, title, artist, duration) in rows where selected.contains(pid) {
            if byPlaylist[pid] == nil { order.append(pid); byPlaylist[pid] = (name, []) }
            byPlaylist[pid]!.songs.append(sid)
            infos[sid] = StickPlan.SongInfo(title: title, artist: artist ?? "")
            durations[sid] = duration
        }
        var sources: [String: Source] = [:]
        for sid in Array(infos.keys) {
            try Task.checkCancellation()
            guard let url = await source(for: sid) else { continue }
            sources[sid] = Source(url: url)
        }
        let playlists = order.map { StickPlan.Playlist(id: $0, name: byPlaylist[$0]!.name, songIds: byPlaylist[$0]!.songs) }
        var compressed = 0
        let free = (try? root.resourceValues(forKeys: [.volumeAvailableCapacityKey]))?.volumeAvailableCapacity ?? 0
        // 0 = the stick's file provider doesn't say.
        if bestQuality, compressIfFull, free > 0 {
            let dropped = Set(old.folders.filter { byPlaylist[$0.key] == nil }.values)
            let own = old.songs.values.filter { song in
                allowDrop || !dropped.contains(String(song.path.split(separator: "/").first ?? ""))
            }.reduce(Int64(0)) { $0 + fileSize(music.appendingPathComponent($1.path)) }
            compressed = await compressToFit(&sources, playlists: playlists, durations: durations, capacity: Int64(free) + own)
        }
        for (sid, source) in sources { infos[sid]?.ext = source.ext }
        var (steps, manifest) = StickPlan.plan(old: old, playlists: playlists, info: { infos[$0] })
        if !allowDrop {
            steps.removeAll { if case .deleteFolder = $0 { return true } else { return false } }
            for (key, song) in old.songs where manifest.songs[key] == nil && !playlists.contains(where: { key.hasPrefix($0.id + "/") }) {
                manifest.songs[key] = song
            }
            for (id, folder) in old.folders where manifest.folders[id] == nil { manifest.folders[id] = folder }
        }
        func finishMoves() {
            for case .move(_, let from, let to) in steps {
                let target = music.appendingPathComponent(to)
                try? fm.createDirectory(at: target.deletingLastPathComponent(), withIntermediateDirectories: true)
                try? fm.moveItem(at: music.appendingPathComponent(from + ".resona-move"), to: target)
            }
        }
        var movesFinished = false
        let total = steps.filter { if case .add = $0 { return true } else { return false } }.count
        var copied = 0, missing = 0, done = 0
        var pending = Set(steps.compactMap { step -> String? in if case .add(_, let path) = step { return path } else { return nil } })
        do {
            for step in steps {
                try Task.checkCancellation()
                switch step {
                case .renameFolder(_, let from, let to):
                    try? fm.moveItem(at: music.appendingPathComponent(from), to: music.appendingPathComponent(to))
                case .deleteFolder(_, let folder):
                    for song in old.songs.values where song.path.hasPrefix(folder + "/") {
                        try? fm.removeItem(at: music.appendingPathComponent(song.path))
                    }
                    let dir = music.appendingPathComponent(folder)
                    if (try? fm.contentsOfDirectory(atPath: dir.path))?.isEmpty == true { try? fm.removeItem(at: dir) }
                case .delete(_, let path):
                    try? fm.removeItem(at: music.appendingPathComponent(path))
                case .move(_, let from, _):
                    // Two phases, so renumbering (01 ↔ 02) never hits a file that is still there.
                    try? fm.moveItem(at: music.appendingPathComponent(from), to: music.appendingPathComponent(from + ".resona-move"))
                case .add(let songId, let path):
                    if !movesFinished { finishMoves(); movesFinished = true }
                    done += 1
                    progress(done, total)
                    guard let source = sources[songId] else {
                        missing += 1
                        manifest.songs = manifest.songs.filter { $0.value.path != path }
                        continue
                    }
                    let target = music.appendingPathComponent(path)
                    try fm.createDirectory(at: target.deletingLastPathComponent(), withIntermediateDirectories: true)
                    try? fm.removeItem(at: target)
                    if source.convert {
                        let file = try await DownloadManager.shared.compressedCopy(of: source.url, title: infos[songId]?.title ?? "",
                                                                                   artist: infos[songId]?.artist ?? "")
                        defer { try? fm.removeItem(at: file) }
                        try fm.copyItem(at: file, to: target)
                    } else {
                        try fm.copyItem(at: source.url, to: target)
                    }
                    flush(target)
                    if let key = manifest.songs.first(where: { $0.value.path == path })?.key {
                        manifest.songs[key]?.format = StickManifest.currentFormat
                        manifest.songs[key]?.size = (try? fm.attributesOfItem(atPath: target.path)[.size] as? Int64) ?? 0
                    }
                    pending.remove(path)
                    copied += 1
                }
            }
        } catch {
            // Stick full, pulled or cancelled: the manifest keeps what is really there, the next sync goes on.
            if !movesFinished { finishMoves() }
            manifest.songs = manifest.songs.filter { !pending.contains($0.value.path) }
            try? manifest.encoded().write(to: manifestURL, options: .atomic)
            throw error
        }
        if !movesFinished { finishMoves() }
        try manifest.encoded().write(to: manifestURL, options: .atomic)
        flush(manifestURL)
        return Result(copied: copied, missing: missing, compressed: compressed)
    }
}
