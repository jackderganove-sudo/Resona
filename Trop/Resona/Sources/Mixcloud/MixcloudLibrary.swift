//
//  MixcloudLibrary.swift
//  Resona
//
//  Round 17 point 3: Mixcloud items in Resona's queue / library (SongItem with a
//  "mixcloud:<key>" id) and radio after a mix (popular mixes of its tags, radio
//  without repeats). Twin of MixcloudQueue.kt.
//

import Foundation

extension SourceItem {
    /// Queue / library entry; artists carry "mixcloud:<user>" so the DJ link opens the mix page.
    func toSongItem() -> SongItem {
        SourceCapabilityCache.remember(self)
        return SongItem(
            videoId: ResonaSources.mediaId(for: self),
            title: title,
            artists: [YTArtist(name: subtitle ?? source.displayName,
                               id: ownerKey.map { "\(source.rawValue):" + $0.trimmingCharacters(in: CharacterSet(charactersIn: "/")) })],
            album: nil,
            albumId: nil,
            duration: durationSeconds ?? 0,
            thumbnailUrl: artworkURL?.absoluteString,
            isExplicit: false,
            playlistId: nil,
            likeStatus: nil
        )
    }
}

enum MixcloudRadio {
    /// Mixes / SoundCloud tracks for the radio after `mediaId`, recently played and blocked ones left out.
    static func songs(after mediaId: String, blocked: Set<String>, limit: Int = 20) async throws -> [SongItem] {
        let source = ResonaSources.musicSource(for: ResonaSources.source(of: mediaId))
        let related = try await source.related(ResonaSources.key(of: mediaId), limit: limit)
        let songs = related.map { $0.toSongItem() }
        return RadioNoRepeat.fresh(songs, id: \.videoId, blocked: blocked.union([mediaId]))
    }

    /// Plays one mix and fills the queue with its radio (same as playSingleWithRadio for YouTube).
    @MainActor
    static func play(_ item: SourceItem) {
        let song = item.toSongItem()
        NowPlaying.shared.setQueue([song], startIndex: 0)
        NowPlaying.shared.playCurrentSong(logContext: "Mixcloud play")
        Task { @MainActor in
            RadioNoRepeat.startSession(seed: song.videoId)
            guard let radio = try? await songs(after: song.videoId, blocked: RadioNoRepeat.blockedNow()),
                  !radio.isEmpty, NowPlaying.shared.videoId == song.videoId else { return }
            NowPlaying.shared.queueSongs = [song] + radio
            NowPlaying.shared.queueIndex = 0
        }
    }

    /// A DJ's mixes or a tag page as a plain list (no radio), starting at `index`.
    @MainActor
    static func play(_ items: [SourceItem], startIndex: Int) {
        let songs = items.filter { $0.kind == .mix || $0.kind == .track }.map { $0.toSongItem() }
        guard !songs.isEmpty else { return }
        NowPlaying.shared.setQueue(songs, startIndex: startIndex)
        NowPlaying.shared.playCurrentSong(logContext: "Mixcloud list")
    }
}
