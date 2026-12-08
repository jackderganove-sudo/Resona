//
//  AMLLProvider.swift
//  Resona
//
//  AMLL TTML DB (github.com/amll-dev/amll-ttml-db, CC0-1.0): hand-made,
//  syllable-timed TTML lyrics (round 15). The index
//  (metadata/raw-lyrics-index.jsonl, ~2 MB) is kept in Application Support
//  and revalidated at most once a day with its ETag; matching runs locally,
//  only the matched TTML file is downloaded. Same rules and test cases as
//  Android (app/…/resona/amll/AmllTtmlDb.kt).
//

import Foundation

/// One song of the AMLL index (several titles/artists: original, romanized, translated).
struct AMLLEntry: Equatable, Sendable {
    let file: String
    let titles: [String]
    let artists: [String]
    let albums: [String]
    /// Platform ids by key: ncmMusicId, qqMusicId, spotifyId, appleMusicId, isrc.
    let ids: [String: [String]]
    let author: String?
}

/// What the player knows about the song; platform ids are optional.
struct AMLLQuery: Sendable {
    var title: String
    var artist: String
    var album: String? = nil
    var duration: Double = 0
    var isrc: String? = nil
    var spotifyId: String? = nil
    var appleMusicId: String? = nil
}

/// Index parsing, matching and TTML checks; pure, unit-tested.
enum AMLLMatching {
    /// Words that make a different recording: a match must agree on them.
    static let versionWords: [String] = [
        "live", "remix", "acoustic", "instrumental", "version", "edit", "mix", "sped", "slowed",
        "nightcore", "cover", "karaoke", "demo", "unplugged", "orchestral",
        "reverb", "inst", "off vocal", "tv size", "short",
    ]
    /// Seconds that the TTML body length may differ from the song.
    static let maxDurationDelta: Double = 6
    /// Timestamps may run past the end of the song by this much.
    static let endTolerance: Double = 3

    private static let idKeys = ["ncmMusicId", "qqMusicId", "spotifyId", "appleMusicId", "isrc"]

    static func parseIndex(_ jsonl: String) -> [AMLLEntry] {
        jsonl.split(whereSeparator: \.isNewline).compactMap { line in
            guard let data = line.data(using: .utf8),
                  let object = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
                  let file = object["rawLyricFile"] as? String else { return nil }
            var values: [String: [String]] = [:]
            for pair in object["metadata"] as? [Any] ?? [] {
                guard let pair = pair as? [Any], let key = pair.first as? String else { continue }
                let list = (pair.count > 1 ? pair[1] as? [Any] : nil)?
                    .compactMap { ($0 as? String)?.trimmingCharacters(in: .whitespacesAndNewlines) }
                    .filter { !$0.isEmpty } ?? []
                values[key, default: []] += list
            }
            let titles = values["musicName"] ?? []
            guard !titles.isEmpty else { return nil }
            var ids: [String: [String]] = [:]
            for key in idKeys { if let v = values[key], !v.isEmpty { ids[key] = v } }
            return AMLLEntry(file: file, titles: titles, artists: values["artists"] ?? [], albums: values["album"] ?? [],
                             ids: ids, author: values["ttmlAuthorGithubLogin"]?.first)
        }
    }

    /// NFKD, nonspacing marks removed, lowercased, every run of other
    /// characters than letters/numbers (\p{L}\p{N}) → one space. Same as Kotlin.
    static func normalize(_ text: String) -> String {
        var out = ""
        var pendingSpace = false
        for scalar in text.decomposedStringWithCompatibilityMapping.unicodeScalars {
            let category = scalar.properties.generalCategory
            if category == .nonspacingMark { continue }
            switch category {
            case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter,
                 .decimalNumber, .letterNumber, .otherNumber:
                if pendingSpace, !out.isEmpty { out.append(" ") }
                pendingSpace = false
                out.append(String(scalar).lowercased())
            default:
                pendingSpace = true
            }
        }
        return out
    }

