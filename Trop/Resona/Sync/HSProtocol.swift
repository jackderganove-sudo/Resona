//
//  HSProtocol.swift
//  Resona
//
//  Round 19 point 4: home network sync, Swift twin of the Kotlin module :sync in
//  Resona-Android (SyncModels.kt, SyncProtocol.kt, SyncMerge.kt, SyncEngine.kt, SyncNode.kt); prefix HS = home sync (avoids clashes with the YouTube library sync types). Same JSON,
//  same crypto (PBKDF2-HMAC-SHA256 → AES-256-GCM), same merge rules, same test vectors.
//  Resona Desktop (Linux) is the hub; the iPad is a client like the phone.
//

import Foundation
#if canImport(CryptoKit)
import CommonCrypto
import CryptoKit
#endif

// MARK: - Models (JSON identical to Kotlin: property names, nil fields left out)

struct HSDevice: Codable, Equatable, Sendable {
    var id: String
    var name: String
    var platform: String
    var `protocol`: Int = HSProtocol.version
    /// Port this device listens on (peers call back there); nil when it does not listen.
    var port: Int?

    init(id: String, name: String, platform: String, protocol proto: Int = HSProtocol.version, port: Int? = nil) {
        self.id = id
        self.name = name
        self.platform = platform
        self.protocol = proto
        self.port = port
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        platform = try c.decodeIfPresent(String.self, forKey: .platform) ?? ""
        self.protocol = try c.decodeIfPresent(Int.self, forKey: .protocol) ?? HSProtocol.version
        port = try c.decodeIfPresent(Int.self, forKey: .port)
    }
}

struct HSSong: Codable, Equatable, Sendable {
    var id: String
    var title: String
    var artists: String
    var album: String?
    var durationMs: Int64?
    var thumbnail: String?
    var source: String = "youtube"

    init(id: String, title: String, artists: String, album: String? = nil, durationMs: Int64? = nil,
         thumbnail: String? = nil, source: String = "youtube") {
        self.id = id
        self.title = title
        self.artists = artists
        self.album = album
        self.durationMs = durationMs
        self.thumbnail = thumbnail
        self.source = source
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        title = try c.decodeIfPresent(String.self, forKey: .title) ?? ""
        artists = try c.decodeIfPresent(String.self, forKey: .artists) ?? ""
        album = try c.decodeIfPresent(String.self, forKey: .album)
        durationMs = try c.decodeIfPresent(Int64.self, forKey: .durationMs)
        thumbnail = try c.decodeIfPresent(String.self, forKey: .thumbnail)
        source = try c.decodeIfPresent(String.self, forKey: .source) ?? "youtube"
    }
}

struct HSEvent: Codable, Equatable, Sendable {
    var uid: String
    var songId: String
    var timestamp: Int64
    var playedMs: Int64
    var durationMs: Int64?
    var skipped: Bool = false
    var source: String = "youtube"

    init(uid: String, songId: String, timestamp: Int64, playedMs: Int64, durationMs: Int64? = nil,
         skipped: Bool = false, source: String = "youtube") {
        self.uid = uid
        self.songId = songId
        self.timestamp = timestamp
        self.playedMs = playedMs
        self.durationMs = durationMs
        self.skipped = skipped
        self.source = source
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        uid = try c.decode(String.self, forKey: .uid)
        songId = try c.decode(String.self, forKey: .songId)
        timestamp = try c.decode(Int64.self, forKey: .timestamp)
        playedMs = try c.decode(Int64.self, forKey: .playedMs)
        durationMs = try c.decodeIfPresent(Int64.self, forKey: .durationMs)
        skipped = try c.decodeIfPresent(Bool.self, forKey: .skipped) ?? false
        source = try c.decodeIfPresent(String.self, forKey: .source) ?? "youtube"
    }
}

struct HSSkip: Codable, Equatable, Sendable {
    var uid: String
    var songId: String
    var timestamp: Int64
    var playedMs: Int64
    var durationMs: Int64?
    var source: String = "youtube"

