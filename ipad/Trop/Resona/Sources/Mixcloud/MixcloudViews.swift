//
//  MixcloudViews.swift
//  Resona
//
//  Round 17 point 3: Mixcloud search tab, DJ / tag pages, home shelf "DJ mixes",
//  the player line (badge + current track of the mix) and the tracklist.
//  Same functions as MixcloudScreens.kt / MixcloudPlayerInfo.kt on Android.
//

import SwiftUI

@MainActor
@Observable
final class MixcloudListModel {
    private(set) var items: [SourceItem] = []
    private(set) var loading = false
    private(set) var error: String?
    private var nextOffset: Int? = 0
    private var requestId: String?
    private var request: ((Int) async throws -> SourcePage<SourceItem>)?

    func load(id: String, _ block: @escaping (Int) async throws -> SourcePage<SourceItem>) {
        guard id != requestId else { return }
        requestId = id
        request = block
        items = []
        nextOffset = 0
        error = nil
        loadMore()
    }

    func loadMore() {
        guard let offset = nextOffset, let block = request, !loading else { return }
        loading = true
        let id = requestId
        Task {
            do {
                let page = try await block(offset)
                guard id == requestId else { return }
                let known = Set(items.map(\.key))
                items += page.items.filter { !known.contains($0.key) }
                nextOffset = page.nextOffset
            } catch {
                self.error = error.localizedDescription
                nextOffset = nil
            }
            loading = false
        }
    }
}

struct MixcloudPage: Identifiable, Hashable {
    var path: String
    var title: String
    var id: String { path }
}

struct MixcloudSearchView: View {
    let query: String
    var source: SourceID = .mixcloud
    @State private var kind: SourceItemKind?
    @State private var model = MixcloudListModel()
    @State private var page: MixcloudPage?

    private var kinds: [SourceItemKind] {
        source == .soundcloud ? [.track, .artist, .playlist, .album] : [.mix, .artist, .tag]
    }

    var body: some View {
        let current = kind ?? kinds[0]
        VStack(alignment: .leading, spacing: 0) {
            FilterChipBar(
                items: kinds,
                id: \.self,
                title: { k in
                    switch k {
                    case .artist: return source == .soundcloud ? String(localized: "Artists") : String(localized: "DJs")
                    case .tag: return String(localized: "Tags")
                    case .track: return String(localized: "Tracks")
                    case .playlist: return String(localized: "Playlists")
                    case .album: return String(localized: "Albums")
                    case .mix: return String(localized: "Mixes")
                    }
                },
                isSelected: { $0 == current },
                onTap: { kind = $0 }
            )
            MixcloudItemList(model: model, title: query, playAsList: false, source: source) { page = $0 }
        }
        .task(id: "\(source.rawValue):\(current.rawValue):\(query)") {
            let k = current, q = query, src = source
            model.load(id: "search:\(src.rawValue):\(k.rawValue):\(q)") { offset in
                try await ResonaSources.musicSource(for: src).search(q, kind: k, offset: offset, limit: 20)
            }
        }
        .sheet(item: $page) { MixcloudPageView(page: $0).resonaGlassSheet() }
    }
}

