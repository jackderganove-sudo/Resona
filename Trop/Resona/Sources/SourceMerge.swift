//
//  SourceMerge.swift
//  Resona
//
//  Round 17 point 5: search tab "All" mixes YouTube Music, SoundCloud and Mixcloud.
//  The same song found on several sources is shown once, YouTube Music preferred.
//  Same title + overlapping artist + duration within a few seconds counts as the same
//  song. Twin of SourceMerge.kt.
//

import Foundation

enum SourceMerge {
    struct Known: Sendable {
        var title: String
        var artists: [String]
        var durationSeconds: Int?
    }

    private static let durationTolerance = 3

    /// Lower case, without "(Official Video)", "[Remastered]", "feat. …" and punctuation.
    static func normalizeTitle(_ title: String) -> String {
        var s = title.lowercased()
        s = s.replacingOccurrences(of: #"[(\[][^)\]]*[)\]]"#, with: " ", options: .regularExpression)
        s = s.replacingOccurrences(of: #"\s(feat|ft)\.?\s.*$"#, with: " ", options: .regularExpression)
        s = s.replacingOccurrences(of: #"[^\p{L}\p{N}]+"#, with: " ", options: .regularExpression)
        return s.trimmingCharacters(in: .whitespaces)
    }

    private static func normalizeArtist(_ a: String) -> String {
        a.lowercased().replacingOccurrences(of: #"[^\p{L}\p{N}]+"#, with: "", options: .regularExpression)
    }

    static func isSame(_ item: SourceItem, _ known: Known) -> Bool {
        let itemTitle = normalizeTitle(item.title), knownTitle = normalizeTitle(known.title)
        // SoundCloud titles often carry "Artist - Title".
        let titleMatch = itemTitle == knownTitle ||
            (!knownTitle.isEmpty && itemTitle.hasSuffix(" " + knownTitle) &&
             known.artists.contains { itemTitle.hasPrefix(normalizeTitle($0)) })
        guard titleMatch else { return false }
        let artist = normalizeArtist(item.subtitle ?? "")
        let artistMatch = artist.isEmpty || itemTitle != knownTitle || known.artists.contains {
            let a = normalizeArtist($0)
            return !a.isEmpty && (artist.contains(a) || a.contains(artist))
        }
        guard artistMatch else { return false }
        guard let d1 = item.durationSeconds, let d2 = known.durationSeconds, d1 > 0, d2 > 0 else { return true }
        return abs(d1 - d2) <= durationTolerance
    }

    /// Other-source results for "All": interleaved, everything YouTube Music already has
    /// (or that came twice) left out.
    static func mergeOthers(youtube: [Known], _ others: [[SourceItem]]) -> [SourceItem] {
        var out: [SourceItem] = []
        let maxCount = others.map(\.count).max() ?? 0
        for i in 0..<maxCount {
            for list in others where i < list.count {
                let item = list[i]
                if youtube.contains(where: { isSame(item, $0) }) { continue }
                if out.contains(where: { isSame(item, Known(title: $0.title, artists: [$0.subtitle].compactMap { $0 }, durationSeconds: $0.durationSeconds)) }) { continue }
                out.append(item)
            }
        }
        return out
    }
}
