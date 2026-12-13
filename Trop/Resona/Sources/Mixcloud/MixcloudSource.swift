//
//  MixcloudSource.swift
//  Resona
//
//  Round 17: Mixcloud as second music source. Metadata from api.mixcloud.com,
//  streams via the GraphQL lookup (yt-dlp logic, see MixcloudParser). Only one
//  mix is resolved per playback, never whole lists. Twin of MixcloudSource.kt.
//

import Foundation

/// Lists for the home screen ("DJ-Mixe") and tag pages. Mixcloud's site-wide
/// /popular/ and /new/ are gone (12/2026): lists come from tags.
enum MixcloudList: Equatable, Sendable {
    case tagPopular(String)
    case tagLatest(String)
    case userMixes(String)

    var path: String {
        switch self {
        case .tagPopular(let t): return "discover/\(t)/popular/"
        case .tagLatest(let t): return "discover/\(t)/latest/"
        case .userMixes(let u): return "\(u.trimmingCharacters(in: CharacterSet(charactersIn: "/")))/cloudcasts/"
        }
    }
}

struct MixcloudSource: MusicSource {
    static let api = "https://api.mixcloud.com/"
    static let graphQL = "https://app.mixcloud.com/graphql"
    static let listTTL: TimeInterval = 10 * 60
    static let detailTTL: TimeInterval = 24 * 60 * 60
    static let streamTTL: TimeInterval = 5 * 60

    var http: SourceHTTP = URLSessionSourceHTTP()
    var cache = SourceResponseCache()
    let id: SourceID = .mixcloud

    private var headers: [String: String] { ["User-Agent": sourceBrowserUserAgent, "Accept": "application/json"] }

    func search(_ query: String, kind: SourceItemKind, offset: Int = 0, limit: Int = 20) async throws -> SourcePage<SourceItem> {
        let type: String
        switch kind {
        case .artist: type = "user"
        case .tag: type = "tag"
        default: type = "cloudcast"
        }
        let q = query.trimmingCharacters(in: .whitespaces).addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""
        return try MixcloudParser.parseList(try await rest("search/?q=\(q)&type=\(type)&limit=\(limit)&offset=\(offset)", ttl: Self.listTTL), offset: offset)
    }

    func browse(_ list: MixcloudList, offset: Int = 0, limit: Int = 20) async throws -> SourcePage<SourceItem> {
        try MixcloudParser.parseList(try await rest("\(list.path)?limit=\(limit)&offset=\(offset)", ttl: Self.listTTL), offset: offset)
    }

    /// Browse a raw API list path such as "discover/house/popular/" or "dj/cloudcasts/".
    func browse(path: String, offset: Int = 0, limit: Int = 20) async throws -> SourcePage<SourceItem> {
        let clean = path.trimmingCharacters(in: CharacterSet(charactersIn: "/"))
        guard !clean.isEmpty, !clean.contains("?"), !clean.contains("#") else {
            throw SourceError(reason: .notFound, message: "Invalid Mixcloud path")
        }
        return try MixcloudParser.parseList(try await rest("\(clean)/?limit=\(limit)&offset=\(offset)", ttl: Self.listTTL), offset: offset)
    }

    func user(_ userKey: String) async throws -> SourceItem {
        try MixcloudParser.parseObject(try await rest(userKey.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + "/", ttl: Self.detailTTL))
    }

    func details(_ key: String) async throws -> SourceItem {
        try await cloudcast(key, cachePrefix: "gql:", ttl: Self.detailTTL).item
    }

    func resolveStream(_ key: String) async throws -> ResolvedStream {
        // Stream URLs are signed: never serve them from the long-lived details cache.
        let c = try await cloudcast(key, cachePrefix: "gqls:", ttl: Self.streamTTL)
        if let failure = MixcloudParser.failure(for: c) { throw failure }
        return ResolvedStream(
            item: c.item, formats: c.formats,
            headers: ["User-Agent": sourceBrowserUserAgent, "Referer": "https://www.mixcloud.com/"],
            chunkSizeBytes: 5 * 1024 * 1024)
    }