/// A DJ's mixes or a tag page. As a sheet (own navigation + Close) or pushed
/// as a detail route (`embedded`, e.g. the DJ link of a mix in a menu or the library).
struct MixcloudPageView: View {
    let page: MixcloudPage
    var embedded = false
    @State private var model = MixcloudListModel()
    @State private var nested: MixcloudPage?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        Group {
            if embedded {
                list
            } else {
                NavigationStack {
                    list.toolbar {
                        ToolbarItem(placement: .cancellationAction) { Button(String(localized: "Close")) { dismiss() } }
                    }
                }
            }
        }
        .task(id: page.path) {
            let path = page.path
            model.load(id: path) { offset in
                try await Self.load(path: path, offset: offset)
            }
        }
        .sheet(item: $nested) { MixcloudPageView(page: $0).resonaGlassSheet() }
    }

    private var list: some View {
        MixcloudItemList(model: model, title: page.title, playAsList: true) { nested = $0 }
            .navigationTitle(page.title)
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .principal) {
                    HStack(spacing: 6) {
                        Text(page.title).font(.headline).lineLimit(1)
                        SourceBadgeView(page.path.hasPrefix("soundcloud-") ? .soundcloud : .mixcloud)
                    }
                }
            }
    }

    /// Detail route for an artist id "mixcloud:<user>" or "soundcloud:<user id>".
    static func forArtistId(_ id: String) -> MixcloudPage {
        if id.hasPrefix(ResonaSources.soundcloudPrefix) {
            let user = String(id.dropFirst(ResonaSources.soundcloudPrefix.count))
            return MixcloudPage(path: soundcloudUserPrefix + user, title: "SoundCloud")
        }
        let user = String(id.dropFirst(ResonaSources.mixcloudPrefix.count))
        return MixcloudPage(path: MixcloudList.userMixes(user).path, title: user)
    }

    /// SoundCloud pages travel as "soundcloud-user:<id>" / "soundcloud-playlist:<id>".
    static let soundcloudUserPrefix = "soundcloud-user:"
    static let soundcloudPlaylistPrefix = "soundcloud-playlist:"

    static func load(path: String, offset: Int) async throws -> SourcePage<SourceItem> {
        if path.hasPrefix(soundcloudUserPrefix) {
            return try await ResonaSources.soundcloud.userTracks(String(path.dropFirst(soundcloudUserPrefix.count)), offset: offset)
        }
        if path.hasPrefix(soundcloudPlaylistPrefix) {
            guard offset == 0 else { return SourcePage(items: [], nextOffset: nil) }
            let list = try await ResonaSources.soundcloud.playlist(String(path.dropFirst(soundcloudPlaylistPrefix.count)))
            return SourcePage(items: list.tracks, nextOffset: nil)
        }
        return try await ResonaSources.mixcloud.browse(path: path, offset: offset)
    }

    static func user(_ item: SourceItem) -> MixcloudPage {
        if item.source == .soundcloud { return MixcloudPage(path: soundcloudUserPrefix + item.key, title: item.title) }
        return MixcloudPage(path: MixcloudList.userMixes(item.key).path, title: item.title)
    }

    static func playlist(_ item: SourceItem) -> MixcloudPage {
        MixcloudPage(path: soundcloudPlaylistPrefix + item.key, title: item.title)
    }

    static func tag(_ item: SourceItem) -> MixcloudPage {
        let slug = item.key.split(separator: "/").last.map(String.init) ?? item.title
        return MixcloudPage(path: MixcloudList.tagPopular(slug).path, title: item.title)
    }
}

private struct MixcloudItemList: View {
    let model: MixcloudListModel
    let title: String
    let playAsList: Bool
    var source: SourceID = .mixcloud
    let open: (MixcloudPage) -> Void

    var body: some View {
        ScrollView {
            LazyVStack(alignment: .leading, spacing: 0) {
                ForEach(Array(model.items.enumerated()), id: \.element.key) { index, item in
                    MixcloudRow(item: item)
                        .contentShape(Rectangle())
                        .onTapGesture { tap(item) }
                        .onAppear { if index >= model.items.count - 4 { model.loadMore() } }
                }
                Group {
                    if model.loading {
                        ProgressView()
                    } else if let error = model.error {
                        VStack(spacing: 6) {
                            Text(error).font(.footnote).foregroundStyle(.secondary)
                            Button(String(localized: "Retry")) { model.loadMore() }
                        }
                    } else if model.items.isEmpty {
                        Text(String(format: NSLocalizedString("Nothing found on %@.", comment: "Source list empty"), source.displayName)).font(.footnote).foregroundStyle(.secondary)
                    }
                }
                .frame(maxWidth: .infinity)
                .padding(16)
            }
            .padding(.bottom, 96)
        }
    }

    private func tap(_ item: SourceItem) {
        switch item.kind {
        case .mix, .track:
            if playAsList {
                let playable = model.items.filter { $0.kind == .mix || $0.kind == .track }
                MixcloudRadio.play(playable, startIndex: playable.firstIndex(of: item) ?? 0)
            } else {
                MixcloudRadio.play(item)
            }
        case .artist: open(MixcloudPageView.user(item))
        case .tag: open(MixcloudPageView.tag(item))
        case .playlist, .album: open(MixcloudPageView.playlist(item))
        }
    }
}

private struct MixcloudRow: View {
    let item: SourceItem

