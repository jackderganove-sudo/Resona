//
//  HistoryMixes.swift
//  Resona
//
//  Round 18 point 2: offline mixes from the listening history, without AI, network or
//  keys (idea from Namida, research round 14 no. 6). Twin of HistoryMixes.kt: same rules,
//  same order, same test cases. Times are local wall-clock times of `calendar`.
//
//  Signals per song: a non-skipped play counts +1, a skipped play (event marked skipped or
//  a play below the history threshold) counts −1. Songs whose score in the mix window is
//  not above 0 never appear. Ties: score, then latest play, then song ID.
//

import Foundation

enum HistoryMixes {
    static let minTotalPlays = 50
    static let minHistoryDays = 7
    static let minSongs = 8
    static let maxSongs = 30

    enum Kind: String, CaseIterable, Sendable { case oneYearAgo, thisTime, underrated, longTime, onRepeat, discovered }

    enum DayPart: String, Sendable { case morning, midday, afternoon, evening, night }

    struct Play: Sendable, Hashable {
        var songId: String
        var time: Date
        var playedMs: Int64
        var durationMs: Int64?
        var skipped: Bool
    }

    struct Mix: Sendable, Hashable, Identifiable {
        var kind: Kind
        var songIds: [String]
        /// oneYearAgo: the day one year ago.
        var date: Date?
        /// thisTime: weekday (Calendar: 1 = Sunday … 7 = Saturday) and part of the day.
        var weekday: Int?
        var dayPart: DayPart?
        /// discovered: first day of the month.
        var month: Date?

        var id: String { kind.rawValue }
    }

    static func dayPart(hour: Int) -> DayPart {
        switch hour {
        case 5...10: return .morning
        case 11...13: return .midday
        case 14...17: return .afternoon
        case 18...21: return .evening
        default: return .night
        }
    }

    static func hasEnoughHistory(_ plays: [Play], calendar: Calendar) -> Bool {
        let counted = plays.filter { !$0.skipped }
        guard counted.count >= minTotalPlays,
              let first = counted.map(\.time).min(), let last = counted.map(\.time).max() else { return false }
        let days = calendar.dateComponents([.day], from: calendar.startOfDay(for: first), to: calendar.startOfDay(for: last)).day ?? 0
        return days >= minHistoryDays
    }

    /// All mixes that have enough songs, in the fixed order of `Kind`.
    static func compute(_ plays: [Play], now: Date, calendar: Calendar = .current) -> [Mix] {
        let past = plays.filter { $0.time <= now }
        guard hasEnoughHistory(past, calendar: calendar) else { return [] }
        return [
            oneYearAgo(past, now: now, calendar: calendar),
            thisTime(past, now: now, calendar: calendar),
            underrated(past, now: now),
            longTime(past, now: now, calendar: calendar),
            onRepeat(past, now: now, calendar: calendar),
            discovered(past, now: now, calendar: calendar),
        ].compactMap { $0 }
    }

    private struct Agg {
        var score = 0
        var complete = 0
        var skips = 0
        var last = Date.distantPast
        var first = Date.distantFuture
    }

    private static func aggregate(_ plays: [Play], weight: (Play) -> Int = { _ in 1 }) -> [String: Agg] {
        var map: [String: Agg] = [:]
        for p in plays {
            let w = weight(p)
            if w == 0 { continue }
            var a = map[p.songId] ?? Agg()
            if p.skipped { a.score -= w; a.skips += 1 } else { a.score += w; a.complete += 1 }
            if p.time > a.last { a.last = p.time }
            if p.time < a.first { a.first = p.time }
            map[p.songId] = a
        }
        return map
    }

    private static func ranked(_ map: [String: Agg], minScore: Int = 1) -> [String] {
        map.filter { $0.value.score >= minScore }
            .sorted { l, r in
                if l.value.score != r.value.score { return l.value.score > r.value.score }
                if l.value.last != r.value.last { return l.value.last > r.value.last }
                return l.key < r.key
            }
            .map(\.key)
    }

    private static func mix(_ kind: Kind, _ ids: [String], build: (([String]) -> Mix)? = nil) -> Mix? {
        guard ids.count >= minSongs else { return nil }
        let top = Array(ids.prefix(maxSongs))
        return build?(top) ?? Mix(kind: kind, songIds: top)
    }

