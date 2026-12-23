//
//  ExtraLyricsProviders.swift
//  Resona
//
//  Additional sources as in ArchiveTune (GPL-3.0, rukamori/lyrics):
//  BetterLyrics and YouLyPlus (word-synced TTML incl. background vocals),
//  Paxsenix (needs the user's own API key) and YouTube Music's own lyrics
//  tab (plain text, fallback).
//

import Foundation
import SwiftyTube

// MARK: - Shared helpers

enum LyricsRequest {
    static func url(_ base: String, _ items: [String: String?]) -> URL? {
        var components = URLComponents(string: base)
        components?.queryItems = items.compactMap { key, value in
            guard let value, !value.isEmpty else { return nil }
            return URLQueryItem(name: key, value: value)
        }
        return components?.url
    }

    /// Body of a 2xx response, nil otherwise (errors are never thrown).
    static func get(_ url: URL, headers: [String: String] = [:], timeout: TimeInterval = 8) async -> Data? {
        var request = URLRequest(url: url)
        request.timeoutInterval = timeout
        request.setValue("Resona", forHTTPHeaderField: "User-Agent")
        for (key, value) in headers { request.setValue(value, forHTTPHeaderField: key) }
        guard let (data, response) = try? await URLSession.shared.data(for: request),
              let status = (response as? HTTPURLResponse)?.statusCode,
              (200..<300).contains(status) else { return nil }
        return data
    }

    /// Raw TTML, or TTML wrapped in JSON ({"ttml": …}, {"lyrics": …}, …).
    static func ttml(from data: Data) -> String? {
        guard var text = String(data: data, encoding: .utf8) else { return nil }
        text = text.trimmingCharacters(in: CharacterSet.whitespacesAndNewlines.union(CharacterSet(charactersIn: "\u{FEFF}")))
        if text.hasPrefix("<") { return text }
        guard let json = try? JSONSerialization.jsonObject(with: data) else { return nil }
        return findTTML(in: json, depth: 0)
    }

    private static func findTTML(in value: Any, depth: Int) -> String? {
        guard depth < 4 else { return nil }
        if let string = value as? String {
            let trimmed = string.trimmingCharacters(in: .whitespacesAndNewlines)
            if trimmed.hasPrefix("<"), trimmed.range(of: "<tt", options: .caseInsensitive) != nil { return trimmed }
            return nil
        }
        if let dict = value as? [String: Any] {
            for key in ["ttml", "lyrics", "data", "result", "response"] {
                if let nested = dict[key], let found = findTTML(in: nested, depth: depth + 1) { return found }
            }
        }
        return nil
    }

    /// Lyrics text from an arbitrary JSON payload (LRC or plain).
    static func lyricsText(in value: Any, depth: Int = 0) -> String? {
        guard depth < 4 else { return nil }
        if let string = value as? String {
            let trimmed = string.trimmingCharacters(in: .whitespacesAndNewlines)
            return trimmed.isEmpty ? nil : trimmed
        }
        if let dict = value as? [String: Any] {
            if dict["error"] != nil, dict["lyrics"] == nil { return nil }
            for key in ["syncedLyrics", "lrc", "lyrics", "content", "plainLyrics", "text", "lyric"] {
                if let nested = dict[key], let found = lyricsText(in: nested, depth: depth + 1) { return found }
            }
        }
        if let array = value as? [Any] {
            let parts = array.compactMap { lyricsText(in: $0, depth: depth + 1) }
            return parts.isEmpty ? nil : parts.joined(separator: "\n")
        }
        return nil
    }

    /// LRC/enhanced LRC when timestamps are present, plain lines otherwise.
    static func lines(fromText text: String) -> [LyricLine] {
        let synced = LyricsParsing.parseLrc(text)
        if synced.contains(where: { $0.startTime != nil }) { return synced }
        return LyricsText.plainLines(text)
    }
}

// MARK: - BetterLyrics

struct BetterLyricsProvider: LyricsProvider {
    let id = "betterlyrics"
    let name = "Better Lyrics"

    private let base = "https://lyrics-api.boidu.dev/"