    private static let bracketRegex = try! NSRegularExpression(pattern: #"\s*[(\[【（「《][^)\]】）」》]*[)\]】）」》]"#)
    private static let featuringRegex = try! NSRegularExpression(pattern: #"\s+(?:feat\.?|ft\.?|featuring)\s+.*$"#, options: .caseInsensitive)
    private static let dashSuffixRegex = try! NSRegularExpression(pattern: #"\s+[-–—]\s+.*$"#)
    private static let artistSeparatorRegex = try! NSRegularExpression(
        pattern: #"\s*(?:,|&|/|;|、|\band\b|\bx\b|\bwith\b|\bfeat\.?|\bft\.?|\bfeaturing\b)\s*"#, options: .caseInsensitive)

    private static func replacing(_ regex: NSRegularExpression, in text: String, with template: String) -> String {
        regex.stringByReplacingMatches(in: text, range: NSRange(text.startIndex..., in: text), withTemplate: template)
    }

    /// Title without brackets, "feat." and " - suffix".
    static func baseTitle(_ text: String) -> String {
        var t = replacing(bracketRegex, in: text, with: " ")
        t = replacing(featuringRegex, in: t, with: "")
        t = replacing(dashSuffixRegex, in: t, with: "")
        return normalize(t)
    }

    static func versionWords(in text: String) -> Set<String> {
        let normalized = " \(normalize(text)) "
        return Set(versionWords.filter { normalized.contains(" \($0) ") })
    }

    static func splitArtists(_ text: String) -> [String] {
        let marked = replacing(artistSeparatorRegex, in: text, with: "\u{1}")
        return marked.split(separator: "\u{1}").map { normalize(String($0)) }.filter { !$0.isEmpty }
    }

    /// 1.0 exact title, 0.9 same base title and the same version words, else 0.
    static func titleScore(_ queryTitle: String, _ entryTitle: String) -> Double {
        let q = normalize(queryTitle), e = normalize(entryTitle)
        guard !q.isEmpty, !e.isEmpty else { return 0 }
        if q == e { return 1 }
        guard versionWords(in: queryTitle) == versionWords(in: entryTitle) else { return 0 }
        let qb = baseTitle(queryTitle), eb = baseTitle(entryTitle)
        return !qb.isEmpty && qb == eb ? 0.9 : 0
    }

    static func artistMatches(_ queryArtist: String, _ entryArtists: [String]) -> Bool {
        let wanted = splitArtists(queryArtist)
        guard !wanted.isEmpty else { return false }
        let have = entryArtists.flatMap(splitArtists)
        return wanted.contains { w in
            have.contains { h in h == w || (min(h.count, w.count) >= 3 && (h.contains(w) || w.contains(h))) }
        }
    }

    private static func idMatches(_ query: AMLLQuery, _ entry: AMLLEntry) -> Bool {
        func has(_ key: String, _ value: String?) -> Bool {
            guard let value = value?.trimmingCharacters(in: .whitespaces), !value.isEmpty else { return false }
            return (entry.ids[key] ?? []).contains { $0.caseInsensitiveCompare(value) == .orderedSame }
        }
        return has("isrc", query.isrc) || has("spotifyId", query.spotifyId) || has("appleMusicId", query.appleMusicId)
    }

    /// Matching entries, best first: platform id > exact title > base title;
    /// the artist must match unless an id does; album match and newer files
    /// (the file name starts with the upload time) win ties.
    static func match(_ entries: [AMLLEntry], _ query: AMLLQuery, limit: Int = 3) -> [AMLLEntry] {
        let album = query.album.map(normalize) ?? ""
        let scored: [(AMLLEntry, Double)] = entries.compactMap { entry in
            let byId = idMatches(query, entry)
            let title = entry.titles.map { titleScore(query.title, $0) }.max() ?? 0
            if !byId, title == 0 || !artistMatches(query.artist, entry.artists) { return nil }
            let albumBonus = !album.isEmpty && entry.albums.contains { normalize($0) == album } ? 0.05 : 0
            return (entry, (byId ? 2 : 0) + title + albumBonus)
        }
        let sorted = scored.sorted { a, b in a.1 != b.1 ? a.1 > b.1 : a.0.file > b.0.file }
        var seen = Set<String>()
        var result: [AMLLEntry] = []
        for (entry, _) in sorted {
            let key = entry.ids["ncmMusicId"]?.first ?? entry.file
            guard seen.insert(key).inserted else { continue }
            result.append(entry)
            if result.count == limit { break }
        }
        return result
    }

    /// "1:02:03.5", "4:15.290", "12.5", "12.5s" → seconds.
    static func parseTime(_ value: String) -> Double? {
        var v = value.trimmingCharacters(in: .whitespaces)
        if v.hasSuffix("s") { v.removeLast() }
        let parts = v.split(separator: ":", omittingEmptySubsequences: false)
        guard !parts.isEmpty, parts.count <= 3 else { return nil }
        var seconds = 0.0
        for part in parts {
            guard let number = Double(part) else { return nil }
            seconds = seconds * 60 + number
        }
        return seconds
    }

    private static let timeRegex = try! NSRegularExpression(pattern: #"(?:begin|end)="([^"]+)""#)
    private static let bodyDurRegex = try! NSRegularExpression(pattern: #"<body[^>]*\bdur="([^"]+)""#)

    static func bodyDuration(_ ttml: String) -> Double? {
        let ns = ttml as NSString
        guard let m = bodyDurRegex.firstMatch(in: ttml, range: NSRange(location: 0, length: ns.length)) else { return nil }
        return parseTime(ns.substring(with: m.range(at: 1)))
    }

    static func lastTimestamp(_ ttml: String) -> Double? {
        let ns = ttml as NSString
        return timeRegex.matches(in: ttml, range: NSRange(location: 0, length: ns.length))
            .compactMap { parseTime(ns.substring(with: $0.range(at: 1))) }.max()
    }

    /// The TTML fits the song: body length (when given) within 6 s, no
    /// timestamp more than 3 s past the end. Unknown song length: accepted.
    static func fitsDuration(_ ttml: String, duration: Double) -> Bool {
        guard duration > 0 else { return true }
        if let body = bodyDuration(ttml), abs(body - duration) > maxDurationDelta { return false }
        if let last = lastTimestamp(ttml), last > duration + endTolerance { return false }
        return true
    }
}

/// Index on disk + in memory.
actor AMLLIndexStore {
    static let shared = AMLLIndexStore()

    static let mirrors = [
        "https://raw.githubusercontent.com/amll-dev/amll-ttml-db/main/",
        "https://cdn.jsdelivr.net/gh/amll-dev/amll-ttml-db@main/",
    ]
    private static let indexPath = "metadata/raw-lyrics-index.jsonl"
    private static let maxAge: TimeInterval = 24 * 60 * 60

    private var entries: [AMLLEntry]?
    private var loadedAt = Date.distantPast
    private var loading: Task<[AMLLEntry], Never>?

    private var directory: URL? {
        guard let base = FileManager.default.urls(for: .applicationSupportDirectory, in: .userDomainMask).first else { return nil }
        let dir = base.appendingPathComponent("AMLL", isDirectory: true)
        try? FileManager.default.createDirectory(at: dir, withIntermediateDirectories: true)
        return dir
    }
    private var indexFile: URL? { directory?.appendingPathComponent("raw-lyrics-index.jsonl") }
    private var etagFile: URL? { directory?.appendingPathComponent("raw-lyrics-index.etag") }

    /// Loaded index: memory, else disk; downloaded (or revalidated with the
    /// ETag) when missing or older than a day. A failed refresh keeps the old
    /// copy, so lookups work offline once the index was loaded.
    func index() async -> [AMLLEntry] {
        if let entries, Date().timeIntervalSince(loadedAt) < Self.maxAge { return entries }
        if let loading { return await loading.value }
        let task = Task { await self.load() }
        loading = task
        let result = await task.value
        loading = nil
        return result
    }

    private func load() async -> [AMLLEntry] {
        let fm = FileManager.default
        if entries == nil, let file = indexFile, fm.fileExists(atPath: file.path),
           let modified = (try? fm.attributesOfItem(atPath: file.path))?[.modificationDate] as? Date,
           Date().timeIntervalSince(modified) < Self.maxAge,
           let text = try? String(contentsOf: file, encoding: .utf8) {
            entries = AMLLMatching.parseIndex(text)
            loadedAt = modified
            return entries ?? []
        }
        if let refreshed = await refresh() {
            entries = refreshed
        } else if entries == nil, let file = indexFile, let text = try? String(contentsOf: file, encoding: .utf8) {
            entries = AMLLMatching.parseIndex(text)
        }
        loadedAt = Date()
        return entries ?? []
    }

    private func refresh() async -> [AMLLEntry]? {
        let fm = FileManager.default
        let haveFile = indexFile.map { fm.fileExists(atPath: $0.path) } ?? false
        let etag = haveFile ? etagFile.flatMap { try? String(contentsOf: $0, encoding: .utf8) }?
            .trimmingCharacters(in: .whitespacesAndNewlines) : nil
        for (i, base) in Self.mirrors.enumerated() {
            guard let url = URL(string: base + Self.indexPath) else { continue }
            var request = URLRequest(url: url)
            request.timeoutInterval = 8
            request.setValue("Resona", forHTTPHeaderField: "User-Agent")
            request.cachePolicy = .reloadIgnoringLocalCacheData
            if i == 0, let etag, !etag.isEmpty { request.setValue(etag, forHTTPHeaderField: "If-None-Match") }
            guard let (data, response) = try? await URLSession.shared.data(for: request),
                  let http = response as? HTTPURLResponse else { continue }
            if http.statusCode == 304, let file = indexFile, let text = try? String(contentsOf: file, encoding: .utf8) {
                try? fm.setAttributes([.modificationDate: Date()], ofItemAtPath: file.path)
                return AMLLMatching.parseIndex(text)
            }
            guard (200..<300).contains(http.statusCode), let text = String(data: data, encoding: .utf8) else { continue }
            let parsed = AMLLMatching.parseIndex(text)
            guard !parsed.isEmpty else { continue }
            if let file = indexFile { try? data.write(to: file, options: .atomic) }
            if let tag = http.value(forHTTPHeaderField: "ETag"), let etagFile { try? tag.write(to: etagFile, atomically: true, encoding: .utf8) }
            return parsed
        }
        return nil
    }

    /// Loads the index in the background (app start).
    func warmUp() async { _ = await index() }
}

struct AMLLProvider: LyricsProvider {
    let id = "amll"
    let name = "AMLL TTML DB"

    func fetch(query: LyricsQuery) async throws -> [LyricLine] {
        guard let first = try await search(query: query).first else { throw LyricsError.notFound }
        return first.lines
    }

    func search(query: LyricsQuery) async throws -> [LyricsCandidate] {
        let title = query.title.trimmingCharacters(in: .whitespaces)
        guard !title.isEmpty else { throw LyricsError.notFound }
        let amllQuery = AMLLQuery(title: title, artist: query.artist, album: query.album, duration: query.duration)
        let matches = AMLLMatching.match(await AMLLIndexStore.shared.index(), amllQuery)
        var results: [LyricsCandidate] = []
        for entry in matches {
            guard let ttml = await Self.download(entry.file),
                  AMLLMatching.fitsDuration(ttml, duration: query.duration) else { continue }
            let lines = TTMLLyricsParser.parse(ttml)
            guard !lines.isEmpty else { continue }
            results.append(LyricsCandidate(lines: lines, title: entry.titles.first, artist: entry.artists.first,
                                           duration: AMLLMatching.bodyDuration(ttml)))
        }
        guard !results.isEmpty else { throw LyricsError.notFound }
        return results
    }

    private static func download(_ file: String) async -> String? {
        let encoded = file.addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? file
        for base in AMLLIndexStore.mirrors {
            guard let url = URL(string: base + "raw-lyrics/" + encoded),
                  let data = await LyricsRequest.get(url, headers: ["Accept": "application/ttml+xml, application/xml, text/xml, text/plain"]),
                  let text = String(data: data, encoding: .utf8), text.range(of: "<tt", options: .caseInsensitive) != nil else { continue }
            return text
        }
        return nil
    }
}