    init(uid: String, songId: String, timestamp: Int64, playedMs: Int64, durationMs: Int64? = nil, source: String = "youtube") {
        self.uid = uid
        self.songId = songId
        self.timestamp = timestamp
        self.playedMs = playedMs
        self.durationMs = durationMs
        self.source = source
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        uid = try c.decode(String.self, forKey: .uid)
        songId = try c.decode(String.self, forKey: .songId)
        timestamp = try c.decode(Int64.self, forKey: .timestamp)
        playedMs = try c.decode(Int64.self, forKey: .playedMs)
        durationMs = try c.decodeIfPresent(Int64.self, forKey: .durationMs)
        source = try c.decodeIfPresent(String.self, forKey: .source) ?? "youtube"
    }
}

struct HSLike: Codable, Equatable, Hashable, Sendable {
    var songId: String
    var liked: Bool
    var changedAt: Int64
}

struct HSPlaylist: Codable, Equatable, Sendable {
    var id: String
    var name: String
    var songIds: [String]
    var changedAt: Int64
    var deleted: Bool = false

    init(id: String, name: String, songIds: [String], changedAt: Int64, deleted: Bool = false) {
        self.id = id
        self.name = name
        self.songIds = songIds
        self.changedAt = changedAt
        self.deleted = deleted
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        id = try c.decode(String.self, forKey: .id)
        name = try c.decodeIfPresent(String.self, forKey: .name) ?? ""
        songIds = try c.decodeIfPresent([String].self, forKey: .songIds) ?? []
        changedAt = try c.decode(Int64.self, forKey: .changedAt)
        deleted = try c.decodeIfPresent(Bool.self, forKey: .deleted) ?? false
    }
}

struct HSBundle: Codable, Equatable, Sendable {
    var songs: [HSSong] = []
    var events: [HSEvent] = []
    var skips: [HSSkip] = []
    var likes: [HSLike] = []
    var playlists: [HSPlaylist] = []

    init(songs: [HSSong] = [], events: [HSEvent] = [], skips: [HSSkip] = [], likes: [HSLike] = [], playlists: [HSPlaylist] = []) {
        self.songs = songs
        self.events = events
        self.skips = skips
        self.likes = likes
        self.playlists = playlists
    }

    init(from decoder: Decoder) throws {
        let c = try decoder.container(keyedBy: CodingKeys.self)
        songs = try c.decodeIfPresent([HSSong].self, forKey: .songs) ?? []
        events = try c.decodeIfPresent([HSEvent].self, forKey: .events) ?? []
        skips = try c.decodeIfPresent([HSSkip].self, forKey: .skips) ?? []
        likes = try c.decodeIfPresent([HSLike].self, forKey: .likes) ?? []
        playlists = try c.decodeIfPresent([HSPlaylist].self, forKey: .playlists) ?? []
    }
}

struct HSRequest: Codable, Equatable, Sendable {
    var device: HSDevice
    var since: Int64
    var bundle: HSBundle
}

struct HSCounts: Codable, Equatable, Sendable {
    var events = 0
    var skips = 0
    var likes = 0
    var playlists = 0
}

struct HSResponse: Codable, Equatable, Sendable {
    var device: HSDevice
    var cursor: Int64
    var bundle: HSBundle
    var applied: HSCounts
}

struct HSEnvelope: Codable, Equatable, Sendable {
    var v: Int = HSProtocol.version
    var device: String
    var time: Int64
    var nonce: String
    var data: String
}

enum HSProtocol {
    static let version = 1
    static let serviceType = "_resona-sync._tcp"
    static let defaultPort = 47_321
    static let pathSync = "/v1/sync"
    static let pathHello = "/v1/hello"
    static let pathInfo = "/v1/info"

    static func encode<T: Encodable>(_ value: T) throws -> Data {
        let e = JSONEncoder()
        e.outputFormatting = [.withoutEscapingSlashes]
        return try e.encode(value)
    }

