//
//  LosslessPlayback.swift
//  Resona
//
//  Plays the imported lossless file of a YouTube song wherever the song is started. Only
//  the audio is swapped: the queue item keeps its id, so likes, history, lyrics and
//  playlists stay with the song. Twin of LosslessFiles in Resona-Android; matching rules
//  in LosslessMatching.
//

import Foundation

@MainActor
@Observable
final class LosslessPlayback {
    static let shared = LosslessPlayback()

    /// File of the song started last, when it plays instead of the stream.
    private(set) var active: (videoId: String, url: URL)?

    @ObservationIgnored private var failed: Set<String> = []
    @ObservationIgnored private var indexed: (tracks: [LocalTrack], index: LosslessMatching.Index)?

    private init() {}

    func activeURL(_ videoId: String?) -> URL? {
        guard let active, active.videoId == videoId else { return nil }
        return active.url
    }

    /// Decides for a playback of `videoId` that starts now: the lossless file or nil.
    func begin(_ videoId: String) async -> URL? {
        let url = await fileURL(for: videoId)
        active = url.map { (videoId, $0) }
        return url
    }

    /// The file could not be played: use the stream until the app restarts. True if it was the file.
    func markFailed(_ videoId: String) -> Bool {
        guard activeURL(videoId) != nil else { return false }
        failed.insert(videoId)
        active = nil
        return true
    }

    /// Imported lossless file that belongs to a YouTube song.
    func fileURL(for videoId: String) async -> URL? {
        guard !videoId.isOtherSourceMediaId, !LocalMusicLibrary.isLocal(videoId), !failed.contains(videoId) else { return nil }
        let tracks = LocalMusicLibrary.shared.tracks
        guard !tracks.isEmpty else { return nil }
        var song = NowPlaying.shared.queueSongs.first { $0.videoId == videoId }
        if song == nil, let entity = try? await DatabaseService.shared.fetchOne(SongEntity.self, key: videoId) {
            song = SongItem(entity: entity)
            song?.isVideo = entity.isVideo
        }
        guard let song, !song.title.isEmpty else { return nil }
        let match = await index(tracks).match(.init(title: song.title, artists: song.artists.map(\.name),
                                                    durationSeconds: song.duration, isVideo: song.isMusicVideo))
        guard match.state == .lossless, let id = match.fileId else { return nil }
        return LocalMusicLibrary.fileURL(for: id)
    }

    private func index(_ tracks: [LocalTrack]) async -> LosslessMatching.Index {
        if let indexed, indexed.tracks == tracks { return indexed.index }
        let index = await Task.detached(priority: .userInitiated) {
            LosslessMatching.Index(tracks.map(LosslessStatusLoader.localFile))
        }.value
        indexed = (tracks, index)
        return index
    }
}
