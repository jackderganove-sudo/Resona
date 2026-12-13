//
//  MixcloudParser.swift
//  Resona
//
//  Round 17: parsers for api.mixcloud.com (REST, metadata) and app.mixcloud.com/graphql
//  (sections, streams). Stream decoding follows the yt-dlp Mixcloud extractor
//  (yt_dlp/extractor/mixcloud.py, The Unlicense): URLs are Base64 and XOR'ed with a
//  fixed key. Twin of MixcloudParser.kt in Resona-Android.
//

import Foundation

enum MixcloudParser {
    static let webBase = "https://www.mixcloud.com"
    private static let xorKey = Array("IFYOUWANTTHEARTISTSTOGETPAIDDONOTDOWNLOADFROMMIXCLOUD".utf8)

    // MARK: REST

    static func parseList(_ data: Data, offset: Int) throws -> SourcePage<SourceItem> {
        let root = try object(data)
        try checkError(root)
        let list = root["data"] as? [[String: Any]] ?? []
        let items = list.compactMap(parseRestObject)
        let hasNext = (root["paging"] as? [String: Any])?["next"] is String
        return SourcePage(items: items, nextOffset: hasNext && !list.isEmpty ? offset + list.count : nil)
    }

    /// One REST object: cloudcast, user or tag (decided by its fields).
    static func parseRestObject(_ o: [String: Any]) -> SourceItem? {
        guard let key = o["key"] as? String, let name = o["name"] as? String else { return nil }
        let web = URL(string: o["url"] as? String ?? webBase + key)
        if o["audio_length"] != nil || o["user"] is [String: Any] {
            let user = o["user"] as? [String: Any]
            return SourceItem(
                source: .mixcloud, kind: .mix, key: key, title: name,
                subtitle: user?["name"] as? String,
                ownerKey: user?["key"] as? String,
                durationSeconds: int(o["audio_length"]),
                artworkURL: bestPicture(o["pictures"]),
                webURL: web,
                tags: (o["tags"] as? [[String: Any]] ?? []).compactMap { $0["name"] as? String },
                description: o["description"] as? String,
                playCount: int(o["play_count"]),
                createdAt: o["created_time"] as? String,
                capabilities: .mixcloud)
        }
        if o["type"] as? String == "user" || o["username"] != nil {
            let place = [o["city"] as? String, o["country"] as? String].compactMap { $0 }.filter { !$0.isEmpty }
            let bio = (o["biog"] as? String).flatMap { $0.isEmpty ? nil : $0 }
            return SourceItem(
                source: .mixcloud, kind: .artist, key: key, title: name,
                subtitle: place.isEmpty ? nil : place.joined(separator: ", "),
                artworkURL: bestPicture(o["pictures"]), webURL: web,
                description: bio, capabilities: .mixcloud)
        }
        return SourceItem(source: .mixcloud, kind: .tag, key: key, title: name, webURL: web, capabilities: .mixcloud)
    }

    static func parseObject(_ data: Data) throws -> SourceItem {
        let root = try object(data)
        try checkError(root)
        guard let item = parseRestObject(root) else {
            throw SourceError(reason: .notFound, message: "Mixcloud: unknown object")
        }
        return item
    }

    /// REST error: {"error": {"type": "RateLimitException", "retry_after": 12}} etc.
    static func checkError(_ root: [String: Any]) throws {
        guard let err = root["error"] as? [String: Any] else { return }
        let type = err["type"] as? String ?? ""
        let retry = int(err["retry_after"]) ?? int(root["retry_after"])
        if retry != nil || type.localizedCaseInsensitiveContains("RateLimit") {
            throw SourceError(reason: .rateLimited, message: "Mixcloud: rate limit", retryAfterSeconds: retry ?? 60)
        }
        if type.localizedCaseInsensitiveContains("NotFound") {
            throw SourceError(reason: .notFound, message: "Mixcloud: not found")
        }
        throw SourceError(reason: .extractionFailed, message: "Mixcloud: \(err["message"] as? String ?? type)")
    }

    private static func bestPicture(_ any: Any?) -> URL? {
        guard let p = any as? [String: Any] else { return nil }
        for k in ["1024wx1024h", "768wx768h", "640wx640h", "extra_large", "large", "medium"] {
            if let s = p[k] as? String, let u = URL(string: s) { return u }
        }
        return nil
    }

    // MARK: GraphQL

    /// Lookup needs the decoded user name and slug: "/dj/my%20mix/" -> ("dj", "my mix").
    static func splitKey(_ key: String) throws -> (user: String, slug: String) {
        let parts = key.split(separator: "/").map(String.init)
        guard parts.count >= 2 else { throw SourceError(reason: .notFound, message: "Mixcloud: invalid key \(key)") }
        return (parts[0].removingPercentEncoding ?? parts[0], parts[1].removingPercentEncoding ?? parts[1])
    }