    static func decode<T: Decodable>(_ type: T.Type, from data: Data) throws -> T {
        try JSONDecoder().decode(type, from: data)
    }
}

// MARK: - Pairing link and code

/// resona-sync://pair?h=<host>&p=<port>&d=<hub id>&n=<hub name>&c=<code> (QR code on the hub).
struct HSPairingLink: Equatable, Sendable {
    var host: String
    var port: Int
    var hubId: String
    var hubName: String
    var code: String

    static func parse(_ text: String) -> HSPairingLink? {
        guard let comps = URLComponents(string: text.trimmingCharacters(in: .whitespacesAndNewlines)),
              comps.scheme == "resona-sync", comps.host == "pair" else { return nil }
        var q: [String: String] = [:]
        for item in comps.queryItems ?? [] { q[item.name] = item.value ?? "" }
        guard let code = q["c"].flatMap(HSCode.normalize),
              let port = q["p"].flatMap(Int.init), (1...65_535).contains(port),
              let host = q["h"], !host.isEmpty,
              let id = q["d"], !id.isEmpty else { return nil }
        return HSPairingLink(host: host, port: port, hubId: id, hubName: q["n"] ?? "", code: code)
    }

    /// A full link, or "host[:port]" plus a typed code (the hub id is asked from /v1/info).
    static func parseInput(_ linkOrHost: String, code: String?) -> HSPairingLink? {
        if let link = parse(linkOrHost) { return link }
        let text = linkOrHost.trimmingCharacters(in: .whitespacesAndNewlines)
        guard let normalized = code.flatMap(HSCode.normalize) else { return nil }
        var host = text
        var port = HSProtocol.defaultPort
        if let idx = text.lastIndex(of: ":"), let p = Int(text[text.index(after: idx)...]) {
            host = String(text[..<idx])
            port = p
        }
        host = host.trimmingCharacters(in: CharacterSet(charactersIn: "[] "))
        guard !host.isEmpty else { return nil }
        return HSPairingLink(host: host, port: port, hubId: "", hubName: "", code: normalized)
    }
}

enum HSCode {
    static let alphabet = Array("0123456789ABCDEFGHJKMNPQRSTVWXYZ")
    static let length = 12

    /// Accepts lower case, spaces, dashes and the usual confusions (O→0, I/L→1).
    static func normalize(_ input: String) -> String? {
        let mapped = input.uppercased().compactMap { ch -> Character? in
            if ch.isWhitespace || ch == "-" { return nil }
            switch ch {
            case "O": return "0"
            case "I", "L": return "1"
            default: return ch
            }
        }
        guard mapped.count == length, mapped.allSatisfy({ alphabet.contains($0) }) else { return nil }
        return String(mapped)
    }
}

// MARK: - Crypto (CommonCrypto + CryptoKit; Apple platforms only)

#if canImport(CryptoKit)
enum HSIds {
    private static func sha(_ text: String) -> String {
        String(SHA256.hash(data: Data(text.utf8)).map { String(format: "%02x", $0) }.joined().prefix(32))
    }

    static func eventUid(songId: String, timestampMs: Int64, playedMs: Int64) -> String { sha("e|\(songId)|\(timestampMs)|\(playedMs)") }

    static func skipUid(songId: String, timestampMs: Int64, playedMs: Int64) -> String { sha("s|\(songId)|\(timestampMs)|\(playedMs)") }
}

enum HSCryptoError: Error { case keyDerivation, badEnvelope }

enum HSCrypto {
    static let iterations: UInt32 = 100_000

    static func deriveKey(code: String, hubDeviceId: String) throws -> Data {
        let password = Array(code.utf8).map { Int8(bitPattern: $0) }
        let salt = Array(("resona-sync/v1/" + hubDeviceId).utf8)
        var out = [UInt8](repeating: 0, count: 32)
        let status = CCKeyDerivationPBKDF(CCPBKDFAlgorithm(kCCPBKDF2), password, password.count, salt, salt.count,
                                          CCPseudoRandomAlgorithm(kCCPRFHmacAlgSHA256), iterations, &out, out.count)
        guard status == kCCSuccess else { throw HSCryptoError.keyDerivation }
        return Data(out)
    }

