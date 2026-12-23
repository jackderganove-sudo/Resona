//
//  HistoryImport.swift
//  Resona
//
//  Round 18 point 3: history import. Parsers for Last.fm (CSV export, API pages), Spotify
//  ("Extended streaming history" JSON) and Google Takeout (watch-history.json / .html,
//  YouTube Music entries only). Twin of HistoryImport.kt with the same test files
//  (made-up entries, never real exports).
//

import Foundation

enum HistoryImport {
    enum Source: String, CaseIterable, Sendable { case lastfm, spotify, youtube }

    /// One play from an export. `timeMs` is UTC epoch milliseconds of the start.
    struct Entry: Sendable, Hashable {
        var timeMs: Int64
        var title: String
        var artist: String
        var album: String? = nil
        var playedMs: Int64? = nil
        var durationMs: Int64? = nil
        var skipped = false
        var videoId: String? = nil
    }

    /// `ignored`: podcasts, videos that are not music, ads, removed videos, broken lines.
    struct Parsed: Sendable {
        var entries: [Entry]
        var ignored: Int
    }

    /// Plays shorter than this from an export are skips (Spotify logs every start).
    static let importSkipMs: Int64 = 30_000

    // MARK: Last.fm

    private static let trackColumns: Set<String> = ["track", "title", "name", "track_name"]
    private static let timeColumns = ["uts", "timestamp", "date", "utc_time", "time"]

    /// Last.fm CSV: lastfm.ghan.nl (`uts,utc_time,artist,…,track,…`), lastfm-to-csv without
    /// header (`artist,album,track,date`) and any header naming artist, track/title and a time.
    static func parseLastFmCsv(_ text: String) -> Parsed {
        let rows = Csv.parse(text).filter { $0.contains { !$0.trimmingCharacters(in: .whitespaces).isEmpty } }
        guard let headerRow = rows.first else { return Parsed(entries: [], ignored: 0) }
        let header = headerRow.map { $0.trimmingCharacters(in: .whitespaces).lowercased() }
        let hasHeader = header.contains("artist") && header.contains { trackColumns.contains($0) }
        let artistCol, trackCol: Int
        let albumCol: Int?
        let timeCols: [Int]
        if hasHeader {
            artistCol = header.firstIndex(of: "artist")!
            trackCol = header.firstIndex { trackColumns.contains($0) }!
            albumCol = header.firstIndex(of: "album")
            timeCols = timeColumns.compactMap { header.firstIndex(of: $0) }
        } else {
            artistCol = 0; albumCol = 1; trackCol = 2; timeCols = [3]
        }
        var ignored = 0
        var out: [Entry] = []
        for row in hasHeader ? Array(rows.dropFirst()) : rows {
            func col(_ i: Int?) -> String? { guard let i, i < row.count else { return nil }; return row[i].trimmingCharacters(in: .whitespaces) }
            let artist = col(artistCol) ?? "", title = col(trackCol) ?? ""
            let time = timeCols.lazy.compactMap { col($0).flatMap(parseLastFmTime) }.first
            guard !artist.isEmpty, !title.isEmpty, let time else { ignored += 1; continue }
            let album = col(albumCol).flatMap { $0.isEmpty ? nil : $0 }
            out.append(Entry(timeMs: time, title: title, artist: artist, album: album))
        }
        return Parsed(entries: out, ignored: ignored)
    }

    private static let lastFmFormatters: [DateFormatter] =
        ["d MMM yyyy HH:mm", "d MMM yyyy, HH:mm", "dd MMM yyyy HH:mm", "dd MMM yyyy, HH:mm", "yyyy-MM-dd HH:mm:ss", "yyyy-MM-dd HH:mm"]
        .map { fmt in
            let f = DateFormatter()
            f.locale = Locale(identifier: "en_US_POSIX")
            f.timeZone = TimeZone(identifier: "UTC")
            f.dateFormat = fmt
            return f
        }

    static func parseIso(_ s: String) -> Int64? {
        let withFraction = ISO8601DateFormatter()
        withFraction.formatOptions = [.withInternetDateTime, .withFractionalSeconds]
        if let d = withFraction.date(from: s) { return Int64((d.timeIntervalSince1970 * 1000).rounded()) }
        if let d = ISO8601DateFormatter().date(from: s) { return Int64((d.timeIntervalSince1970 * 1000).rounded()) }
        return nil
    }

    static func parseLastFmTime(_ raw: String) -> Int64? {
        let s = raw.trimmingCharacters(in: .whitespaces)
        guard !s.isEmpty else { return nil }
        if let n = Int64(s) { return n > 100_000_000_000 ? n : n * 1000 }
        if let iso = parseIso(s) { return iso }
        for f in lastFmFormatters {
            if let d = f.date(from: s) { return Int64(d.timeIntervalSince1970 * 1000) }
        }
        return nil
    }

