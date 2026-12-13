//
//  SoundCloudSource.swift
//  Resona
//
//  Round 17 point 4: SoundCloud through the API of its own web app (api-v2), like
//  yt-dlp: the public client_id of the website is read from soundcloud.com, cached and
//  renewed when SoundCloud rejects it (401/403). Keys are numeric track / user /
//  playlist ids. Twin of SoundCloudSource.kt.
//

import Foundation

/// Serializes client_id lookups (one page load even when several requests need it).
private actor SoundCloudClientID {
    func get(store: SourceKeyValueStore, http: SourceHTTP, forceRefresh: Bool) async throws -> String {
        if !forceRefresh, let id = store.get(SoundCloudSource.storeKey) { return id }
        let page = try await http.get(URL(string: "https://soundcloud.com/")!, headers: ["User-Agent": sourceBrowserUserAgent])
        guard (200...299).contains(page.status) else { throw SourceError(reason: .network, message: "SoundCloud: HTTP \(page.status)") }
        let html = String(data: page.body, encoding: .utf8) ?? ""
        var found = SoundCloudParser.clientID(fromHTML: html)
        if found == nil {
            for src in SoundCloudParser.scriptURLs(html).prefix(8) {
                guard let url = URL(string: src), let js = try? await http.get(url, headers: ["User-Agent": sourceBrowserUserAgent]) else { continue }
                found = SoundCloudParser.clientID(fromScript: String(data: js.body, encoding: .utf8) ?? "")
                if found != nil { break }
            }
        }
        guard let id = found else { throw SourceError(reason: .extractionFailed, message: "SoundCloud: client_id not found") }
        store.put(SoundCloudSource.storeKey, id)
        return id
    }
}

struct SoundCloudSource: MusicSource {
    static let api = "https://api-v2.soundcloud.com/"
    static let storeKey = "soundcloud.client_id"
    static let listTTL: TimeInterval = 10 * 60
    static let detailTTL: TimeInterval = 6 * 60 * 60
    static let streamTTL: TimeInterval = 4 * 60

    var http: SourceHTTP = URLSessionSourceHTTP()
    var cache = SourceResponseCache()
    var store: SourceKeyValueStore = MemorySourceStore()
    private let clientIDBox = SoundCloudClientID()
    let id: SourceID = .soundcloud

    init(http: SourceHTTP = URLSessionSourceHTTP(), cache: SourceResponseCache = SourceResponseCache(),
         store: SourceKeyValueStore = MemorySourceStore()) {
        self.http = http
        self.cache = cache
        self.store = store
    }

    private var headers: [String: String] {
        ["User-Agent": sourceBrowserUserAgent, "Accept": "application/json",
         "Origin": "https://soundcloud.com", "Referer": "https://soundcloud.com/"]
    }

    func search(_ query: String, kind: SourceItemKind, offset: Int = 0, limit: Int = 20) async throws -> SourcePage<SourceItem> {
        let type: String
        switch kind {
        case .artist: type = "users"
        case .playlist: type = "playlists_without_albums"
        case .album: type = "albums"
        default: type = "tracks"
        }
        let q = query.trimmingCharacters(in: .whitespaces).addingPercentEncoding(withAllowedCharacters: .alphanumerics) ?? ""
        return try SoundCloudParser.parseCollection(try await api("search/\(type)?q=\(q)&limit=\(limit)&offset=\(offset)", ttl: Self.listTTL),
                                                    offset: offset, limit: limit)
    }

    func details(_ key: String) async throws -> SourceItem { try await track(key).item }

    func track(_ key: String, cachePrefix: String = "t:", ttl: TimeInterval = detailTTL) async throws -> SoundCloudParser.Track {
        try SoundCloudParser.parseTrack(try await api("tracks/\(try Self.numeric(key))", ttl: ttl, cachePrefix: cachePrefix))
    }

    func resolveStream(_ key: String) async throws -> ResolvedStream {
        // track_authorization and the signed URLs expire: short cache only.
        let t = try await track(key, cachePrefix: "ts:", ttl: Self.streamTTL)
        if let failure = SoundCloudParser.failure(for: t) { throw failure }
        var lastError: Error?
        for tc in SoundCloudParser.order(t.transcodings) {
            let auth = t.trackAuthorization.flatMap { $0.addingPercentEncoding(withAllowedCharacters: .alphanumerics) }
                .map { "&track_authorization=" + $0 } ?? ""
            do {
                let body = try await fetchWithClientID(tc.url, extraQuery: auth, cacheKey: "s:" + tc.url, ttl: Self.streamTTL)
                let format = StreamFormat(url: try SoundCloudParser.streamURL(body), proto: tc.proto, mimeType: tc.mimeType, isPreview: tc.isPreview)
                // One working URL is enough (nothing is prefetched).
                return ResolvedStream(item: t.item, formats: [format], headers: ["User-Agent": sourceBrowserUserAgent])
            } catch {
                lastError = error
            }
        }
        throw lastError ?? SourceError(reason: .extractionFailed, message: "SoundCloud: no stream")
    }

    /// Radio / autoplay: related tracks, Go+ previews left out.
    func related(_ key: String, limit: Int = 20) async throws -> [SourceItem] {
        try SoundCloudParser.parseCollection(try await api("tracks/\(try Self.numeric(key))/related?limit=\(limit)", ttl: Self.listTTL),
                                             offset: 0, limit: limit).items.filter { !$0.capabilities.previewOnly }
    }