    private static func aad(device: String, time: Int64, path: String) -> Data {
        Data("resona-sync/v1|\(device)|\(time)|\(path)".utf8)
    }

    static func seal(key: Data, device: String, path: String, plaintext: Data,
                     time: Int64 = Int64(Date().timeIntervalSince1970 * 1000)) throws -> HSEnvelope {
        let nonce = AES.GCM.Nonce()
        let box = try AES.GCM.seal(plaintext, using: SymmetricKey(data: key), nonce: nonce,
                                   authenticating: aad(device: device, time: time, path: path))
        return HSEnvelope(device: device, time: time, nonce: Data(nonce).base64EncodedString(),
                            data: (box.ciphertext + box.tag).base64EncodedString())
    }

    /// Throws on a wrong key or a changed body/path/device/time (GCM tag mismatch).
    static func open(key: Data, path: String, envelope env: HSEnvelope) throws -> Data {
        guard let nonceData = Data(base64Encoded: env.nonce), let data = Data(base64Encoded: env.data), data.count >= 16 else {
            throw HSCryptoError.badEnvelope
        }
        let box = try AES.GCM.SealedBox(nonce: AES.GCM.Nonce(data: nonceData), ciphertext: data.prefix(data.count - 16),
                                        tag: data.suffix(16))
        return try AES.GCM.open(box, using: SymmetricKey(data: key), authenticating: aad(device: env.device, time: env.time, path: path))
    }
}
#endif

// MARK: - Merge rules (pure, identical to HSMerge.kt)

enum HSMerge {
    static func likeWins(remote: HSLike, local: HSLike?) -> Bool {
        guard let local else { return true }
        return remote.changedAt > local.changedAt || (remote.changedAt == local.changedAt && remote.liked && !local.liked)
    }

    /// Remote likes that win against the local state (to apply locally).
    static func winningLikes(local: [String: HSLike], remote: [HSLike]) -> [HSLike] {
        var best: [String: HSLike] = [:]
        var order: [String] = []
        for like in remote {
            if let b = best[like.songId] {
                if (like.changedAt, like.liked ? 1 : 0) > (b.changedAt, b.liked ? 1 : 0) { best[like.songId] = like }
            } else {
                best[like.songId] = like
                order.append(like.songId)
            }
        }
        return order.compactMap { best[$0] }.filter { likeWins(remote: $0, local: local[$0.songId]) && $0 != local[$0.songId] }
    }

    private static func tieKey(_ p: HSPlaylist) -> String {
        (p.deleted ? "1" : "0") + p.name + "\u{0}" + p.songIds.joined(separator: ",")
    }

    static func playlistWins(remote: HSPlaylist, local: HSPlaylist?) -> Bool {
        guard let local else { return true }
        // Kotlin compares strings by UTF-16 code units; do the same (remote key > local key).
        return remote.changedAt > local.changedAt ||
            (remote.changedAt == local.changedAt && remote != local &&
                Array(tieKey(local).utf16).lexicographicallyPrecedes(Array(tieKey(remote).utf16)))
    }

    static func winningPlaylists(local: [String: HSPlaylist], remote: [HSPlaylist]) -> [HSPlaylist] {
        remote.filter { playlistWins(remote: $0, local: local[$0.id]) }
    }

    /// Newly liked songs get their like time (or now); songs no longer liked get an "unliked" entry.
    static func trackLikes(stored: [String: HSLike], currentLiked: [String: Int64?], now: Int64) -> [String: HSLike] {
        var out = stored
        for (id, likedAt) in currentLiked {
            let s = stored[id]
            if s == nil || s?.liked == false {
                out[id] = HSLike(songId: id, liked: true, changedAt: max(likedAt ?? now, (s?.changedAt ?? 0) + 1))
            }
        }
        for (id, s) in stored where s.liked && currentLiked[id] == nil {
            out[id] = HSLike(songId: id, liked: false, changedAt: max(now, s.changedAt + 1))
        }
        return out
    }