    /// Last.fm JSON: one `user.getRecentTracks` page, an array of pages, or an array of
    /// track objects. The track playing right now (no date) is left out.
    static func parseLastFmJson(_ data: Data) -> Parsed {
        guard let root = try? JSONSerialization.jsonObject(with: data) else { return Parsed(entries: [], ignored: 1) }
        var tracks: [[String: Any]] = []
        func collect(_ e: Any) {
            if let array = e as? [Any] { array.forEach(collect); return }
            guard let o = e as? [String: Any] else { return }
            if let recent = o["recenttracks"] as? [String: Any] {
                collect(recent["track"] ?? [Any]())
            } else if o["name"] != nil || o["track"] != nil {
                tracks.append(o)
            }
        }
        collect(root)
        var ignored = 0
        var out: [Entry] = []
        for t in tracks {
            if (t["@attr"] as? [String: Any]).flatMap({ str($0, "nowplaying") }) == "true" { continue }
            let title = str(t, "name") ?? str(t, "track")
            let artist = textOf(t, "artist")
            let time = (t["date"] as? [String: Any]).flatMap { str($0, "uts") }.flatMap(parseLastFmTime)
                ?? str(t, "uts").flatMap(parseLastFmTime)
                ?? str(t, "date").flatMap(parseLastFmTime)
                ?? str(t, "timestamp").flatMap(parseLastFmTime)
            guard let title, !title.trimmed.isEmpty, let artist, !artist.trimmed.isEmpty, let time else { ignored += 1; continue }
            let album = textOf(t, "album")?.trimmed
            out.append(Entry(timeMs: time, title: title.trimmed, artist: artist.trimmed, album: album?.isEmpty == false ? album : nil))
        }
        return Parsed(entries: out, ignored: ignored)
    }

    /// Total pages of a `user.getRecentTracks` answer (for the username import).
    static func lastFmTotalPages(_ data: Data) -> Int? {
        guard let root = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let recent = root["recenttracks"] as? [String: Any],
              let attr = recent["@attr"] as? [String: Any] else { return nil }
        return str(attr, "totalPages").flatMap { Int($0) }
    }

    // MARK: Spotify

    /// Spotify "Extended streaming history". `ts` is when the play ended, so the start is
    /// `ts − ms_played`. Podcasts and audiobooks are left out.
    static func parseSpotify(_ data: Data) -> Parsed {
        guard let root = (try? JSONSerialization.jsonObject(with: data)) as? [Any] else { return Parsed(entries: [], ignored: 1) }
        var ignored = 0
        var out: [Entry] = []
        for e in root {
            guard let o = e as? [String: Any],
                  let title = str(o, "master_metadata_track_name"), !title.trimmed.isEmpty,
                  let artist = str(o, "master_metadata_album_artist_name"), !artist.trimmed.isEmpty,
                  let end = str(o, "ts").flatMap(parseIso),
                  let played = (o["ms_played"] as? NSNumber)?.int64Value else { ignored += 1; continue }
            let skippedFlag = (o["skipped"] as? Bool) == true
            let album = str(o, "master_metadata_album_album_name")?.trimmed
            out.append(Entry(timeMs: end - played, title: title.trimmed, artist: artist.trimmed,
                             album: album?.isEmpty == false ? album : nil, playedMs: played,
                             skipped: skippedFlag || played < importSkipMs))
        }
        return Parsed(entries: out.sorted { $0.timeMs < $1.timeMs }, ignored: ignored)
    }

    // MARK: Google Takeout