    func fetch(query: LyricsQuery) async throws -> [LyricLine] {
        for path in ["getLyrics", "kugou/getLyrics"] {
            guard let url = LyricsRequest.url(base + path, [
                "s": query.title,
                "a": query.artist,
                "al": query.album,
                "d": query.durationSeconds > 0 ? String(query.durationSeconds) : nil
            ]) else { continue }
            guard let data = await LyricsRequest.get(url),
                  let ttml = LyricsRequest.ttml(from: data) else { continue }
            let lines = TTMLLyricsParser.parse(ttml)
            if !lines.isEmpty { return lines }
        }
        throw LyricsError.notFound
    }
}

// MARK: - YouLyPlus (lyricsplus mirrors)

struct YouLyPlusProvider: LyricsProvider {
    let id = "youlyplus"
    let name = "YouLyPlus"

    private let mirrors = [
        "https://lyricsplus.binimum.org/",
        "https://lyricsplus.prjktla.my.id/",
        "https://lyricsplus.prjktla.workers.dev/",
        "https://lyricsplus.atomix.one/",
        "https://lyricsplus-seven.vercel.app/"
    ]

    func fetch(query: LyricsQuery) async throws -> [LyricLine] {
        let params: [String: String?] = [
            "title": query.title,
            "artist": query.artist,
            "album": query.album,
            "duration": query.durationSeconds > 0 ? String(query.durationSeconds) : nil
        ]
        for mirror in mirrors {
            try Task.checkCancellation()
            // 1) TTML (word-synced)
            if let url = LyricsRequest.url(mirror + "v1/ttml/get", params),
               let data = await LyricsRequest.get(url, headers: ["Accept": "application/json"], timeout: 5),
               let ttml = LyricsRequest.ttml(from: data) {
                let lines = TTMLLyricsParser.parse(ttml)
                if !lines.isEmpty { return lines }
            }
            // 2) JSON lines with syllables
            if let url = LyricsRequest.url(mirror + "v2/lyrics/get", params),
               let data = await LyricsRequest.get(url, headers: ["Accept": "application/json"], timeout: 5),
               let lines = Self.parseJSONLines(data), !lines.isEmpty {
                return lines
            }
        }
        throw LyricsError.notFound
    }

    /// {"type":"Word"|"Line","lyrics":[{"time":ms,"text":…,"syllabus":[{"time":ms,"duration":ms,"text":…,"isBackground":…}]}]}
    static func parseJSONLines(_ data: Data) -> [LyricLine]? {
        guard let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let items = json["lyrics"] as? [[String: Any]], !items.isEmpty else { return nil }
        let wordSynced = (json["type"] as? String)?.lowercased() == "word"
        func seconds(_ any: Any?) -> TimeInterval? { (any as? NSNumber).map { $0.doubleValue / 1000 } }
        return items.compactMap { item in
            let start = seconds(item["time"])
            let syllables = (item["syllabus"] as? [[String: Any]]) ?? []
            let main = syllables.filter { ($0["isBackground"] as? Bool) != true }
            let background = syllables.filter { ($0["isBackground"] as? Bool) == true }
                .compactMap { $0["text"] as? String }.joined()
                .trimmingCharacters(in: CharacterSet.whitespaces.union(CharacterSet(charactersIn: "()")))
            var words: [LyricWord]?
            if wordSynced, main.count > 1 {
                words = main.compactMap { s in
                    guard let text = s["text"] as? String, let t = seconds(s["time"]) else { return nil }
                    return LyricWord(text: text, start: t, end: t + (seconds(s["duration"]) ?? 0))
                }
            }
            let text = (words?.map(\.text).joined() ?? (item["text"] as? String) ?? "")
                .trimmingCharacters(in: .whitespaces)
            guard !text.isEmpty else { return nil }
            return LyricLine(text: text, startTime: start, words: words, backgroundText: background.isEmpty ? nil : background)
        }
    }
}

// MARK: - Paxsenix

/// Needs the user's own Paxsenix API key (Songtext settings); without one
/// the provider is skipped silently.
struct PaxsenixProvider: LyricsProvider {
    let id = "paxsenix"
    let name = "Paxsenix"

    static let apiKeyDefaultsKey = "resona.paxsenixApiKey"
    private let base = "https://api.paxsenix.org/"

    static var apiKey: String {
        (UserDefaults.standard.string(forKey: apiKeyDefaultsKey) ?? "").trimmingCharacters(in: .whitespacesAndNewlines)
    }