    /// Same for playlists: content changed → changedAt = now; gone → tombstone.
    static func trackPlaylists(stored: [String: HSPlaylist], current: [(id: String, name: String, songIds: [String])], now: Int64) -> [String: HSPlaylist] {
        var out = stored
        var ids = Set<String>()
        for item in current {
            ids.insert(item.id)
            let s = stored[item.id]
            if s == nil || s!.deleted || s!.name != item.name || s!.songIds != item.songIds {
                out[item.id] = HSPlaylist(id: item.id, name: item.name, songIds: item.songIds, changedAt: max(now, (s?.changedAt ?? 0) + 1))
            }
        }
        for (id, s) in stored where !s.deleted && !ids.contains(id) {
            var t = s
            t.deleted = true
            t.changedAt = max(now, s.changedAt + 1)
            out[id] = t
        }
        return out
    }
}

// MARK: - Engine

/// What a platform provides to the sync engine (GRDB on the iPad). Called inside one write transaction.
protocol HSStore {
    var device: HSDevice { get }
    func refreshTracking(now: Int64) throws
    func likeStates() throws -> [String: HSLike]
    func playlistStates() throws -> [String: HSPlaylist]
    /// Local plays/skips recorded after `cursor` (local sequence), plus the new cursor.
    func changesSince(_ cursor: Int64) throws -> (HSBundle, Int64)
    func songs(_ ids: [String]) throws -> [HSSong]
    func addSongs(_ songs: [HSSong]) throws
    func addEvents(_ events: [HSEvent]) throws -> Int
    func addSkips(_ skips: [HSSkip]) throws -> Int
    func applyLikes(_ likes: [HSLike]) throws
    func applyPlaylists(_ playlists: [HSPlaylist]) throws
}

enum HSEngine {
    static func outgoing(_ store: HSStore, cursor: Int64) throws -> (HSBundle, Int64) {
        var (changes, newCursor) = try store.changesSince(cursor)
        newCursor = max(newCursor, cursor)
        let likes = Array(try store.likeStates().values).sorted { $0.songId < $1.songId }
        let playlists = Array(try store.playlistStates().values).sorted { $0.id < $1.id }
        var ids: [String] = []
        var seen = Set<String>()
        func add(_ id: String) { if seen.insert(id).inserted { ids.append(id) } }
        changes.events.forEach { add($0.songId) }
        changes.skips.forEach { add($0.songId) }
        likes.filter(\.liked).forEach { add($0.songId) }
        playlists.filter { !$0.deleted }.forEach { $0.songIds.forEach(add) }
        changes.songs = try store.songs(ids)
        changes.likes = likes
        changes.playlists = playlists
        return (changes, max(newCursor, 0))
    }

    /// Server side of one round: apply what the caller sent, answer with our changes since `request.since`.
    static func handle(_ store: HSStore, request: HSRequest, device: HSDevice, now: Int64) throws -> HSResponse {
        try store.refreshTracking(now: now)
        let applied = try apply(store, bundle: request.bundle)
        let (out, cursor) = try outgoing(store, cursor: request.since)
        return HSResponse(device: device, cursor: cursor, bundle: out, applied: applied)
    }

    static func apply(_ store: HSStore, bundle: HSBundle) throws -> HSCounts {
        try store.addSongs(bundle.songs)
        let events = try store.addEvents(bundle.events)
        let skips = try store.addSkips(bundle.skips)
        let likes = HSMerge.winningLikes(local: try store.likeStates(), remote: bundle.likes)
        try store.applyLikes(likes)
        let playlists = HSMerge.winningPlaylists(local: try store.playlistStates(), remote: bundle.playlists)
        try store.applyPlaylists(playlists)
        return HSCounts(events: events, skips: skips, likes: likes.count, playlists: playlists.count)
    }
}
