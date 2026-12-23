//
//  ListenRules.swift
//  Resona
//
//  Round 18 point 1: what one play means for the history. Twin of ListenRules.kt
//  (Resona-Android :history), same constants and test cases.
//
//  • A play below the history threshold (30 s) is a skip and is kept in the table
//    `listen_skip`, so it never counts as a play in statistics.
//  • A play above the threshold is an event. It is marked "skipped" when it ended before
//    half of the song (at most 10 min for long mixes).
//  • The source comes from the media ID (soundcloud:…, mixcloud:…, local files);
//    everything else is YouTube Music.
//

import Foundation

enum ListenRules {
    static let skipCapMs: Int64 = 10 * 60 * 1000
    /// Plays shorter than this are not worth keeping at all (seeking, mis-taps).
    static let minRecordedMs: Int64 = 1_000

    static let sourceYouTube = "youtube"
    static let sourceSoundCloud = "soundcloud"
    static let sourceMixcloud = "mixcloud"
    static let sourceLocal = "local"

    /// True when a play that reached the history threshold still ended early.
    static func isSkipped(playedMs: Int64, durationMs: Int64?) -> Bool {
        guard let durationMs, durationMs > 0 else { return false }
        return playedMs < min(durationMs / 2, skipCapMs)
    }

    static func source(of mediaId: String, isLocal: Bool = false) -> String {
        if isLocal { return sourceLocal }
        if mediaId.hasPrefix("soundcloud:") { return sourceSoundCloud }
        if mediaId.hasPrefix("mixcloud:") { return sourceMixcloud }
        if mediaId.hasPrefix("local:") || mediaId.hasPrefix("local-") || mediaId.hasPrefix("content://") || mediaId.hasPrefix("file:") {
            return sourceLocal
        }
        return sourceYouTube
    }
}