    var body: some View {
        HStack(spacing: 12) {
            if item.kind != .tag {
                AsyncImage(url: item.artworkURL) { $0.resizable().scaledToFill() } placeholder: { Color.secondary.opacity(0.15) }
                    .frame(width: 56, height: 56)
                    .clipShape(item.kind == .artist ? AnyShape(Circle()) : AnyShape(RoundedRectangle(cornerRadius: 10, style: .continuous)))
            }
            VStack(alignment: .leading, spacing: 3) {
                Text(item.title).font(.body.weight(.semibold)).lineLimit(1)
                HStack(spacing: 6) {
                    SourceBadgeView(item.source)
                    if item.capabilities.previewOnly { SourcePreviewLabel() }
                    let sub = [item.subtitle, item.durationSeconds.map(Self.time)].compactMap { $0 }.joined(separator: " • ")
                    if !sub.isEmpty { Text(sub).font(.subheadline).foregroundStyle(.secondary).lineLimit(1) }
                }
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
    }

    static func time(_ seconds: Int) -> String {
        let h = seconds / 3600, m = (seconds % 3600) / 60, s = seconds % 60
        return h > 0 ? String(format: "%d:%02d:%02d", h, m, s) : String(format: "%d:%02d", m, s)
    }
}

/// Home "DJ mixes": popular mixes of a few tags (optional, setting).
struct MixcloudHomeShelf: View {
    @State private var items: [SourceItem] = []

    var body: some View {
        Group {
            if !items.isEmpty {
                VStack(alignment: .leading, spacing: 8) {
                    Text(String(localized: "DJ mixes")).font(.title3.weight(.bold)).padding(.horizontal, 16)
                    ScrollView(.horizontal, showsIndicators: false) {
                        LazyHStack(alignment: .top, spacing: 12) {
                            ForEach(items, id: \.key) { item in
                                VStack(alignment: .leading, spacing: 4) {
                                    AsyncImage(url: item.artworkURL) { $0.resizable().scaledToFill() } placeholder: { Color.secondary.opacity(0.15) }
                                        .frame(width: 150, height: 150)
                                        .clipShape(RoundedRectangle(cornerRadius: 12, style: .continuous))
                                    Text(item.title).font(.subheadline).lineLimit(1)
                                    HStack(spacing: 4) {
                                        SourceBadgeView(.mixcloud)
                                        Text(item.subtitle ?? "").font(.caption).foregroundStyle(.secondary).lineLimit(1)
                                    }
                                }
                                .frame(width: 150)
                                .contentShape(Rectangle())
                                .onTapGesture { MixcloudRadio.play(item) }
                            }
                        }
                        .padding(.horizontal, 16)
                    }
                }
            }
        }
        .task {
            guard items.isEmpty else { return }
            var batches: [[SourceItem]] = []
            for tag in ["house", "techno", "deep-house", "drum-and-bass"] {
                if let page = try? await ResonaSources.mixcloud.browse(.tagPopular(tag), limit: 6) { batches.append(page.items) }
            }
            items = Array(RadioNoRepeat.interleave(batches, id: \.key).prefix(16))
        }
    }
}

/// Player line under the artist for mixes: badge (opens the mix on mixcloud.com) and the
/// track playing now from the mix sections; tap opens the tracklist.
struct MixcloudNowPlayingLine: View {
    let mediaId: String
    @ObservedObject private var playback = MixcloudPlayback.shared
    @State private var showTracklist = false
    @Environment(\.openURL) private var openURL

    var body: some View {
        let sections = playback.sections[mediaId] ?? []
        let index = sections.index(at: NowPlaying.shared.currentTime)
        HStack(spacing: 6) {
            Button {
                openURL(URL(string: "https://www.mixcloud.com/" + ResonaSources.key(of: mediaId)
                    .trimmingCharacters(in: CharacterSet(charactersIn: "/")) + "/")!)
            } label: { SourceBadgeView(.mixcloud) }
                .buttonStyle(.plain)
            if let index {
                Button { showTracklist = true } label: {
                    Text(sections[index].label).font(.footnote).lineLimit(1)
                }
                .buttonStyle(.plain)
            } else if !sections.isEmpty {
                Button(String(localized: "Tracklist")) { showTracklist = true }
                    .font(.footnote)
                    .buttonStyle(.plain)
            }
        }
        .sheet(isPresented: $showTracklist) {
            MixcloudTracklistSheet(sections: sections, current: index)
                .presentationDetents([.medium, .large]).resonaGlassSheet()
        }
    }
}

private struct MixcloudTracklistSheet: View {
    let sections: [MixSection]
    let current: Int?
    @Environment(\.dismiss) private var dismiss

    var body: some View {
        NavigationStack {
            List(Array(sections.enumerated()), id: \.offset) { i, section in
                HStack(spacing: 12) {
                    Text(MixcloudRow.time(section.startSeconds))
                        .font(.caption.monospacedDigit())
                        .foregroundStyle(.secondary)
                    Text(section.label)
                        .font(i == current ? .body.weight(.bold) : .body)
                        .lineLimit(2)
                    Spacer(minLength: 0)
                    if !section.isChapter {
                        Button {
                            dismiss()
                            SourceSearchRequest.post(section.label.replacingOccurrences(of: " – ", with: " "))
                        } label: {
                            Image(systemName: "magnifyingglass")
                        }
                        .buttonStyle(.borderless)
                        .accessibilityLabel(Text("Search this track on YouTube Music"))
                    }
                }
                .contentShape(Rectangle())
                .onTapGesture {
                    PlayerController.shared.seek(to: TimeInterval(section.startSeconds))
                    dismiss()
                }
            }
            .navigationTitle(String(localized: "Tracklist"))
            .navigationBarTitleDisplayMode(.inline)
        }
    }
}

/// "Search this track on YouTube Music": the search tab picks it up.
enum SourceSearchRequest {
    static let notification = Notification.Name("ResonaSourceSearchRequest")
    static func post(_ query: String) {
        NotificationCenter.default.post(name: notification, object: nil, userInfo: ["query": query])
    }
}

/// "Preview" pill for SoundCloud Go+ tracks (30-s preview only).
struct SourcePreviewLabel: View {
    var body: some View {
        Text(String(localized: "Preview"))
            .font(.caption2.weight(.semibold))
            .padding(.horizontal, 6)
            .padding(.vertical, 1)
            .background(Capsule().fill(Color.orange.opacity(0.18)))
            .foregroundStyle(.orange)
    }
}

/// Player line for SoundCloud tracks: Cloudmark badge (opens the track on soundcloud.com)
/// and, for Go+ tracks, the preview hint with "Search on YouTube Music".
struct SoundCloudNowPlayingLine: View {
    let mediaId: String
    @ObservedObject private var playback = SoundCloudPlayback.shared
    @Environment(\.openURL) private var openURL

    var body: some View {
        let preview = playback.preview?.mediaId == mediaId ? playback.preview : nil
        VStack(alignment: .leading, spacing: 4) {
            HStack(spacing: 6) {
                Button {
                    if let url = playback.items[mediaId]?.webURL { openURL(url) }
                } label: { SourceBadgeView(.soundcloud) }
                    .buttonStyle(.plain)
                if preview != nil { SourcePreviewLabel() }
            }
            if let preview {
                HStack(spacing: 8) {
                    Text(String(localized: "Only a 30-second preview (SoundCloud Go+).")).font(.footnote).lineLimit(2)
                    Button(String(localized: "On YouTube Music")) { SourceSearchRequest.post(preview.query) }
                        .font(.footnote.weight(.semibold))
                        .buttonStyle(.plain)
                }
            }
        }
    }
}

/// Search tab "All": SoundCloud tracks and Mixcloud mixes after the YouTube Music
/// results, with badges; songs YouTube Music already has are left out.
struct OtherSourcesSection: View {
    let query: String
    let known: [SourceMerge.Known]
    @State private var items: [SourceItem] = []

    var body: some View {
        VStack(alignment: .leading, spacing: 0) {
            if !items.isEmpty {
                Text(String(localized: "More sources"))
                    .font(.title3.weight(.bold))
                    .padding(.horizontal, 16)
                    .padding(.top, 16)
                    .padding(.bottom, 4)
                ForEach(items, id: \.key) { item in
                    MixcloudRow(item: item)
                        .contentShape(Rectangle())
                        .onTapGesture { MixcloudRadio.play(item) }
                }
            }
        }
        .task(id: query) {
            items = []
            async let sc = try? ResonaSources.soundcloud.search(query, kind: .track, offset: 0, limit: 10).items
            async let mc = try? ResonaSources.mixcloud.search(query, kind: .mix, offset: 0, limit: 6).items
            let lists = [await sc ?? [], await mc ?? []]
            items = SourceMerge.mergeOthers(youtube: known, lists)
        }
    }
}
