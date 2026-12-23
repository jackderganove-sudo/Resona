//
//  SoundCloudParser.swift
//  Resona
//
//  Round 17 point 4: parsers for SoundCloud's web API (api-v2.soundcloud.com).
//  Logic follows the yt-dlp SoundCloud extractor (yt_dlp/extractor/soundcloud.py,
//  The Unlicense): client_id from the web app, transcodings -> stream URL, "abr_" and
//  encrypted (DRM) transcodings skipped, previews detected by "snipped" / "/preview/".
//  Twin of SoundCloudParser.kt.
//

import Foundation

enum SoundCloudParser {
    struct Transcoding: Equatable, Sendable {
        var url: String
        var preset: String
        var proto: StreamProtocol
        var mimeType: String?
        var isPreview: Bool
    }

    struct Track: Sendable {
        var item: SourceItem
        var transcodings: [Transcoding]
        var trackAuthorization: String?
        var policy: String?
        var downloadable: Bool
    }

    // MARK: client_id

    /// client_id from the soundcloud.com page (2026: embedded JSON `"clientId":"…"`).
    static func clientID(fromHTML html: String) -> String? {
        firstGroup(#""clientId"\s*:\s*"([0-9a-zA-Z]{32})""#, in: html)
    }

    /// Script bundles of the page, last first (yt-dlp order).
    static func scriptURLs(_ html: String) -> [String] {
        allGroups(#"<script[^>]+src="([^"]+)""#, in: html).reversed()
    }

    /// Older pages: `client_id:"…"` in one of the JS bundles.
    static func clientID(fromScript js: String) -> String? {
        firstGroup(#"client_id\s*:\s*"([0-9a-zA-Z]{32})""#, in: js)
    }

    // MARK: objects

    static func parseCollection(_ data: Data, offset: Int, limit: Int) throws -> SourcePage<SourceItem> {
        let root = try object(data)
        let items = (root["collection"] as? [[String: Any]] ?? []).compactMap(parseObject)
        let next = root["next_href"] as? String
        return SourcePage(items: items, nextOffset: next != nil && !items.isEmpty ? offset + limit : nil)
    }

    static func parseObject(_ data: Data) throws -> SourceItem {
        guard let item = parseObject(try object(data)) else {
            throw SourceError(reason: .extractionFailed, message: "SoundCloud: unknown object")
        }
        return item
    }

    static func parseObject(_ o: [String: Any]) -> SourceItem? {
        switch o["kind"] as? String {
        case "track": return try? parseTrack(o).item
        case "user": return parseUser(o)
        case "playlist", "system-playlist": return parsePlaylist(o)
        default: return nil
        }
    }

    static func parseTrack(_ data: Data) throws -> Track { try parseTrack(try object(data)) }

    static func parseTrack(_ o: [String: Any]) throws -> Track {
        guard let id = int(o["id"]) else { throw SourceError(reason: .notFound, message: "SoundCloud: track without id") }
        let user = o["user"] as? [String: Any]
        let transcodings = ((o["media"] as? [String: Any])?["transcodings"] as? [[String: Any]] ?? []).compactMap(parseTranscoding)
        let policy = o["policy"] as? String
        let previewOnly = policy == "SNIP" || (!transcodings.isEmpty && transcodings.allSatisfy(\.isPreview))
        let downloadable = (o["downloadable"] as? Bool) == true && (o["has_downloads_left"] as? Bool) != false
        let seconds = (int(o["full_duration"]) ?? int(o["duration"])).map { $0 / 1000 }
        let item = SourceItem(
            source: .soundcloud, kind: .track, key: String(id),
            title: o["title"] as? String ?? "",
            subtitle: user?["username"] as? String,
            ownerKey: int(user?["id"]).map(String.init),
            durationSeconds: seconds,
            artworkURL: artwork(o["artwork_url"] as? String ?? user?["avatar_url"] as? String),
            webURL: (o["permalink_url"] as? String).flatMap(URL.init(string:)),
            tags: tags(o["tag_list"] as? String, genre: o["genre"] as? String),
            description: o["description"] as? String,
            playCount: int(o["playback_count"]),
            createdAt: o["created_at"] as? String,
            capabilities: .soundCloud(downloadable: downloadable, durationSeconds: seconds, previewOnly: previewOnly))
        return Track(item: item, transcodings: transcodings, trackAuthorization: o["track_authorization"] as? String,
                     policy: policy, downloadable: downloadable)
    }

    static func parseUser(_ o: [String: Any]) -> SourceItem {
        let full = (o["full_name"] as? String).flatMap { $0.trimmingCharacters(in: .whitespaces).isEmpty ? nil : $0 }
        return SourceItem(
            source: .soundcloud, kind: .artist, key: int(o["id"]).map(String.init) ?? "",
            title: o["username"] as? String ?? "", subtitle: full, ownerKey: int(o["id"]).map(String.init),
            artworkURL: artwork(o["avatar_url"] as? String),
            webURL: (o["permalink_url"] as? String).flatMap(URL.init(string:)),
            description: o["description"] as? String, playCount: int(o["followers_count"]),
            capabilities: .soundcloud)
    }

    static func parsePlaylist(_ o: [String: Any]) -> SourceItem {
        let user = o["user"] as? [String: Any]
        let setType = o["set_type"] as? String
        let isAlbum = (o["is_album"] as? Bool) == true || setType == "album" || setType == "ep"
        return SourceItem(
            source: .soundcloud, kind: isAlbum ? .album : .playlist,
            key: int(o["id"]).map(String.init) ?? (o["urn"] as? String ?? ""),
            title: o["title"] as? String ?? "", subtitle: user?["username"] as? String,
            ownerKey: int(user?["id"]).map(String.init),
            durationSeconds: int(o["duration"]).map { $0 / 1000 },
            artworkURL: artwork(o["artwork_url"] as? String ?? user?["avatar_url"] as? String),
            webURL: (o["permalink_url"] as? String).flatMap(URL.init(string:)),
            playCount: int(o["track_count"]), capabilities: .soundcloud)
    }

    /// Full tracks of a playlist and the ids still to fetch (SoundCloud sends stubs after the first few).
    static func playlistTracks(_ data: Data) throws -> (full: [SourceItem], missing: [Int]) {
        var full: [SourceItem] = [], missing: [Int] = []
        for t in (try object(data))["tracks"] as? [[String: Any]] ?? [] {
            if t["title"] != nil, let track = try? parseTrack(t) { full.append(track.item) } else if let id = int(t["id"]) { missing.append(id) }
        }
        return (full, missing)
    }

    /// Track ids of a playlist in playlist order.
    static func playlistOrder(_ data: Data) throws -> [String] {
        var seen = Set<String>()
        return ((try object(data))["tracks"] as? [[String: Any]] ?? []).compactMap { int($0["id"]).map(String.init) }
            .filter { seen.insert($0).inserted }
    }

    /// `tracks?ids=…` answers with a plain array.
    static func parseTrackArray(_ data: Data) -> [SourceItem] {
        ((try? JSONSerialization.jsonObject(with: data)) as? [[String: Any]] ?? []).compactMap { try? parseTrack($0).item }
    }

    static func parseTranscoding(_ o: [String: Any]) -> Transcoding? {
        guard let url = o["url"] as? String else { return nil }
        let preset = o["preset"] as? String ?? ""
        let format = o["format"] as? [String: Any]
        let protocolName = format?["protocol"] as? String ?? ""
        // yt-dlp: "abr_*" (adaptive, 404 today) and encrypted HLS (DRM) can't be played.
        if preset.hasPrefix("abr_") || protocolName.contains("encrypted") { return nil }
        let proto: StreamProtocol
        switch protocolName {
        case "progressive": proto = .http
        case "hls": proto = .hls
        default: return nil
        }
        let preview = (o["snipped"] as? Bool) == true || url.contains("/preview/")
        return Transcoding(url: url, preset: preset, proto: proto, mimeType: format?["mime_type"] as? String, isPreview: preview)
    }

    /// Best first: full tracks before previews, progressive MP3, then HLS AAC 160k / AAC / Opus / MP3.
    static func order(_ list: [Transcoding]) -> [Transcoding] {
        func rank(_ t: Transcoding) -> Int {
            if t.proto == .http { return 0 }
            if t.preset.hasPrefix("aac_160") || t.preset.hasPrefix("aac_256") { return 1 }
            if t.preset.hasPrefix("aac") { return 2 }
            if t.preset.hasPrefix("opus") { return 3 }
            return 4
        }
        return list.enumerated().sorted { a, b in
            let ka = (a.element.isPreview ? 1 : 0, rank(a.element), a.offset)
            let kb = (b.element.isPreview ? 1 : 0, rank(b.element), b.offset)
            return ka < kb
        }.map(\.element)
    }

    /// Answer of a transcoding URL: `{"url": "https://…"}`.
    static func streamURL(_ data: Data) throws -> URL {
        guard let s = (try object(data))["url"] as? String, let url = URL(string: s) else {
            throw SourceError(reason: .extractionFailed, message: "SoundCloud: no stream url")
        }
        return url
    }

    /// Answer of tracks/<id>/download: `{"redirectUri": "https://…"}`.
    static func downloadURL(_ data: Data) throws -> URL {
        guard let s = (try object(data))["redirectUri"] as? String, let url = URL(string: s) else {
            throw SourceError(reason: .extractionFailed, message: "SoundCloud: no download url")
        }
        return url
    }

    static func failure(for t: Track) -> SourceError? {
        if t.policy == "BLOCK" { return SourceError(reason: .geoBlocked, message: "SoundCloud: not available in this country") }
        if t.transcodings.isEmpty { return SourceError(reason: .restricted, message: "SoundCloud: no playable stream (DRM or private)") }
        return nil
    }

    // MARK: helpers

    /// "…-large.jpg" (100 px) -> "…-t500x500.jpg".
    static func artwork(_ url: String?) -> URL? {
        url.flatMap { URL(string: $0.replacingOccurrences(of: "-large.", with: "-t500x500.")) }
    }

    static func tags(_ tagList: String?, genre: String?) -> [String] {
        var out: [String] = []
        if let genre, !genre.trimmingCharacters(in: .whitespaces).isEmpty { out.append(genre) }
        // tag_list: space separated, multi-word tags in double quotes.
        let regex = try! NSRegularExpression(pattern: #""([^"]+)"|(\S+)"#)
        let text = tagList ?? ""
        for m in regex.matches(in: text, range: NSRange(text.startIndex..., in: text)) {
            let r = m.range(at: 1).location != NSNotFound ? m.range(at: 1) : m.range(at: 2)
            guard let range = Range(r, in: text) else { continue }
            let t = String(text[range])
            if !t.isEmpty, !out.contains(where: { $0.caseInsensitiveCompare(t) == .orderedSame }) { out.append(t) }
        }
        return out
    }

    private static func object(_ data: Data) throws -> [String: Any] {
        guard let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw SourceError(reason: .extractionFailed, message: "SoundCloud: invalid JSON")
        }
        return o
    }

    private static func int(_ any: Any?) -> Int? {
        if let n = any as? NSNumber, CFGetTypeID(n) != CFBooleanGetTypeID() { return n.intValue }
        if let s = any as? String { return Int(s) }
        return nil
    }

    private static func firstGroup(_ pattern: String, in text: String) -> String? { allGroups(pattern, in: text).first }

    private static func allGroups(_ pattern: String, in text: String) -> [String] {
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return [] }
        return regex.matches(in: text, range: NSRange(text.startIndex..., in: text)).compactMap {
            Range($0.range(at: 1), in: text).map { String(text[$0]) }
        }
    }
}
