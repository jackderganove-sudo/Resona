//
//  SoundCloudPlayback.swift
//  Resona
//
//  Round 17 point 4: SoundCloud tracks play through Resona's own mpv pipeline (crossfade,
//  EQ/AutoEq, bass pulse, speaker choice, error log). One track resolved right before
//  playback, nothing prefetched. Go+ tracks only play a 30-s preview: the player shows a
//  hint and "Search on YouTube Music". Twin of SoundCloudPlayback.kt.
//

import Combine
import Foundation

@MainActor
final class SoundCloudPlayback: ObservableObject {
    static let shared = SoundCloudPlayback()

    struct PreviewNotice: Equatable {
        var mediaId: String
        var query: String
    }

    @Published private(set) var preview: PreviewNotice?
    /// Track details (web URL for the badge).
    @Published private(set) var items: [String: SourceItem] = [:]

    func resolve(mediaId: String) async throws -> (url: String, item: SourceItem) {
        do {
            let stream = try await ResonaSources.soundcloud.resolveStream(ResonaSources.key(of: mediaId))
            guard let format = stream.formats.first else {
                throw SourceError(reason: .extractionFailed, message: "SoundCloud: no stream found")
            }
            SourceCapabilityCache.remember(stream.item)
            items[mediaId] = stream.item
            preview = stream.item.capabilities.previewOnly
                ? PreviewNotice(mediaId: mediaId, query: [stream.item.subtitle, stream.item.title].compactMap { $0 }.joined(separator: " "))
                : nil
            await PlaybackErrorLog.shared.record(PlaybackLogEntry(
                time: Date(), videoId: mediaId, client: "soundcloud", stage: .success, httpStatus: nil,
                message: "stream resolved (\(format.proto.rawValue)\(format.isPreview ? ", preview" : ""))"))
            return (format.url.absoluteString, stream.item)
        } catch let e as SourceError {
            await PlaybackErrorLog.shared.record(PlaybackLogEntry(
                time: Date(), videoId: mediaId, client: "soundcloud", stage: .resolve, httpStatus: nil,
                message: "\(e.reason.rawValue): \(e.message)"))
            throw SourceError(reason: e.reason, message: Self.message(for: e.reason), retryAfterSeconds: e.retryAfterSeconds)
        }
    }

    nonisolated static func message(for reason: SourceFailure) -> String {
        switch reason {
        case .geoBlocked: return NSLocalizedString("This track is not available in your country.", comment: "")
        case .notFound: return NSLocalizedString("Track not found on SoundCloud.", comment: "")
        case .rateLimited: return NSLocalizedString("SoundCloud is limiting requests. Try again in a moment.", comment: "")
        case .network: return NSLocalizedString("No connection to SoundCloud.", comment: "")
        case .restricted: return NSLocalizedString("This track can't be played outside SoundCloud (private or protected).", comment: "")
        default: return NSLocalizedString("Could not get the SoundCloud stream.", comment: "")
        }
    }
}