    func user(_ userID: String) async throws -> SourceItem {
        try SoundCloudParser.parseObject(try await api("users/\(try Self.numeric(userID))", ttl: Self.detailTTL))
    }

    func userTracks(_ userID: String, offset: Int = 0, limit: Int = 20) async throws -> SourcePage<SourceItem> {
        try SoundCloudParser.parseCollection(try await api("users/\(try Self.numeric(userID))/tracks?limit=\(limit)&offset=\(offset)", ttl: Self.listTTL),
                                             offset: offset, limit: limit)
    }

    func userPlaylists(_ userID: String, offset: Int = 0, limit: Int = 20) async throws -> SourcePage<SourceItem> {
        try SoundCloudParser.parseCollection(try await api("users/\(try Self.numeric(userID))/playlists?limit=\(limit)&offset=\(offset)", ttl: Self.listTTL),
                                             offset: offset, limit: limit)
    }

    /// Playlist or album with all its tracks (stubs filled in batches of 50).
    func playlist(_ playlistID: String) async throws -> (info: SourceItem, tracks: [SourceItem]) {
        let body = try await api("playlists/\(try Self.numeric(playlistID))", ttl: Self.listTTL)
        let info = try SoundCloudParser.parseObject(body)
        let (full, missing) = try SoundCloudParser.playlistTracks(body)
        var byID = Dictionary(full.map { ($0.key, $0) }, uniquingKeysWith: { a, _ in a })
        var start = 0
        while start < missing.count {
            let chunk = missing[start..<min(start + 50, missing.count)]
            if let data = try? await api("tracks?ids=" + chunk.map(String.init).joined(separator: "%2C"), ttl: Self.listTTL) {
                SoundCloudParser.parseTrackArray(data).forEach { byID[$0.key] = $0 }
            }
            start += 50
        }
        return (info, try SoundCloudParser.playlistOrder(body).compactMap { byID[$0] })
    }

    /// Download link of the original file, only for tracks the artist made downloadable.
    func downloadURL(_ key: String) async throws -> URL {
        let t = try await track(key)
        guard t.item.capabilities.canDownload else { throw SourceError(reason: .restricted, message: "SoundCloud: not downloadable") }
        return try SoundCloudParser.downloadURL(
            try await fetchWithClientID(Self.api + "tracks/\(try Self.numeric(key))/download", extraQuery: "", cacheKey: "d:\(key)", ttl: Self.streamTTL))
    }

    // MARK: client_id + requests

    func clientID(forceRefresh: Bool = false) async throws -> String {
        try await clientIDBox.get(store: store, http: http, forceRefresh: forceRefresh)
    }

    private func api(_ pathAndQuery: String, ttl: TimeInterval, cachePrefix: String = "") async throws -> Data {
        try await fetchWithClientID(Self.api + pathAndQuery, extraQuery: "", cacheKey: cachePrefix + pathAndQuery, ttl: ttl)
    }

    private func fetchWithClientID(_ base: String, extraQuery: String, cacheKey: String, ttl: TimeInterval) async throws -> Data {
        if let hit = cache.get(cacheKey) { return hit }
        let wait = cache.remainingBackOffSeconds
        if wait > 0 { throw SourceError(reason: .rateLimited, message: "SoundCloud: rate limit, wait \(wait)s", retryAfterSeconds: wait) }
        let sep = base.contains("?") ? "&" : "?"
        func url(_ id: String) throws -> URL {
            guard let u = URL(string: base + sep + "client_id=" + id + extraQuery) else {
                throw SourceError(reason: .notFound, message: "SoundCloud: bad url")
            }
            return u
        }
        var r = try await http.get(try url(try await clientID()), headers: headers)
        let text = String(data: r.body, encoding: .utf8) ?? ""
        if r.status == 401 || (r.status == 403 && !text.localizedCaseInsensitiveContains("geo")) {
            // The web app rotated its client_id: read it again once.
            r = try await http.get(try url(try await clientID(forceRefresh: true)), headers: headers)
        }
        try handleStatus(r)
        cache.put(cacheKey, r.body, ttl: ttl)
        return r.body
    }

    private func handleStatus(_ r: SourceHTTPResponse) throws {
        switch r.status {
        case 200...299: return
        case 429:
            let retry = r.header("Retry-After").flatMap(Int.init) ?? 60
            cache.backOff(seconds: retry)
            throw SourceError(reason: .rateLimited, message: "SoundCloud: rate limit", retryAfterSeconds: retry)
        case 404: throw SourceError(reason: .notFound, message: "SoundCloud: not found")
        case 401, 403: throw SourceError(reason: .restricted, message: "SoundCloud: HTTP \(r.status)")
        default: throw SourceError(reason: .extractionFailed, message: "SoundCloud: HTTP \(r.status)")
        }
    }

    /// "soundcloud:123", "123" or "tracks:123" -> "123".
    static func numeric(_ key: String) throws -> String {
        let digits = String(key.trimmingCharacters(in: .whitespaces).reversed().prefix { $0.isNumber }.reversed())
        guard !digits.isEmpty else { throw SourceError(reason: .notFound, message: "SoundCloud: invalid id") }
        return digits
    }
}
