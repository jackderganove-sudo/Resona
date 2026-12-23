//
//  SourceHTTP.swift
//  Resona
//
//  Round 17: HTTP seam + response cache with rate-limit back-off for the music sources.
//

import Foundation

struct SourceHTTPResponse: Sendable {
    var status: Int
    var body: Data
    var headers: [String: String]

    func header(_ name: String) -> String? {
        headers.first { $0.key.caseInsensitiveCompare(name) == .orderedSame }?.value
    }
}

protocol SourceHTTP: Sendable {
    func get(_ url: URL, headers: [String: String]) async throws -> SourceHTTPResponse
}

struct URLSessionSourceHTTP: SourceHTTP {
    var session: URLSession = .shared

    func get(_ url: URL, headers: [String: String]) async throws -> SourceHTTPResponse {
        var req = URLRequest(url: url, timeoutInterval: 30)
        headers.forEach { req.setValue($0.value, forHTTPHeaderField: $0.key) }
        do {
            let (data, resp) = try await session.data(for: req)
            let http = resp as? HTTPURLResponse
            var h: [String: String] = [:]
            http?.allHeaderFields.forEach { if let k = $0.key as? String { h[k] = "\($0.value)" } }
            return SourceHTTPResponse(status: http?.statusCode ?? 0, body: data, headers: h)
        } catch {
            throw SourceError(reason: .network, message: error.localizedDescription)
        }
    }
}

/// Mobile browser UA: each request looks like normal playback from a browser.
let sourceBrowserUserAgent =
    "Mozilla/5.0 (iPad; CPU OS 18_0 like Mac OS X) AppleWebKit/605.1.15 (KHTML, like Gecko) Version/18.0 Mobile/15E148 Safari/604.1"

/// In-memory response cache with per-entry lifetime, plus a back-off after rate limits.
final class SourceResponseCache: @unchecked Sendable {
    private struct Entry { var value: Data; var expires: Date }
    private var map: [String: Entry] = [:]
    private var blockedUntil: Date = .distantPast
    private let lock = NSLock()
    private let now: @Sendable () -> Date

    init(now: @escaping @Sendable () -> Date = { Date() }) { self.now = now }

    func get(_ key: String) -> Data? {
        lock.lock(); defer { lock.unlock() }
        guard let e = map[key] else { return nil }
        if e.expires < now() { map[key] = nil; return nil }
        return e.value
    }

    func put(_ key: String, _ value: Data, ttl: TimeInterval) {
        lock.lock(); defer { lock.unlock() }
        if map.count > 300 { let t = now(); map = map.filter { $0.value.expires >= t } }
        map[key] = Entry(value: value, expires: now().addingTimeInterval(ttl))
    }

    func backOff(seconds: Int) {
        lock.lock(); defer { lock.unlock() }
        blockedUntil = now().addingTimeInterval(TimeInterval(seconds))
    }

    var remainingBackOffSeconds: Int {
        lock.lock(); defer { lock.unlock() }
        return max(0, Int(blockedUntil.timeIntervalSince(now()).rounded(.up)))
    }
}
