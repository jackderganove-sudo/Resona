//
//  DownloadsView.swift
//  Trop
//

import SwiftUI

struct DownloadsView: View {
    @Environment(SettingsStore.self) private var settings
    @ObservedObject private var downloadManager = DownloadManager.shared
    @State private var pendingRoute: DetailRoute?
    @State private var showMoreSheet = false
    // Round 13 download overview (like ArchiveTune 16.1).
    @State private var sizes: [String: Int64] = [:]
    @State private var tab: DownloadOverviewTab = .downloaded
    @AppStorage("resona.downloads.sortField") private var sortFieldRaw = DownloadSortField.date.rawValue
    @AppStorage("resona.downloads.sortAscending") private var sortAscending = false

    private var sortField: DownloadSortField { DownloadSortField(rawValue: sortFieldRaw) ?? .date }
    private var sortFieldBinding: Binding<DownloadSortField> {
        Binding(get: { sortField }, set: { sortFieldRaw = $0.rawValue })
    }
    private var tracks: [DownloadedTrackEntity] {
        DownloadOverview.sorted(downloadManager.tracks, sizes: sizes, field: sortField, ascending: sortAscending)
    }
    private var queue: DownloadOverview.Queue { downloadManager.queueOverview }
    private var totalBytes: Int64? {
        sizes.isEmpty && !downloadManager.tracks.isEmpty ? nil : sizes.values.reduce(0, +)
    }
    private var songs: [SongItem] { tracks.map { SongItem(entity: $0) } }
    private var activeDownloads: [(videoId: String, progress: Double)] {
        downloadManager.activeDownloads
    }

    var body: some View {
        Group {
            if !downloadManager.isLoaded {
                LoadingStateView("Loading downloads…")
                    .frame(maxWidth: .infinity, maxHeight: .infinity)
            } else if downloadManager.tracks.isEmpty && queue.isEmpty {
                emptyView
            } else {
                contentView
            }
        }
        .background(.m3Surface)
        .navigationTitle("Downloads")
        .navigationBarTitleDisplayMode(.inline)
        // The header already shows the big "Downloads" title — keep the
        // title for the back stack but don't repeat it in the bar.
        .toolbar {
            ToolbarItem(placement: .principal) { Color.clear.frame(width: 1, height: 1) }
        }
        .refreshable {
            await downloadManager.reload()
            sizes = await downloadManager.fileSizes()
        }
        .task {
            if !downloadManager.isLoaded {
                await downloadManager.reload()
            }
        }
        .task(id: downloadManager.tracks.count) {
            sizes = await downloadManager.fileSizes()
        }
        .detailRouteSheet(item: $pendingRoute)
    }

    private var emptyView: some View {
        ContentUnavailableView {
            Label("No Downloads Yet", systemImage: "arrow.down.circle")
        } description: {
            Text("Save songs for offline listening from the player menu, or enable auto-download when you like a track.")
        } actions: {
            NavigationLink {
                DownloadSettingsView()
            } label: {
                Text("Download Settings")
                    .font(.subheadline.weight(.semibold))
            }
            .buttonStyle(.m3Filled)
            .tint(settings.accentColor)
        }
        .miniPlayerTracksScroll()
    }

    private var contentView: some View {
        ScrollView {
            LazyVStack(spacing: 0) {
                header
                    .padding(.bottom, 8)

                DownloadOverviewBar(
                    trackCount: downloadManager.tracks.count,
                    totalBytes: totalBytes,
                    field: sortFieldBinding,
                    ascending: $sortAscending
                )
                .padding(.horizontal, 16)
                .padding(.bottom, 12)

                if !queue.isEmpty {
                    Picker("Downloads", selection: $tab) {
                        Text(String(format: String(localized: "Downloaded (%lld)"), Int64(downloadManager.tracks.count)))
                            .tag(DownloadOverviewTab.downloaded)
                        Text(String(format: String(localized: "In progress (%lld)"), Int64(queue.running + queue.waiting)))
                            .tag(DownloadOverviewTab.inProgress)
                    }
                    .pickerStyle(.segmented)
                    .padding(.horizontal, 16)
                    .padding(.bottom, 12)
                    .accessibilityIdentifier("downloads.tabs")
                }

                if !queue.isEmpty && (tab == .inProgress || downloadManager.tracks.isEmpty) {
                    DownloadQueueCard(queue: queue) {
                        downloadManager.cancel(videoIds: downloadManager.pendingDownloadIds)
                    }
                    .padding(.horizontal, 16)
                    .padding(.bottom, 12)
                    if !activeDownloads.isEmpty {
                        activeDownloadsSection
                    }
                } else if !songs.isEmpty {
                    songList
                }
            }
        }
        .scrollDisabled(!downloadManager.isLoaded)
        .listStyle(.plain)
        .scrollContentBackground(.hidden)
        .miniPlayerTracksScroll()
    }

