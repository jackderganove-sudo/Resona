// Resona – radio without repeats (round 15): songs played in the last X hours
// or among the last N songs are left out of radio batches; when a batch has
// nothing new, the radio reloads from the next seed instead of repeating.
// Several seeds take turns. Pure functions + a small play log; same rules and
// test cases as Android's resona/radio/RadioNoRepeat.kt.

import Foundation

enum RadioNoRepeat {
    static let defaultHours = 3
    static let defaultSongs = 50
    /// Seeds that take turns: the radio's own seed plus recently played radio songs.
    static let maxSeeds = 3
    /// Reload attempts per batch before giving up (never repeat instead).
    static let maxReloads = 3

    struct Play: Codable, Equatable {
        let id: String
        let atMs: Int64
    }

    struct Config: Equatable {
        var enabled = true
        var hours = RadioNoRepeat.defaultHours
        var songs = RadioNoRepeat.defaultSongs
    }

    /// Ids that must not come back: played within `hours` or among the last `songs` distinct songs.
    static func blocked(history: [Play], nowMs: Int64, config: Config) -> Set<String> {
        guard config.enabled else { return [] }
        let since = nowMs - Int64(max(0, config.hours)) * 3_600_000
        var result = Set(history.filter { $0.atMs >= since }.map(\.id))
        var recent: [String] = []
        for play in history.sorted(by: { $0.atMs > $1.atMs }) {
            if recent.count >= max(0, config.songs) { break }
            if !recent.contains(play.id) { recent.append(play.id) }
        }
        result.formUnion(recent)
        return result
    }

    /// Keeps candidates that are neither blocked nor already queued; `keep` (e.g. the playing song) always passes.
    static func fresh<T>(_ candidates: [T], id: (T) -> String, blocked: Set<String>,
                         alreadyQueued: Set<String> = [], keep: Set<String> = []) -> [T] {
        var seen = Set<String>()
        return candidates.filter { item in
            let key = id(item)
            guard seen.insert(key).inserted else { return false }
            if keep.contains(key) { return true }
            return !blocked.contains(key) && !alreadyQueued.contains(key)
        }
    }

    /// Round-robin merge of several seed batches, first occurrence wins.
    static func interleave<T>(_ batches: [[T]], id: (T) -> String) -> [T] {
        var seen = Set<String>()
        var result: [T] = []
        let longest = batches.map(\.count).max() ?? 0
        for i in 0..<longest {
            for batch in batches where i < batch.count {
                if seen.insert(id(batch[i])).inserted { result.append(batch[i]) }
            }
        }
        return result
    }

    /// The seeds that take turns: the radio's seed first, then the latest played songs of this radio.
    static func seeds(radioSeed: String, playedInRadio: [String]) -> [String] {
        var result: [String] = []
        for id in [radioSeed] + playedInRadio.reversed() where !result.contains(id) {
            result.append(id)
            if result.count == maxSeeds { break }
        }
        return result
    }

    /// Seed for reload number `reload` (0, 1, 2, …): the seeds alternate.
    static func seed(for seeds: [String], reload: Int) -> String? {
        guard !seeds.isEmpty else { return nil }
        return seeds[((reload % seeds.count) + seeds.count) % seeds.count]
    }

    // MARK: Play log (UserDefaults, newest last, ≤ 1000 entries)

    private static let logKey = "resona.radioPlayLog"
    private static let maxLog = 1000

    static func history() -> [Play] {
        guard let data = UserDefaults.standard.data(forKey: logKey),
              let plays = try? JSONDecoder().decode([Play].self, from: data) else { return [] }
        return plays
    }

    /// A song started playing (any source, not only radio).
    static func recordPlay(_ id: String, at date: Date = Date()) {
        guard !id.isEmpty else { return }
        var log = history()
        let ms = Int64(date.timeIntervalSince1970 * 1000)
        if let last = log.last, last.id == id, ms - last.atMs < 30_000 { return }
        log.append(Play(id: id, atMs: ms))
        if log.count > maxLog { log.removeFirst(log.count - maxLog) }
        if let data = try? JSONEncoder().encode(log) { UserDefaults.standard.set(data, forKey: logKey) }
    }

    /// The running radio: its seed, the radio songs played since, reloads so far.
    struct Session {
        var seed: String?
        var played: [String] = []
        var reloads = 0
    }

    @MainActor static var session = Session()

    /// Starts a radio session (the seed's own radio is already loaded → reloads start at 1).
    @MainActor
    static func startSession(seed: String) {
        session = Session(seed: seed, played: [], reloads: 1)
    }

    /// A song started: log it, and remember it as a seed candidate while a radio runs.
    @MainActor
    static func songStarted(_ id: String) {
        recordPlay(id)
        guard session.seed != nil, session.played.last != id else { return }
        session.played.append(id)
        if session.played.count > 20 { session.played.removeFirst(session.played.count - 20) }
    }

    /// Radio songs without the recently played ones; the song at `keepIndex` (the playing one) stays.
    @MainActor
    static func filterRadio(_ songs: [SongItem], keepIndex: Int) -> (songs: [SongItem], index: Int) {
        guard config.enabled, songs.indices.contains(keepIndex) else { return (songs, keepIndex) }
        let blocked = blockedNow()
        let head = Array(songs[...keepIndex])
        let tail = fresh(Array(songs[(keepIndex + 1)...]), id: \.videoId, blocked: blocked, alreadyQueued: Set(head.map(\.videoId)))
        return (head + tail, keepIndex)
    }

    @MainActor
    static var config: Config {
        let s = SettingsStore.shared
        return Config(enabled: s.radioNoRepeat, hours: s.radioNoRepeatHours, songs: s.radioNoRepeatSongs)
    }

    @MainActor
    static func blockedNow() -> Set<String> {
        blocked(history: history(), nowMs: Int64(Date().timeIntervalSince1970 * 1000), config: config)
    }
}