    func fetch(query: LyricsQuery) async throws -> [LyricLine] {
        let key = Self.apiKey
        guard !key.isEmpty else { throw LyricsError.notFound }
        let headers = ["Authorization": "Bearer \(key)", "Accept": "application/json, text/plain, */*"]
        let requests: [(String, [String: String?])] = [
            ("lyrics/musixmatch", ["t": query.title, "a": query.artist, "d": String(query.durationSeconds)]),
            ("lyrics/lrcget", ["q": "\(query.title) \(query.artist)"])
        ]
        for (path, params) in requests {
            guard let url = LyricsRequest.url(base + path, params),
                  let data = await LyricsRequest.get(url, headers: headers) else { continue }
            if let lines = Self.parse(data), !lines.isEmpty { return lines }
        }
        throw LyricsError.notFound
    }

    /// Apple-Music style {"content":[{"timestamp":ms,"text":[{"text":…}]}]}
    /// or any JSON/plain payload containing LRC or plain lyrics.
    static func parse(_ data: Data) -> [LyricLine]? {
        let json = try? JSONSerialization.jsonObject(with: data)
        if let dict = json as? [String: Any], let content = dict["content"] as? [[String: Any]], !content.isEmpty {
            let lines = content.compactMap { item -> LyricLine? in
                let start = (item["timestamp"] as? NSNumber).map { $0.doubleValue / 1000 }
                let parts = (item["text"] as? [[String: Any]])?.compactMap { $0["text"] as? String } ?? []
                let text = parts.map { $0.trimmingCharacters(in: .whitespaces) }.joined(separator: " ")
                return text.isEmpty ? nil : LyricLine(text: text, startTime: start)
            }
            if !lines.isEmpty { return lines }
        }
        let text = json.flatMap { LyricsRequest.lyricsText(in: $0) } ?? String(data: data, encoding: .utf8)
        guard let text, !text.isEmpty else { return nil }
        return LyricsRequest.lines(fromText: text)
    }
}

// MARK: - YouTube Music

/// The lyrics tab of YouTube Music itself (usually plain text) — fallback.
struct YouTubeMusicLyricsProvider: LyricsProvider {
    let id = "youtube"
    let name = "YouTube Music"

    func fetch(query: LyricsQuery) async throws -> [LyricLine] {
        guard let videoId = query.videoId else { throw LyricsError.notFound }
        let next = try await InnerTubeClient.tropShared.next(videoId: videoId)
        guard let browseId = Self.lyricsBrowseId(in: next) else { throw LyricsError.notFound }
        // Round 13 (ArchiveTune 16.1): the Android Music client gets line-synced lyrics
        // (timedLyricsData) where the web client only has plain text.
        if let timed = try? await InnerTubeClient.tropShared.browse(browseId: browseId, client: .androidMusicLyrics),
           let lines = Self.timedLines(in: timed) {
            return lines
        }
        let page = try await InnerTubeClient.tropShared.browse(browseId: browseId)
        guard let text = Self.descriptionText(in: page), !text.isEmpty else { throw LyricsError.notFound }
        let lines = LyricsText.plainLines(text)
        guard !lines.isEmpty else { throw LyricsError.notFound }
        return lines
    }

    /// Tab whose browse endpoint has pageType MUSIC_PAGE_TYPE_TRACK_LYRICS.
    static func lyricsBrowseId(in value: Any) -> String? {
        if let dict = value as? [String: Any] {
            if let browse = dict["browseEndpoint"] as? [String: Any],
               let id = browse["browseId"] as? String,
               let config = (browse["browseEndpointContextSupportedConfigs"] as? [String: Any])?["browseEndpointContextMusicConfig"] as? [String: Any],
               (config["pageType"] as? String) == "MUSIC_PAGE_TYPE_TRACK_LYRICS" {
                return id
            }
            for nested in dict.values {
                if let found = lyricsBrowseId(in: nested) { return found }
            }
        } else if let array = value as? [Any] {
            for nested in array {
                if let found = lyricsBrowseId(in: nested) { return found }
            }
        }
        return nil
    }

