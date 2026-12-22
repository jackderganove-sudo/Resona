//
//  ImportMatching.swift
//  Resona
//
//  Round 18 point 3: assigning imported plays to songs without guessing. Twin of
//  ImportMatching.kt.
//
//  • YouTube/Takeout entries carry the video ID: taken directly.
//  • Last.fm/Spotify entries: a candidate (song in the library or a YouTube Music search
//    result) is accepted only if the cleaned titles are equal, an artist overlaps and, when
//    both lengths are known, they differ by at most 3 s. Otherwise the entry stays
//    unmatched and is listed.
//  • Duplicates: the same song within 150 s of a play already in the history, or within
//    30 s inside the same import.
//

import Foundation

enum ImportMatching {
    static let durationToleranceS: Int64 = 3
    static let duplicateWindowMs: Int64 = 150_000
    static let sameFileWindowMs: Int64 = 30_000

    struct Candidate: Sendable, Hashable {
        var id: String
        var title: String
        var artists: [String]
        var durationSeconds: Int?
    }

    /// Lower case, without brackets, "feat. …", " - Remastered 2011", " - Radio Edit" and punctuation.
    static func normalizeTitle(_ title: String) -> String {
        var s = title.lowercased()
        s = s.replacingOccurrences(of: #"[(\[][^)\]]*[)\]]"#, with: " ", options: .regularExpression)
        s = s.replacingOccurrences(of: #"\s-\s.*\b(remaster(ed)?|radio edit|single version|album version|mono|stereo)\b.*$"#,
                                   with: " ", options: .regularExpression)
        s = s.replacingOccurrences(of: #"\s(feat|ft)\.?\s.*$"#, with: " ", options: .regularExpression)
        s = s.replacingOccurrences(of: #"[^\p{L}\p{N}]+"#, with: " ", options: .regularExpression)
        return s.trimmingCharacters(in: .whitespaces)
    }

    static func normalizeArtist(_ artist: String) -> String {
        artist.lowercased().replacingOccurrences(of: #"[^\p{L}\p{N}]+"#, with: "", options: .regularExpression)
    }

    /// "A, B & C feat. D" → [A, B, C, D].
    static func splitArtists(_ artist: String) -> [String] {
        let marked = artist.replacingOccurrences(of: #"\s*(,|&|\band\b|\bx\b|\bfeat\.?|\bft\.?|;|/)\s*"#, with: "\u{1F}",
                                                 options: [.regularExpression, .caseInsensitive])
        return marked.components(separatedBy: "\u{1F}").map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }
    }

    /// Key that groups equal plays (one search per distinct song).
    static func key(title: String, artist: String) -> String { normalizeTitle(title) + "|" + normalizeArtist(artist) }

    static func accepts(title: String, artist: String, durationMs: Int64?, candidate: Candidate) -> Bool {
        let t = normalizeTitle(title)
        guard !t.isEmpty, t == normalizeTitle(candidate.title) else { return false }
        let wanted = (splitArtists(artist) + [artist]).map(normalizeArtist).filter { !$0.isEmpty }
        let have = candidate.artists.flatMap { splitArtists($0) + [$0] }.map(normalizeArtist).filter { !$0.isEmpty }
        let artistMatch = wanted.contains { w in
            have.contains { h in h == w || (min(h.count, w.count) >= 4 && (h.contains(w) || w.contains(h))) }
        }
        guard artistMatch else { return false }
        guard let durationMs, durationMs > 0, let d = candidate.durationSeconds, d > 0 else { return true }
        return abs(durationMs / 1000 - Int64(d)) <= durationToleranceS
    }

    /// First acceptable candidate in the given order (library first, then search).
    static func pick(title: String, artist: String, durationMs: Int64?, candidates: [Candidate]) -> Candidate? {
        candidates.first { accepts(title: title, artist: artist, durationMs: durationMs, candidate: $0) }
    }

    /// Drops duplicates. `existing`: song ID → sorted times (ms) already in the history.
    /// `planned`: (songId, timeMs) in import order. Returns the indexes to keep.
    static func dedupe(existing: [String: [Int64]], planned: [(String, Int64)]) -> [Int] {
        var keptBySong: [String: [Int64]] = [:]
        var keep: [Int] = []
        for (i, p) in planned.enumerated() {
            let (id, t) = p
            if let old = existing[id], nearest(old, t) <= duplicateWindowMs { continue }
            if keptBySong[id, default: []].contains(where: { abs($0 - t) <= sameFileWindowMs }) { continue }
            keptBySong[id, default: []].append(t)
            keep.append(i)
        }
        return keep
    }

    private static func nearest(_ sorted: [Int64], _ t: Int64) -> Int64 {
        var lo = 0, hi = sorted.count - 1
        var best = Int64.max
        while lo <= hi {
            let mid = (lo + hi) / 2
            let v = sorted[mid]
            best = min(best, abs(v - t))
            if v < t { lo = mid + 1 } else if v > t { hi = mid - 1 } else { return 0 }
        }
        return best
    }

    /// Preview numbers shown before importing.
    struct Preview: Sendable {
        var total: Int
        var matched: Int
        var duplicates: Int
        var firstMs: Int64?
        var lastMs: Int64?
        /// Unmatched title/artist with how often they appear, most frequent first.
        var unmatched: [Unmatched]

        struct Unmatched: Sendable, Hashable, Identifiable {
            var title: String
            var artist: String
            var count: Int
            var id: String { title + "|" + artist }
        }

        /// Share of entries assigned to a song, 0…100.
        var matchPercent: Int { total == 0 ? 0 : Int((Double(matched) * 100 / Double(total)).rounded()) }
        var toImport: Int { matched - duplicates }
    }
}
