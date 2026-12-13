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
    static let mixcloud = MixcloudSource()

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
        if mediaId.hasPrefix("soundcloud:") { return .soundcloud }
        return .youtube
    }

    /// Capabilities of the item behind `mediaId` (YouTube default).
    static func capabilities(of mediaId: String?, durationSeconds: Int? = nil) -> SourceCapabilities {
        var base: SourceCapabilities = source(of: mediaId) == .mixcloud ? .mixcloud : .youtube
        if base.hasLyrics, (durationSeconds ?? 0) > SourceCapabilities.lyricsMaxSeconds { base.hasLyrics = false }
        return base
    }
}

extension String {
    var isMixcloudMediaId: Bool { hasPrefix(ResonaSources.mixcloudPrefix) }
    /// True for ids that must never reach YouTube endpoints (player, next, lyrics by id …).
    var isOtherSourceMediaId: Bool { ResonaSources.source(of: self) != .youtube }
}