    /// "Vor einem Jahr": the same date one year ago, ±3 days.
    static func oneYearAgo(_ plays: [Play], now: Date, calendar: Calendar) -> Mix? {
        let today = calendar.startOfDay(for: now)
        guard let day = calendar.date(byAdding: .year, value: -1, to: today),
              let from = calendar.date(byAdding: .day, value: -3, to: day),
              let to = calendar.date(byAdding: .day, value: 4, to: day) else { return nil }
        let window = plays.filter { $0.time >= from && $0.time < to }
        return mix(.oneYearAgo, ranked(aggregate(window))) { Mix(kind: .oneYearAgo, songIds: $0, date: day) }
    }

    /// "Um diese Uhrzeit": last 90 days, same part of the day as now; the same weekday counts double.
    static func thisTime(_ plays: [Play], now: Date, calendar: Calendar) -> Mix? {
        let part = dayPart(hour: calendar.component(.hour, from: now))
        let weekday = calendar.component(.weekday, from: now)
        guard let since = calendar.date(byAdding: .day, value: -90, to: now) else { return nil }
        let window = plays.filter { $0.time > since && dayPart(hour: calendar.component(.hour, from: $0.time)) == part }
        let agg = aggregate(window) { calendar.component(.weekday, from: $0.time) == weekday ? 2 : 1 }
        return mix(.thisTime, ranked(agg)) { Mix(kind: .thisTime, songIds: $0, weekday: weekday, dayPart: part) }
    }

    /// "Unterschätzt": heard completely (on average ≥ 90 %) but only 1–3 times and never skipped. Newest first.
    static func underrated(_ plays: [Play], now: Date) -> Mix? {
        let bySong = Dictionary(grouping: plays, by: \.songId)
        let ids: [(String, Date)] = bySong.compactMap { id, list in
            guard !list.contains(where: \.skipped), (1...3).contains(list.count) else { return nil }
            guard list.allSatisfy({ ($0.durationMs ?? 0) > 0 }) else { return nil }
            let completion = list.map { min(Double($0.playedMs) / Double($0.durationMs!), 1) }.reduce(0, +) / Double(list.count)
            guard completion >= 0.9 else { return nil }
            return (id, list.map(\.time).max()!)
        }
        let sorted = ids.sorted { l, r in l.1 != r.1 ? l.1 > r.1 : l.0 < r.0 }.map(\.0)
        return mix(.underrated, sorted)
    }

    /// "Lange nicht gehört": all-time score ≥ 5, nothing heard for more than 60 days.
    static func longTime(_ plays: [Play], now: Date, calendar: Calendar) -> Mix? {
        guard let cutoff = calendar.date(byAdding: .day, value: -60, to: now) else { return nil }
        let agg = aggregate(plays).filter { $0.value.last < cutoff }
        return mix(.longTime, ranked(agg, minScore: 5))
    }

    /// "Deine Dauerbrenner": score ≥ 2 within the last 30 days.
    static func onRepeat(_ plays: [Play], now: Date, calendar: Calendar) -> Mix? {
        guard let since = calendar.date(byAdding: .day, value: -30, to: now) else { return nil }
        return mix(.onRepeat, ranked(aggregate(plays.filter { $0.time > since }), minScore: 2))
    }

    /// "Entdeckt im <Monat>": songs first heard (not skipped) in the last full month, positive
    /// score since; with too few, up to two months further back.
    static func discovered(_ plays: [Play], now: Date, calendar: Calendar) -> Mix? {
        var firstHeard: [String: Date] = [:]
        for p in plays where !p.skipped {
            if let f = firstHeard[p.songId], f <= p.time { continue }
            firstHeard[p.songId] = p.time
        }
        let agg = aggregate(plays)
        guard let current = calendar.dateInterval(of: .month, for: now)?.start else { return nil }
        for back in 1...3 {
            guard let month = calendar.date(byAdding: .month, value: -back, to: current),
                  let interval = calendar.dateInterval(of: .month, for: month) else { continue }
            let ids = Set(firstHeard.filter { $0.value >= interval.start && $0.value < interval.end }.keys)
            let subset = agg.filter { ids.contains($0.key) }
            if let m = mix(.discovered, ranked(subset), build: { Mix(kind: .discovered, songIds: $0, month: interval.start) }) {
                return m
            }
        }
        return nil
    }
}