    /// Radio after a mix: popular mixes of its first tags.
    func related(_ key: String, limit: Int = 20) async throws -> [SourceItem] {
        let item = try await details(key)
        var seen = Set<String>([Self.normalizeKey(key)])
        var out: [SourceItem] = []
        for tag in item.tags.prefix(2) {
            let slug = tag.lowercased().replacingOccurrences(of: "[^a-z0-9]+", with: "-", options: .regularExpression)
                .trimmingCharacters(in: CharacterSet(charactersIn: "-"))
            guard !slug.isEmpty, let page = try? await browse(.tagPopular(slug), limit: limit) else { continue }
            for i in page.items where seen.insert(i.key).inserted { out.append(i) }
            if out.count >= limit { break }
        }
        return Array(out.prefix(limit))
    }

    // MARK: networking

    private func cloudcast(_ key: String, cachePrefix: String, ttl: TimeInterval) async throws -> MixcloudParser.Cloudcast {
        let norm = Self.normalizeKey(key)
        let (user, slug) = try MixcloudParser.splitKey(norm)
        var comps = URLComponents(string: Self.graphQL)!
        comps.queryItems = [URLQueryItem(name: "query", value: MixcloudParser.cloudcastQuery(user: user, slug: slug))]
        let body = try await fetch(comps.url!, cacheKey: cachePrefix + norm, ttl: ttl)
        return try MixcloudParser.parseGraphQLCloudcast(body, key: norm)
    }

    private func rest(_ pathAndQuery: String, ttl: TimeInterval) async throws -> Data {
        guard let url = URL(string: Self.api + pathAndQuery) else { throw SourceError(reason: .notFound, message: "Mixcloud: bad path") }
        return try await fetch(url, cacheKey: pathAndQuery, ttl: ttl)
    }

    private func fetch(_ url: URL, cacheKey: String, ttl: TimeInterval) async throws -> Data {
        if let hit = cache.get(cacheKey) { return hit }
        let wait = cache.remainingBackOffSeconds
        if wait > 0 { throw SourceError(reason: .rateLimited, message: "Mixcloud: rate limit, wait \(wait)s", retryAfterSeconds: wait) }
        let r = try await http.get(url, headers: headers)
        try handleStatus(r)
        cache.put(cacheKey, r.body, ttl: ttl)
        return r.body
    }

    private func handleStatus(_ r: SourceHTTPResponse) throws {
        switch r.status {
        case 200...299: return
        case 403, 429:
            let text = String(data: r.body, encoding: .utf8) ?? ""
            let fromBody = text.range(of: #""retry_after"\s*:\s*(\d+)"#, options: .regularExpression)
                .flatMap { Int(text[$0].filter(\.isNumber)) }
            let retry = r.header("Retry-After").flatMap(Int.init) ?? fromBody
            if retry != nil || r.status == 429 {
                cache.backOff(seconds: retry ?? 60)
                throw SourceError(reason: .rateLimited, message: "Mixcloud: rate limit", retryAfterSeconds: retry ?? 60)
            }
            throw SourceError(reason: .restricted, message: "Mixcloud: HTTP \(r.status)")
        case 404: throw SourceError(reason: .notFound, message: "Mixcloud: not found")
        default: throw SourceError(reason: .extractionFailed, message: "Mixcloud: HTTP \(r.status)")
        }
    }

    /// "https://www.mixcloud.com/dj/mix/" or "dj/mix" -> "/dj/mix/".
    static func normalizeKey(_ keyOrURL: String) -> String {
        var path = keyOrURL
        if let r = path.range(of: "mixcloud.com") { path = String(path[r.upperBound...]) }
        if let q = path.firstIndex(of: "?") { path = String(path[..<q]) }
        return "/" + path.trimmingCharacters(in: CharacterSet(charactersIn: "/")) + "/"
    }
}
