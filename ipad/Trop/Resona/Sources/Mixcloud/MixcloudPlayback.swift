//
//  MixcloudPlayback.swift
//  Resona
//
//  Round 17 point 2: Mixcloud plays through Resona's own mpv pipeline (crossfade,
//  EQ/AutoEq, bass pulse, speaker choice, error log). The stream is resolved right
//  before playback, one mix at a time, nothing prefetched and nothing downloaded.
//  Twin of MixcloudPlayback.kt.
//

import Combine
import Foundation

@MainActor
final class MixcloudPlayback: ObservableObject {
    static let shared = MixcloudPlayback()

    struct Failure: Equatable {
        var mediaId: String
        var reason: SourceFailure
        var message: String
        var widgetFallback: Bool
    }

    /// Last failure; the player shows the message and offers the official widget.
    @Published private(set) var failure: Failure?
    /// Sections of mixes resolved in this session (tracklist in the player).
    @Published private(set) var sections: [String: [MixSection]] = [:]
    /// Mix details (web URL for the badge, tags for radio).
    private(set) var items: [String: SourceItem] = [:]

    func clearFailure() { failure = nil }

    /// Lock screen / Control Center lines for a mix: artist "DJ · via Mixcloud",
    /// album = the track playing now from the tracklist (else "via Mixcloud").
    /// SoundCloud: "Artist · via SoundCloud". nil for YouTube Music.
    func nowPlayingLines(mediaId: String?, artist: String, time: TimeInterval) -> (artist: String, album: String)? {
        guard let mediaId, mediaId.isOtherSourceMediaId else { return nil }
        let via = String(format: NSLocalizedString("via %@", comment: "Source badge"), ResonaSources.source(of: mediaId).displayName)
        let list = sections[mediaId] ?? []
        let album = list.index(at: time).map { list[$0].label } ?? via
        return (artist.isEmpty ? via : "\(artist) · \(via)", album)
    }

    /// Resolves the stream for `mediaId` ("mixcloud:/user/slug/") and returns the URL for mpv.
    func resolve(mediaId: String) async throws -> (url: String, item: SourceItem) {
        do {
            let stream = try await ResonaSources.mixcloud.resolveStream(ResonaSources.key(of: mediaId))
            sections[mediaId] = stream.item.sections
            items[mediaId] = stream.item
            // mpv: plain HTTP m4a first (seekable by range), HLS as second choice.
            guard let format = stream.formats.first(where: { $0.proto == .http })
                ?? stream.formats.first(where: { $0.proto == .hls }) else {
                throw SourceError(reason: .extractionFailed, message: "Mixcloud: no stream found")
            }
            if failure?.mediaId == mediaId { failure = nil }
            await PlaybackErrorLog.shared.record(PlaybackLogEntry(
                time: Date(), videoId: mediaId, client: "mixcloud", stage: .success, httpStatus: nil,
                message: "stream resolved (\(format.proto.rawValue))"))
            return (format.url.absoluteString, stream.item)
        } catch let e as SourceError {
            failure = Failure(mediaId: mediaId, reason: e.reason, message: Self.message(for: e.reason),
                              widgetFallback: e.widgetFallbackUseful || e.reason == .rateLimited)
            await PlaybackErrorLog.shared.record(PlaybackLogEntry(
                time: Date(), videoId: mediaId, client: "mixcloud", stage: .resolve, httpStatus: nil,
                message: "\(e.reason.rawValue): \(e.message)"))
            throw e
        }
    }

    nonisolated static func message(for reason: SourceFailure) -> String {
        switch reason {
        case .geoBlocked: return NSLocalizedString("This mix is not available in your country (Mixcloud licensing).", comment: "")
        case .repeatPlayLimit: return NSLocalizedString("Mixcloud play limit reached for this mix. Try again later.", comment: "")
        case .loginRequired: return NSLocalizedString("This mix is exclusive to Mixcloud subscribers.", comment: "")
        case .notFound: return NSLocalizedString("Mix not found on Mixcloud.", comment: "")
        case .rateLimited: return NSLocalizedString("Mixcloud is limiting requests. Try again in a moment.", comment: "")
        case .network: return NSLocalizedString("No connection to Mixcloud.", comment: "")
        default: return NSLocalizedString("Could not get the Mixcloud stream. You can play the mix in the Mixcloud player instead.", comment: "")
        }
    }
}