    /// Same fields as yt-dlp plus sections (verified in CI 13.12.2026).
    static func cloudcastQuery(user: String, slug: String) -> String {
        func esc(_ s: String) -> String { s.replacingOccurrences(of: "\\", with: "\\\\").replacingOccurrences(of: "\"", with: "\\\"") }
        return """
        {
          cloudcastLookup(lookup: {username: "\(esc(user))", slug: "\(esc(slug))"}) {
            id name slug url audioLength description isExclusive restrictedReason plays publishDate
            owner { displayName username url }
            picture(width: 1024, height: 1024) { url }
            tags { tag { name } }
            streamInfo { url hlsUrl dashUrl }
            sections {
              __typename
              ... on TrackSection { artistName songName startSeconds }
              ... on ChapterSection { chapter startSeconds }
            }
          }
        }
        """
    }

    struct Cloudcast {
        var item: SourceItem
        var formats: [StreamFormat]
        var restrictedReason: String?
        var isExclusive: Bool
    }

    static func parseGraphQLCloudcast(_ data: Data, key: String) throws -> Cloudcast {
        let root = try object(data)
        guard let c = (root["data"] as? [String: Any])?["cloudcastLookup"] as? [String: Any] else {
            if let errors = root["errors"] as? [[String: Any]], let first = errors.first {
                throw SourceError(reason: .extractionFailed, message: "Mixcloud: \(first["message"] as? String ?? "GraphQL error")")
            }
            throw SourceError(reason: .notFound, message: "Mixcloud: mix not found")
        }
        let owner = c["owner"] as? [String: Any]
        let username = owner?["username"] as? String
        let item = SourceItem(
            source: .mixcloud, kind: .mix, key: key,
            title: c["name"] as? String ?? key,
            subtitle: owner?["displayName"] as? String ?? username,
            ownerKey: username.map { "/\($0)/" },
            durationSeconds: int(c["audioLength"]),
            artworkURL: ((c["picture"] as? [String: Any])?["url"] as? String).flatMap(URL.init(string:)),
            webURL: URL(string: c["url"] as? String ?? webBase + key),
            tags: (c["tags"] as? [[String: Any]] ?? []).compactMap { ($0["tag"] as? [String: Any])?["name"] as? String },
            description: c["description"] as? String,
            playCount: int(c["plays"]),
            createdAt: c["publishDate"] as? String,
            sections: parseSections(c["sections"]),
            capabilities: .mixcloud)
        let stream = c["streamInfo"] as? [String: Any]
        var formats: [StreamFormat] = []
        // Order = preference: HLS (seekable), then plain HTTP m4a, then DASH.
        for (field, proto, mime) in [("hlsUrl", StreamProtocol.hls, "application/x-mpegURL"),
                                     ("url", .http, "audio/mp4"),
                                     ("dashUrl", .dash, "application/dash+xml")] {
            if let enc = stream?[field] as? String, let s = decryptURL(enc), s.hasPrefix("http"), let u = URL(string: s) {
                formats.append(StreamFormat(url: u, proto: proto, mimeType: mime))
            }
        }
        return Cloudcast(item: item, formats: formats,
                         restrictedReason: c["restrictedReason"] as? String,
                         isExclusive: c["isExclusive"] as? Bool ?? false)
    }

    static func parseSections(_ any: Any?) -> [MixSection] {
        (any as? [[String: Any]] ?? []).compactMap { s -> MixSection? in
            guard let start = int(s["startSeconds"]) else { return nil }
            if let chapter = s["chapter"] as? String { return MixSection(startSeconds: start, artist: nil, title: chapter, isChapter: true) }
            if let song = s["songName"] as? String {
                let artist = (s["artistName"] as? String).flatMap { $0.isEmpty ? nil : $0 }
                return MixSection(startSeconds: start, artist: artist, title: song)
            }
            return nil
        }.sorted { $0.startSeconds < $1.startSeconds }
    }

    /// Same errors as yt-dlp, as typed reasons.
    static func failure(for c: Cloudcast) -> SourceError? {
        switch c.restrictedReason {
        case "tracklist"?: return SourceError(reason: .geoBlocked, message: "Mixcloud: not available in your country (licensing)")
        case "repeat_play"?: return SourceError(reason: .repeatPlayLimit, message: "Mixcloud: play limit for this mix reached")
        case let r?: return SourceError(reason: .restricted, message: "Mixcloud: mix is restricted (\(r))")
        case nil:
            if c.formats.isEmpty {
                return c.isExclusive
                    ? SourceError(reason: .loginRequired, message: "Mixcloud: exclusive mix, login required")
                    : SourceError(reason: .extractionFailed, message: "Mixcloud: no stream found")
            }
            return nil
        }
    }

    static func decryptURL(_ encoded: String) -> String? {
        guard let bytes = Data(base64Encoded: encoded.trimmingCharacters(in: .whitespacesAndNewlines)) else { return nil }
        let out = bytes.enumerated().map { i, b in b ^ xorKey[i % xorKey.count] }
        return String(bytes: out, encoding: .utf8)
    }

    // MARK: helpers

    private static func object(_ data: Data) throws -> [String: Any] {
        guard let o = try? JSONSerialization.jsonObject(with: data) as? [String: Any] else {
            throw SourceError(reason: .extractionFailed, message: "Mixcloud: unreadable answer")
        }
        return o
    }

    private static func int(_ any: Any?) -> Int? {
        // JSON 0/1 bridge to Bool too: tell real booleans apart by their CF type.
        if let n = any as? NSNumber, CFGetTypeID(n) != CFBooleanGetTypeID() { return n.intValue }
        if let s = any as? String { return Int(s) }
        return nil
    }
}