    static func videoId(of url: String?) -> String? {
        guard let url, let r = url.range(of: #"[?&]v=([A-Za-z0-9_-]{11})"#, options: .regularExpression) else { return nil }
        return String(url[r].suffix(11))
    }

    /// "Watched X", "X angesehen", "„X“ angesehen" → "X".
    static func cleanTakeoutTitle(_ raw: String) -> String {
        var s = raw.trimmed
        for p in ["Watched ", "Angesehen: ", "Vu ", "Visto "] where s.hasPrefix(p) { s = String(s.dropFirst(p.count)) }
        if s.hasSuffix(" angesehen") { s = String(s.dropLast(" angesehen".count)) }
        return s.trimmed.trimmingCharacters(in: CharacterSet(charactersIn: "„“\"”")).trimmed
    }

    static func cleanTakeoutArtist(_ raw: String?) -> String {
        var s = raw?.trimmed ?? ""
        if s.hasSuffix(" - Topic") { s = String(s.dropLast(" - Topic".count)) }
        return s.trimmed
    }

    private static func isMusic(header: String?, url: String?) -> Bool {
        header == "YouTube Music" || (url?.contains("music.youtube.com") ?? false)
    }

    /// watch-history.json from Google Takeout: only YouTube Music entries, ads left out.
    static func parseTakeoutJson(_ data: Data) -> Parsed {
        guard let root = (try? JSONSerialization.jsonObject(with: data)) as? [Any] else { return Parsed(entries: [], ignored: 1) }
        var ignored = 0
        var out: [Entry] = []
        for e in root {
            guard let o = e as? [String: Any] else { ignored += 1; continue }
            let url = str(o, "titleUrl")
            let details = (o["details"] as? [[String: Any]])?.compactMap { str($0, "name") } ?? []
            let isAd = details.contains { $0.localizedCaseInsensitiveContains("Ads") || $0.localizedCaseInsensitiveContains("Anzeigen") }
            guard isMusic(header: str(o, "header"), url: url), !isAd,
                  let id = videoId(of: url), let time = str(o, "time").flatMap(parseIso) else { ignored += 1; continue }
            let artist = (o["subtitles"] as? [[String: Any]])?.first.flatMap { str($0, "name") }
            out.append(Entry(timeMs: time, title: cleanTakeoutTitle(str(o, "title") ?? ""), artist: cleanTakeoutArtist(artist), videoId: id))
        }
        return Parsed(entries: out.sorted { $0.timeMs < $1.timeMs }, ignored: ignored)
    }

    private static let takeoutFormats = ["MMM d, yyyy, h:mm:ss a", "d MMM yyyy, HH:mm:ss", "dd.MM.yyyy, HH:mm:ss", "d.M.yyyy, HH:mm:ss"]

    /// "Dec 13, 2026, 8:00:00 PM CET" / "13.12.2026, 20:00:00 MEZ"; the zone name is ignored.
    static func parseTakeoutHtmlTime(_ raw: String, timeZone: TimeZone) -> Int64? {
        let s = raw.replacingOccurrences(of: "\u{202F}", with: " ").replacingOccurrences(of: "\u{00A0}", with: " ").trimmed
        let noZone = s.replacingOccurrences(of: #"\s+[A-Za-z]{2,5}([+-]\d{1,2}(:\d{2})?)?$"#, with: "", options: .regularExpression).trimmed
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = timeZone
        for candidate in [s, noZone] {
            for fmt in takeoutFormats {
                f.dateFormat = fmt
                if let d = f.date(from: candidate) { return Int64(d.timeIntervalSince1970 * 1000) }
            }
        }
        return nil
    }

    /// watch-history.html from Google Takeout.
    static func parseTakeoutHtml(_ html: String, timeZone: TimeZone = .current) -> Parsed {
        var ignored = 0
        var out: [Entry] = []
        let cells = html.components(separatedBy: "<div class=\"outer-cell").dropFirst()
        for cell in cells {
            let header = firstMatch(#"mdl-typography--title">(.*?)<br"#, in: cell)?[1].map(unescape)?.trimmed
            var content = ""
            if let r = cell.range(of: "content-cell"), let gt = cell[r.upperBound...].firstIndex(of: ">") {
                let rest = cell[cell.index(after: gt)...]
                content = String(rest[..<(rest.range(of: "</div>")?.lowerBound ?? rest.endIndex)])
            }
            let links = allMatches(#"<a href="([^"]*)">(.*?)</a>"#, in: content)
            let url = links.first?[1].map(unescape)
            var trimmedContent = content.trimmed
            if trimmedContent.hasSuffix("<br>") { trimmedContent = String(trimmedContent.dropLast(4)) }
            let timeText = unescape(trimmedContent.components(separatedBy: "<br>").last ?? "").trimmed
            let time = parseTakeoutHtmlTime(timeText, timeZone: timeZone)
            guard isMusic(header: header, url: url), let id = videoId(of: url), let time,
                  !cell.contains("Google Ads"), !cell.contains("Google Anzeigen") else { ignored += 1; continue }
            let title = unescape(links[0][2] ?? "").trimmed
            let artist = links.count > 1 ? links[1][2].map(unescape) : nil
            out.append(Entry(timeMs: time, title: title, artist: cleanTakeoutArtist(artist), videoId: id))
        }
        return Parsed(entries: out.sorted { $0.timeMs < $1.timeMs }, ignored: ignored)
    }

    private static func firstMatch(_ pattern: String, in s: String) -> [String?]? {
        allMatches(pattern, in: s).first
    }

    private static func allMatches(_ pattern: String, in s: String) -> [[String?]] {
        guard let re = try? NSRegularExpression(pattern: pattern, options: [.dotMatchesLineSeparators]) else { return [] }
        let ns = s as NSString
        return re.matches(in: s, range: NSRange(location: 0, length: ns.length)).map { m in
            (0..<m.numberOfRanges).map { i in
                let r = m.range(at: i)
                return r.location == NSNotFound ? nil : ns.substring(with: r)
            }
        }
    }

    private static func unescape(_ s: String) -> String {
        var out = s.replacingOccurrences(of: "&nbsp;", with: " ")
            .replacingOccurrences(of: "&quot;", with: "\"")
            .replacingOccurrences(of: "&#39;", with: "'")
            .replacingOccurrences(of: "&apos;", with: "'")
            .replacingOccurrences(of: "&lt;", with: "<")
            .replacingOccurrences(of: "&gt;", with: ">")
        for m in allMatches("&#(\\d+);", in: out).reversed() {
            guard let whole = m[0], let code = m[1].flatMap({ UInt32($0) }), let scalar = Unicode.Scalar(code) else { continue }
            out = out.replacingOccurrences(of: whole, with: String(Character(scalar)))
        }
        return out.replacingOccurrences(of: "&amp;", with: "&")
    }

    // MARK: Detection

    enum Format: String, Sendable { case lastfmCsv, lastfmJson, spotifyJson, takeoutJson, takeoutHtml }

    /// Which parser fits a file, from its name and first kilobytes.
    static func detect(fileName: String, head: String) -> Format? {
        let name = fileName.lowercased()
        let h = head.drop { $0.isWhitespace }
        if h.hasPrefix("<") || name.hasSuffix(".html") || name.hasSuffix(".htm") { return .takeoutHtml }
        if h.hasPrefix("[") || h.hasPrefix("{") {
            if h.contains("\"ms_played\"") || h.contains("master_metadata") { return .spotifyJson }
            if h.contains("\"titleUrl\"") || h.contains("\"header\"") { return .takeoutJson }
            if h.contains("recenttracks") || h.contains("\"artist\"") { return .lastfmJson }
            return nil
        }
        if name.hasSuffix(".csv") || h.contains(",") { return .lastfmCsv }
        return nil
    }

    static func parse(_ format: Format, data: Data, timeZone: TimeZone = .current) -> Parsed {
        let text = { String(decoding: data, as: UTF8.self) }
        switch format {
        case .lastfmCsv: return parseLastFmCsv(text())
        case .lastfmJson: return parseLastFmJson(data)
        case .spotifyJson: return parseSpotify(data)
        case .takeoutJson: return parseTakeoutJson(data)
        case .takeoutHtml: return parseTakeoutHtml(text(), timeZone: timeZone)
        }
    }

    static func source(of format: Format) -> Source {
        switch format {
        case .lastfmCsv, .lastfmJson: return .lastfm
        case .spotifyJson: return .spotify
        case .takeoutJson, .takeoutHtml: return .youtube
        }
    }

    private static func str(_ o: [String: Any], _ key: String) -> String? {
        switch o[key] {
        case let s as String: return s
        case let n as NSNumber: return n.stringValue
        default: return nil
        }
    }

    /// Last.fm gives artist/album either as text or as `{"#text": …}` / `{"name": …}`.
    private static func textOf(_ o: [String: Any], _ key: String) -> String? {
        if let s = o[key] as? String { return s }
        if let inner = o[key] as? [String: Any] { return str(inner, "#text") ?? str(inner, "name") }
        return nil
    }

    /// Minimal RFC 4180 CSV reader (quotes, doubled quotes, line breaks in quotes).
    enum Csv {
        static func parse(_ text: String) -> [[String]] {
            var rows: [[String]] = []
            var row: [String] = []
            var field = ""
            var quoted = false
            var chars = Array(text.unicodeScalars)
            if chars.first == "\u{FEFF}" { chars.removeFirst() }
            var i = 0
            while i < chars.count {
                let c = chars[i]
                if quoted {
                    if c == "\"" {
                        if i + 1 < chars.count, chars[i + 1] == "\"" { field.unicodeScalars.append("\""); i += 1 } else { quoted = false }
                    } else {
                        field.unicodeScalars.append(c)
                    }
                } else {
                    switch c {
                    case "\"": quoted = true
                    case ",": row.append(field); field = ""
                    case "\n", "\r":
                        if c == "\r", i + 1 < chars.count, chars[i + 1] == "\n" { i += 1 }
                        row.append(field); field = ""
                        rows.append(row); row = []
                    default: field.unicodeScalars.append(c)
                    }
                }
                i += 1
            }
            if !field.isEmpty || !row.isEmpty { row.append(field); rows.append(row) }
            return rows
        }
    }
}

private extension String {
    var trimmed: String { trimmingCharacters(in: .whitespacesAndNewlines) }
}
