//
//  LosslessMatching.swift
//  Resona
//
//  Which songs of the library already exist as an imported lossless file. Twin of
//  LosslessMatching.kt, same rules and tests.
//
//  Builds on ImportMatching (equal cleaned title, overlapping artist) and is stricter about
//  versions: live, remix, acoustic … must be on both sides. Lengths may differ by 5 s; music
//  videos are compared without length (intro/outro).
//

import Foundation

enum LosslessMatching {
    static let durationToleranceS = 5
    /// Files without artist tag need both lengths, almost equal.
    static let untaggedToleranceS = 2
    /// MP4 files hold AAC or ALAC: AAC stays below this average bitrate.
    static let mp4LosslessBps: Int64 = 500_000

    enum State: Sendable { case lossless, lossy, missing }

    struct LocalFile: Sendable {
        var id: String
        var title: String
        var artists: [String]
        var durationSeconds: Int
        var lossless: Bool
    }

    struct Wanted: Sendable {
        var title: String
        var artists: [String]
        var durationSeconds: Int
        var isVideo = false
    }

    struct Match: Sendable {
        var state: State
        var fileId: String?
    }

    private static let losslessFormats: Set<String> =
        ["flac", "x-flac", "wav", "x-wav", "wave", "vnd.wave", "aif", "aiff", "x-aiff", "aifc", "alac", "caf", "x-caf"]
    private static let mp4Formats: Set<String> = ["m4a", "mp4", "x-m4a", "m4b"]
    private static let versionWords =
        ["live", "remix", "acoustic", "akustik", "unplugged", "instrumental", "karaoke", "sped up", "slowed", "demo", "cover", "a cappella", "acapella"]
    private static let untagged: Set<String> = ["", "unknown", "unknownartist"]

    /// `format`: file extension or MIME type.
    static func isLossless(format: String, sizeBytes: Int64, durationSeconds: Int) -> Bool {
        let mime = format.lowercased().split(separator: ";").first.map(String.init) ?? ""
        let f = mime.trimmingCharacters(in: .whitespaces).components(separatedBy: "/").last ?? ""
        if losslessFormats.contains(f) { return true }
        return mp4Formats.contains(f) && durationSeconds > 0 && sizeBytes * 8 / Int64(durationSeconds) >= mp4LosslessBps
    }

    struct Index: Sendable {
        private let byTitle: [String: [LocalFile]]

        init(_ files: [LocalFile]) {
            // Lossless files first, so that a FLAC wins over an MP3 of the same song.
            byTitle = Dictionary(grouping: files.filter(\.lossless) + files.filter { !$0.lossless }) {
                LosslessMatching.baseTitle($0.title, artists: $0.artists)
            }
        }

        func match(_ song: Wanted) -> Match {
            let base = LosslessMatching.baseTitle(song.title, artists: song.artists)
            guard !base.isEmpty, let file = byTitle[base]?.first(where: { LosslessMatching.sameSong(song, $0) }) else {
                return Match(state: .missing)
            }
            return Match(state: file.lossless ? .lossless : .lossy, fileId: file.id)
        }
    }

    private static func sameSong(_ song: Wanted, _ file: LocalFile) -> Bool {
        guard version(song.title) == version(file.title) else { return false }
        let known = song.durationSeconds > 0 && file.durationSeconds > 0
        let difference = abs(song.durationSeconds - file.durationSeconds)
        if artistKeys(file.artists).allSatisfy(untagged.contains) { return known && difference <= untaggedToleranceS }
        guard sameArtist(song.artists, file.artists) else { return false }
        return song.isVideo || !known || difference <= durationToleranceS
    }

    private static func sameArtist(_ a: [String], _ b: [String]) -> Bool {
        let wanted = artistKeys(a).filter { !$0.isEmpty }
        let have = artistKeys(b).filter { !$0.isEmpty }
        return wanted.contains { w in
            have.contains { h in h == w || (min(h.count, w.count) >= 4 && (h.contains(w) || w.contains(h))) }
        }
    }

    private static func artistKeys(_ artists: [String]) -> [String] {
        artists.flatMap { ImportMatching.splitArtists($0) + [$0] }.map { ImportMatching.normalizeArtist(fold($0)) }
    }

    /// Cleaned title without version suffix and without a leading "Artist - " (videos).
    private static func baseTitle(_ title: String, artists: [String]) -> String {
        var t = fold(title)
        if let dash = t.range(of: " - "), dash.lowerBound > t.startIndex {
            let lead = ImportMatching.normalizeArtist(String(t[..<dash.lowerBound]))
            if !lead.isEmpty, artistKeys(artists).contains(lead) { t = String(t[dash.upperBound...]) }
        }
        if let suffix = t.range(of: " - ", options: .backwards), suffix.lowerBound > t.startIndex,
           !words(String(t[suffix.upperBound...])).isEmpty {
            t = String(t[..<suffix.lowerBound])
        }
        // A title that is only brackets ("(Untitled)") keeps its text.
        let clean = ImportMatching.normalizeTitle(t)
        return clean.isEmpty ? ImportMatching.normalizeArtist(t) : clean
    }

    /// Version words in brackets or after " - "; remixes also keep their full name.
    private static func version(_ title: String) -> Set<String> {
        let t = fold(title)
        guard let regex = try? NSRegularExpression(pattern: #"[(\[]([^)\]]*)[)\]]|\s-\s(.*)$"#) else { return [] }
        var result: Set<String> = []
        for match in regex.matches(in: t, range: NSRange(t.startIndex..., in: t)) {
            let part = (1...2).compactMap { Range(match.range(at: $0), in: t).map { String(t[$0]) } }.joined()
            let found = words(part)
            result.formUnion(found)
            if found.contains("remix") { result.insert(ImportMatching.normalizeArtist(part)) }
        }
        return result
    }

    private static func words(_ part: String) -> [String] {
        let clean = part.lowercased().replacingOccurrences(of: #"[^\p{L}\p{N}]+"#, with: " ", options: .regularExpression)
        let padded = " " + clean.trimmingCharacters(in: .whitespaces) + " "
        return versionWords.filter { padded.contains(" \($0) ") }
    }

    private static func fold(_ value: String) -> String {
        value.decomposedStringWithCompatibilityMapping
            .replacingOccurrences(of: #"\p{M}+"#, with: "", options: .regularExpression)
    }
}
