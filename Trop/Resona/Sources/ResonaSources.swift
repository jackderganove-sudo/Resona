//
//  ResonaSources.swift
//  Resona
//
//  Round 17: media ids of other sources than YouTube Music. YouTube ids stay as
//  they are; other sources use "<source>:<key>", e.g. "mixcloud:/dj/mix-slug/".
//  Twin of ResonaSources.kt in Resona-Android.
//

import Foundation

enum ResonaSources {
    static let mixcloudPrefix = "mixcloud:"
    static let soundcloudPrefix = "soundcloud:"
    static let mixcloud = MixcloudSource()
    /// SoundCloud keeps the web app's client_id between starts (renewed when it expires).
    static let soundcloud = SoundCloudSource(store: UserDefaultsSourceStore())

    static func musicSource(for id: SourceID) -> MusicSource {
        id == .soundcloud ? soundcloud : mixcloud
    }

    static func mediaId(for item: SourceItem) -> String {
        item.source == .youtube ? item.key : "\(item.source.rawValue):\(item.key)"
    }

    static func key(of mediaId: String) -> String {
        guard let i = mediaId.firstIndex(of: ":") else { return mediaId }
        return String(mediaId[mediaId.index(after: i)...])
    }

    static func source(of mediaId: String?) -> SourceID {
        guard let mediaId else { return .youtube }
        if mediaId.hasPrefix(mixcloudPrefix) { return .mixcloud }
        if mediaId.hasPrefix(soundcloudPrefix) { return .soundcloud }
        return .youtube
    }

    /// Capabilities of the item behind `mediaId` (YouTube default).
    static func capabilities(of mediaId: String?, durationSeconds: Int? = nil) -> SourceCapabilities {
        var base: SourceCapabilities
        switch source(of: mediaId) {
        case .mixcloud: base = .mixcloud
        // Unknown SoundCloud track: no download until SoundCloud said it is allowed.
        case .soundcloud:
            base = mediaId.flatMap(SourceCapabilityCache.get)
                ?? .soundCloud(downloadable: false, durationSeconds: durationSeconds, previewOnly: false)
            // Downloads of free tracks follow in point 4c; until then no button at all.
            base.canDownload = false
        case .youtube: base = .youtube
        }
        if base.hasLyrics, (durationSeconds ?? 0) > SourceCapabilities.lyricsMaxSeconds { base.hasLyrics = false }
        return base
    }
}

/// Per-track capabilities learnt from SoundCloud (downloadable, Go+ preview), filled when
/// tracks are listed or played; download buttons and the preview hint read them.
enum SourceCapabilityCache {
    nonisolated(unsafe) private static var map: [String: SourceCapabilities] = [:]
    private static let lock = NSLock()
    static func remember(_ item: SourceItem) {
        lock.lock(); defer { lock.unlock() }
        map[ResonaSources.mediaId(for: item)] = item.capabilities
    }
    static func get(_ mediaId: String) -> SourceCapabilities? {
        lock.lock(); defer { lock.unlock() }
        return map[mediaId]
    }
}

extension String {
    var isMixcloudMediaId: Bool { hasPrefix(ResonaSources.mixcloudPrefix) }
    var isSoundCloudMediaId: Bool { hasPrefix(ResonaSources.soundcloudPrefix) }
    /// True for ids that must never reach YouTube endpoints (player, next, lyrics by id …).
    var isOtherSourceMediaId: Bool { ResonaSources.source(of: self) != .youtube }
}
