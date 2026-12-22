//
//  DetailRoute.swift
//  Trop
//
//  Created by 686udjie on 03/07/2026.
//

import Foundation
import SwiftUI

/// Route destinations for detail view navigation.
/// Used with NavigationStack + NavigationPath to push detail screens.
enum DetailRoute: Hashable, Identifiable {
    var id: String {
        switch self {
        case .album(let browseId): return "album_\(browseId)"
        case .artist(let browseId): return "artist_\(browseId)"
        case .playlist(let playlistId): return "playlist_\(playlistId)"
        case .podcast(let browseId): return "podcast_\(browseId)"
        case .autoPlaylist(let route): return "autoPlaylist_\(String(describing: route))"
        case .history: return "history"
        case .settings: return "settings"
        case .downloads: return "downloads"
        case .genre(let title, _): return "genre_\(title)"
        case .stats: return "stats"
        case .localMusic: return "localMusic"
        case .losslessStatus: return "losslessStatus"
        case .spotifySaved: return "spotifySaved"
        }
    }

    case album(browseId: String)
    case artist(browseId: String)
    case playlist(playlistId: String)
    case podcast(browseId: String)
    case autoPlaylist(AutoPlaylistRoute)
    case history
    case settings
    case downloads
    /// Moods & genres category page (round 10: also reachable from Home).
    case genre(title: String, params: String?)
    /// Listening statistics and recap (round 10).
    case stats
    /// Imported audio files (round 10).
    case localMusic
    /// Which songs are imported as lossless files, which are missing.
    case losslessStatus
    /// Spotify "Liked Songs" played from YouTube Music (round 10).
    case spotifySaved
}

/// Shared view resolving a `DetailRoute` to its target destination view.
struct DetailRouteDestinationView: View {
    let route: DetailRoute
    @Environment(\.m3) private var m3

    var body: some View {
        destination
            .m3BackButton()
            .containerBackground(m3.surface, for: .navigation)
    }

    @ViewBuilder
    private var destination: some View {
        switch route {
        case .album(let browseId):
            AlbumDetailView(browseId: browseId)
        case .artist(let browseId):
            if browseId.hasPrefix(ResonaSources.mixcloudPrefix) || browseId.hasPrefix(ResonaSources.soundcloudPrefix) {
                // Round 17: the DJ of a Mixcloud mix / artist of a SoundCloud track.
                MixcloudPageView(page: MixcloudPageView.forArtistId(browseId), embedded: true)
            } else {
                ArtistDetailView(browseId: browseId)
            }
        case .playlist(let playlistId):
            PlaylistDetailView(playlistId: playlistId)
        case .podcast(let browseId):
            PodcastDetailView(browseId: browseId)
        case .autoPlaylist(let autoRoute):
            PlaylistDetailView(autoPlaylistRoute: autoRoute)
        case .history:
            HistoryScreenView()
        case .settings:
            SettingsView()
        case .downloads:
            DownloadsView()
        case .genre(let title, let params):
            MoodDetailView(mood: MoodItem(title: title, params: params))
        case .stats:
            StatsView()
        case .localMusic:
            LocalMusicView()
        case .losslessStatus:
            LosslessStatusView()
        case .spotifySaved:
            SpotifySavedTracksView()
        }
    }
}

enum AutoPlaylistRoute: Hashable {
    case likedSongs
    case topSongs(limit: Int)
    /// Automatic playlists from the local play history.
    case history(HistoryPlaylistKind)
}

/// Dispatches a tapped `YTItem` to playback or a pushed detail route.
/// Collapses the per-tab `handleItemTap`/`openItem` switches (Home/Search/Explore).
enum YTItemRouter {
    static func route(
        _ item: YTItem,
        playSong: (SongItem) -> Void,
        appendRoute: (DetailRoute) -> Void
    ) {
        switch item {
        case .song(let s):
            playSong(s)
        case .episode(let e):
            playSong(e.toSongItem())
        case .album(let a):
            appendRoute(.album(browseId: a.browseId))
        case .artist(let a):
            appendRoute(.artist(browseId: a.browseId))
        case .playlist(let p):
            appendRoute(.playlist(playlistId: p.id))
        case .podcast(let p):
            appendRoute(.podcast(browseId: p.browseId))
        }
    }
}

enum TopPeriod: String, CaseIterable, Hashable, Identifiable {
    case allTime = "All Time"
    case year = "Past Year"
    case month = "Past Month"
    case day = "Past 24 Hours"

    var id: String { rawValue }
    var displayName: String { rawValue }

    var dateFrom: Date {
        let now = Date()
        switch self {
        case .allTime: return Date.distantPast
        case .year: return Calendar.current.date(byAdding: .year, value: -1, to: now) ?? now
        case .month: return Calendar.current.date(byAdding: .month, value: -1, to: now) ?? now
        case .day: return Calendar.current.date(byAdding: .day, value: -1, to: now) ?? now
        }
    }
}