    /// timedLyricsModel.lyricsData.timedLyricsData[]: lyricLine + cueRange.startTimeMilliseconds.
    /// Nil when absent or not synced.
    static func timedLines(in value: Any) -> [LyricLine]? {
        guard let entries = timedLyricsData(in: value) else { return nil }
        let lines: [(text: String, start: Double?)] = entries.compactMap { entry in
            guard let raw = entry["lyricLine"] as? String else { return nil }
            let text = raw.replacingOccurrences(of: "\r", with: " ").replacingOccurrences(of: "\n", with: " ")
                .trimmingCharacters(in: .whitespaces)
            guard !text.isEmpty else { return nil }
            let cue = entry["cueRange"] as? [String: Any]
            let start = (cue?["startTimeMilliseconds"] as? String).flatMap(Double.init)
                ?? (cue?["startTimeMilliseconds"] as? NSNumber)?.doubleValue
            return (text, start.map { $0 / 1000 })
        }
        let synced = !lines.isEmpty && lines.allSatisfy { $0.start != nil } && lines.contains { ($0.start ?? 0) > 0 }
        guard synced else { return nil }
        return lines.map { LyricLine(text: $0.text, startTime: $0.start) }
    }

    private static func timedLyricsData(in value: Any) -> [[String: Any]]? {
        if let dict = value as? [String: Any] {
            if let data = dict["timedLyricsData"] as? [[String: Any]] { return data }
            for nested in dict.values {
                if let found = timedLyricsData(in: nested) { return found }
            }
        } else if let array = value as? [Any] {
            for nested in array {
                if let found = timedLyricsData(in: nested) { return found }
            }
        }
        return nil
    }

    /// musicDescriptionShelfRenderer.description.runs[].text
    static func descriptionText(in value: Any) -> String? {
        if let dict = value as? [String: Any] {
            if let shelf = dict["musicDescriptionShelfRenderer"] as? [String: Any],
               let runs = (shelf["description"] as? [String: Any])?["runs"] as? [[String: Any]] {
                return runs.compactMap { $0["text"] as? String }.joined()
            }
            for nested in dict.values {
                if let found = descriptionText(in: nested) { return found }
            }
        } else if let array = value as? [Any] {
            for nested in array {
                if let found = descriptionText(in: nested) { return found }
            }
        }
        return nil
    }
}

extension YouTubeClient {
    /// YouTube Music for Android: its lyrics browse answers with line timings.
    static let androidMusicLyrics = YouTubeClient(
        clientName: "ANDROID_MUSIC",
        clientVersion: "7.27.52",
        clientId: 21,
        userAgent: "com.google.android.apps.youtube.music/7.27.52 (Linux; U; Android 15; en_US; Pixel 9 Pro; Build/AP4A.250205.002; Cronet/132.0.6834.79) gzip",
        osName: "Android",
        osVersion: "15",
        deviceMake: "Google",
        deviceModel: "Pixel 9 Pro",
        androidSdkVersion: "35"
    )
}

// MARK: - LRC.red

/// lrc.red (round 13, from ArchiveTune 16.1): search by title + main artist,
/// matched by title, artist and duration (±3 s), lyrics as TTML by ISRC.
struct LrcRedProvider: LyricsProvider {
    let id = "lrcred"
    let name = "LRC.red"

    struct Hit: Equatable {
        let isrc: String
        let title: String
        let artist: String
        let duration: Double?
        let byModel: Bool
    }

    func fetch(query: LyricsQuery) async throws -> [LyricLine] {
        for hit in try await hits(query).prefix(3) {
            guard let url = URL(string: "https://lrc.red/s/\(hit.isrc).ttml"),
                  let data = await LyricsRequest.get(url, headers: ["Accept": "application/ttml+xml, application/xml, text/xml"]),
                  let ttml = String(data: data, encoding: .utf8) else { continue }
            let lines = TTMLLyricsParser.parse(ttml)
            if !lines.isEmpty { return lines }
        }
        throw LyricsError.notFound
    }

