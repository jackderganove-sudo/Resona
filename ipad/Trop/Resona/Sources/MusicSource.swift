//
//  MusicSource.swift
//  Resona
//
//  Round 17: common abstraction for every place Resona finds and plays music
//  (YouTube Music, Mixcloud, SoundCloud). Same model as the Kotlin module
//  `sources` in Resona-Android.
//

import Foundation

enum SourceID: String, Codable, CaseIterable, Sendable {
    case youtube, mixcloud, soundcloud

    var displayName: String {
        switch self {
        case .youtube: return "YouTube Music"
        case .mixcloud: return "Mixcloud"
        case .soundcloud: return "SoundCloud"
        }
    }

    init(key: String?) { self = SourceID(rawValue: key ?? "") ?? .youtube }
}

/// What the app may offer for an item. Buttons for missing capabilities are hidden, not disabled.
struct SourceCapabilities: Equatable, Codable, Sendable {
    var canDownload: Bool
    var hasLyrics: Bool
    var isMix: Bool
    var previewOnly: Bool = false

    static let youtube = SourceCapabilities(canDownload: true, hasLyrics: true, isMix: false)
    static let mixcloud = SourceCapabilities(canDownload: false, hasLyrics: false, isMix: true)
    static let soundcloud = SourceCapabilities(canDownload: false, hasLyrics: true, isMix: false)

    /// SoundCloud per track: downloads only when the artist allows them, lyrics like
    /// YouTube (off for sets over 20 min), Go+ tracks are 30-s previews.
    static func soundCloud(downloadable: Bool, durationSeconds: Int?, previewOnly: Bool) -> SourceCapabilities {
        let d = durationSeconds ?? 0
        // Emil 13.12.: all full tracks are offered, not only "downloadable" ones.
        return SourceCapabilities(canDownload: !previewOnly, hasLyrics: d <= lyricsMaxSeconds,
                                  isMix: d > lyricsMaxSeconds, previewOnly: previewOnly)
    }
    /// Long sets get no lyrics / AI sync even if the source normally has them.
    static let lyricsMaxSeconds = 20 * 60
}

enum SourceItemKind: String, Codable, Sendable { case track, mix, artist, playlist, album, tag }

/// One section of a mix (track or chapter) with its start time.
struct MixSection: Equatable, Codable, Sendable {
    var startSeconds: Int
    var artist: String?
    var title: String
    var isChapter: Bool = false

    var label: String {
        guard let artist, !artist.isEmpty else { return title }
        return "\(artist) – \(title)"
    }
}

extension Array where Element == MixSection {
    /// Index of the section playing at `position`, or nil before the first one.
    func index(at position: Double) -> Int? {
        var result: Int?
        for (i, s) in enumerated() {
            if Double(s.startSeconds) <= position { result = i } else { break }
        }
        return result
    }
}

struct SourceItem: Equatable, Codable, Sendable {
    var source: SourceID
    var kind: SourceItemKind
    /// Stable id within the source (Mixcloud: key like "/user/slug/").
    var key: String
    var title: String
    var subtitle: String?
    var ownerKey: String?
    var durationSeconds: Int?
    var artworkURL: URL?
    var webURL: URL?
    var tags: [String] = []
    var description: String?
    var playCount: Int?
    var createdAt: String?
    var sections: [MixSection] = []
    var capabilities: SourceCapabilities = .mixcloud
}

struct SourcePage<T: Sendable>: Sendable {
    var items: [T]
    var nextOffset: Int?
}

enum StreamProtocol: String, Codable, Sendable { case http, hls, dash }

struct StreamFormat: Equatable, Sendable {
    var url: URL
    var proto: StreamProtocol
    var mimeType: String?
    var bitrateKbps: Int?
    var isPreview: Bool = false
}

struct ResolvedStream: Sendable {
    var item: SourceItem
    /// Best first.
    var formats: [StreamFormat]
    /// Headers the player must send (User-Agent etc.).
    var headers: [String: String] = [:]
    /// Range requests above this size get throttled (Mixcloud: ~5 MB).
    var chunkSizeBytes: Int?
}

enum SourceFailure: String, Sendable {
    case notFound, geoBlocked, repeatPlayLimit, loginRequired, restricted, rateLimited, previewOnly, extractionFailed, network
}

struct SourceError: Error, LocalizedError, Sendable {
    var reason: SourceFailure
    var message: String
    var retryAfterSeconds: Int?

    var errorDescription: String? { message }
    /// True when the official embed player may still work (fallback).
    var widgetFallbackUseful: Bool { reason == .extractionFailed || reason == .network }
}

protocol MusicSource: Sendable {
    var id: SourceID { get }
    func search(_ query: String, kind: SourceItemKind, offset: Int, limit: Int) async throws -> SourcePage<SourceItem>
    /// Full details of one item (sections for mixes).
    func details(_ key: String) async throws -> SourceItem
    /// Stream URLs for exactly one item, resolved right before playback (no prefetching of lists).
    func resolveStream(_ key: String) async throws -> ResolvedStream
    /// Items for radio / autoplay after `key`.
    func related(_ key: String, limit: Int) async throws -> [SourceItem]
}

/// Persists a value between app starts (SoundCloud client_id).
protocol SourceKeyValueStore: Sendable {
    func get(_ key: String) -> String?
    func put(_ key: String, _ value: String?)
}

final class MemorySourceStore: SourceKeyValueStore, @unchecked Sendable {
    private var map: [String: String] = [:]
    private let lock = NSLock()
    func get(_ key: String) -> String? { lock.lock(); defer { lock.unlock() }; return map[key] }
    func put(_ key: String, _ value: String?) { lock.lock(); defer { lock.unlock() }; map[key] = value }
}

struct UserDefaultsSourceStore: SourceKeyValueStore {
    func get(_ key: String) -> String? { UserDefaults.standard.string(forKey: "resona.sources." + key) }
    func put(_ key: String, _ value: String?) { UserDefaults.standard.set(value, forKey: "resona.sources." + key) }
}