    private var header: some View {
        PlaylistHeaderView(
            title: "Downloads",
            thumbnails: Array(tracks.prefix(4).compactMap(\.thumbnailUrl)),
            songCount: tracks.count,
            duration: tracks.reduce(0) { $0 + $1.duration },
            accentColor: settings.accentColor,
            onPlay: playAll,
            onShuffle: shufflePlay,
            onMore: { showMoreSheet = true }
        )
        .sheet(isPresented: $showMoreSheet) {
            DownloadsMoreSheet(songs: songs)
        }
    }

    private var activeDownloadsSection: some View {
        VStack(spacing: 0) {
            SectionLabel(title: "Downloading", systemImage: "arrow.down.circle")
                .padding(.horizontal, 16)
                .padding(.bottom, 8)
            ForEach(activeDownloads, id: \.videoId) { item in
                ActiveDownloadRow(videoId: item.videoId, progress: item.progress)
                    .padding(.horizontal, 16)
                    .padding(.vertical, 4)
            }
        }
        .padding(.bottom, 16)
    }

    private var songList: some View {
        VStack(spacing: 0) {
            ForEach(Array(songs.enumerated()), id: \.offset) { index, song in
                SongRowView(
                    song: song,
                    artSize: 48,
                    artRadius: 8,
                    onTap: { playSong(song) },
                    onNavigate: { pendingRoute = $0 }
                )
                .overlay(alignment: .trailing) {
                    if SmartDownloadStore.shared.isSmart(song.videoId) {
                        // Smart downloads are labelled (managed automatically).
                        Label("Smart", systemImage: "sparkles")
                            .labelStyle(.iconOnly)
                            .font(.system(size: 12, weight: .semibold))
                            .foregroundStyle(.m3Primary)
                            .padding(6)
                            .background(.m3PrimaryContainer, in: Circle())
                            .padding(.trailing, 56)
                            .accessibilityLabel(Text("Smart download"))
                    }
                }

            }
        }
    }

    private func playAll() {
        let songs = songs
        guard !songs.isEmpty else { return }
        NowPlaying.shared.setQueue(songs, startIndex: 0)
        NowPlaying.shared.update(with: songs[0])
        Task { await playLocal(songs[0]) }
    }

    private func shufflePlay() {
        let songs = songs.shuffled()
        guard !songs.isEmpty else { return }
        NowPlaying.shared.setQueue(songs, startIndex: 0)
        NowPlaying.shared.update(with: songs[0])
        Task { await playLocal(songs[0]) }
    }

    private func playSong(_ song: SongItem) {
        let songs = songs
        if let index = songs.firstIndex(where: { $0.videoId == song.videoId }) {
            NowPlaying.shared.setQueue(songs, startIndex: index)
        } else {
            NowPlaying.shared.setQueue([song], startIndex: 0)
        }
        NowPlaying.shared.update(with: song)
        Task { await playLocal(song) }
    }

    private func playLocal(_ song: SongItem) async {
        guard let localURL = await downloadManager.localURL(for: song.videoId) else { return }
        let artists = song.artists
        let displayArtist = artists.map(\.name).joined(separator: ", ")
        await PlayerController.shared.play(
            url: localURL.absoluteString,
            title: song.title,
            artist: displayArtist,
            videoId: song.videoId,
            duration: TimeInterval(song.duration),
            artists: artists
        )
        await MainActor.run {
            NowPlaying.shared.updateVideoAvailability()
        }
    }
}