    private func hits(_ query: LyricsQuery) async throws -> [Hit] {
        let title = query.title.trimmingCharacters(in: .whitespaces)
        let artist = query.artist.trimmingCharacters(in: .whitespaces)
        guard !title.isEmpty, !artist.isEmpty,
              let url = LyricsRequest.url("https://lrc.red/search.json", ["q": "\(Self.cleanTitle(title)) \(Self.primaryArtist(artist))"]),
              let data = await LyricsRequest.get(url, headers: ["Accept": "application/json"]),
              let json = try? JSONSerialization.jsonObject(with: data) as? [String: Any],
              let raw = json["hits"] as? [[String: Any]] else { throw LyricsError.notFound }
        let hits = raw.compactMap { item -> Hit? in
            guard let isrc = item["isrc"] as? String, let t = item["title"] as? String, let a = item["artist"] as? String else { return nil }
            return Hit(isrc: isrc, title: t, artist: a, duration: (item["duration"] as? NSNumber)?.doubleValue,
                       byModel: (item["byModel"] as? Bool) ?? false)
        }
        return Self.rank(hits, title: title, artist: artist, duration: query.durationSeconds)
    }

    /// Matching hits, best first: exact title before contained, human before model, closest duration.
    static func rank(_ hits: [Hit], title: String, artist: String, duration: Int) -> [Hit] {
        let wantedTitle = normalize(cleanTitle(title))
        let wantedArtists = splitArtists(artist)
        guard !wantedTitle.isEmpty, !wantedArtists.isEmpty else { return [] }
        var seen = Set<String>()
        return hits
            .filter { $0.isrc.range(of: "^[A-Z0-9]{12}$", options: .regularExpression) != nil }
            .compactMap { hit -> (Hit, Int, Double)? in
                let candidate = normalize(cleanTitle(hit.title))
                let score = candidate.isEmpty ? 0 : candidate == wantedTitle ? 2
                    : (candidate.contains(wantedTitle) || wantedTitle.contains(candidate)) ? 1 : 0
                guard score > 0, artistMatches(wantedArtists, hit.artist) else { return nil }
                var delta = Double.greatestFiniteMagnitude
                if duration > 0, let d = hit.duration {
                    delta = abs(d - Double(duration))
                    if delta > 3 { return nil }
                }
                return (hit, score, delta)
            }
            .sorted { a, b in
                if a.1 != b.1 { return a.1 > b.1 }
                if a.0.byModel != b.0.byModel { return !a.0.byModel }
                return a.2 < b.2
            }
            .map(\.0)
            .filter { seen.insert($0.isrc).inserted }
    }

    private static let separator = #"\s*(?:,|&|/|\band\b|\bx\b|\bwith\b|\bfeat\.?|\bft\.?)\s*"#

    static func cleanTitle(_ title: String) -> String {
        var t = title.replacingOccurrences(of: #"\s*[(\[【][^)\]】]*[)\]】]"#, with: "", options: .regularExpression)
        t = t.replacingOccurrences(of: #"\s+(?:feat\.?|ft\.?|featuring)\s+.*$"#, with: "", options: [.regularExpression, .caseInsensitive])
        if let dash = t.range(of: " - ") { t = String(t[..<dash.lowerBound]) }
        t = t.trimmingCharacters(in: .whitespaces)
        return t.isEmpty ? title.trimmingCharacters(in: .whitespaces) : t
    }

    static func primaryArtist(_ artist: String) -> String {
        artist.replacingOccurrences(of: separator, with: "\u{1F}", options: [.regularExpression, .caseInsensitive])
            .split(separator: "\u{1F}").first.map { String($0).trimmingCharacters(in: .whitespaces) } ?? artist
    }

    static func splitArtists(_ artist: String) -> [String] {
        var seen = Set<String>()
        return artist.replacingOccurrences(of: separator, with: "\u{1F}", options: [.regularExpression, .caseInsensitive])
            .split(separator: "\u{1F}").map { normalize(String($0)) }.filter { !$0.isEmpty && seen.insert($0).inserted }
    }

    static func normalize(_ value: String) -> String {
        value.folding(options: [.diacriticInsensitive, .caseInsensitive, .widthInsensitive], locale: nil)
            .lowercased()
            .unicodeScalars.filter { CharacterSet.alphanumerics.contains($0) }
            .map(String.init).joined()
    }

    private static func artistMatches(_ wanted: [String], _ candidate: String) -> Bool {
        let candidates = splitArtists(candidate)
        let joined = normalize(candidate)
        return wanted.contains { w in joined.contains(w) || candidates.contains { $0.contains(w) || w.contains($0) } }
    }
}
