//
//  AIMixes.swift
//  Resona
//
//  AI mixes on the iPad (round 13, like Resona-Android's top mixes): the recent
//  listening history goes to the AI model (OpenRouter key and model from
//  Settings → Lyrics → AI translation), numbered instead of with ids. The answer
//  is read with AIMixResponseParser (JSON mode requested, code blocks, extra
//  text, cut-off answers and plain lists tolerated). Every song is resolved by
//  its number, id, title match or a YouTube Music search, and each mix becomes
//  a personal playlist. The previous AI mixes are replaced, other playlists are
//  never touched. Only counts and a hash of the answer reach the log.
//

import Foundation
import GRDB
import OSLog

enum AIMixGenerator {
    static let countLimit = 5
    static let songsPerMix = 50
    static let recommendationsPerMix = 15
    static let candidateLimit = 80
    static let maxTokens = 8192
    private static let log = Logger(subsystem: "dev.jackderganove.resona", category: "AIMixes")

    enum Failure: LocalizedError, Equatable {
        case notConfigured
        case noHistory
        case http(Int)
        case unreadable
        case noSongs

        var errorDescription: String? {
            switch self {
            case .notConfigured:
                return String(localized: "Set an OpenRouter API key in Settings → Lyrics → AI translation first.")
            case .noHistory:
                return String(localized: "Play a few songs first – the mixes are built from your recent listening.")
            case .http(let code):
                return String(format: String(localized: "OpenRouter answered with HTTP %d."), code)
            case .unreadable:
                return String(localized: "The AI answered, but no mix could be read from it. Try again or choose another model.")
            case .noSongs:
                return String(localized: "None of the AI's songs could be found on YouTube Music.")
            }
        }
    }

    struct Mix {
        var title: String
        var description: String
        var songs: [SongItem]
    }

    // MARK: Candidates

    /// Recently played songs, most recent first, without duplicates.
    static func candidates() async -> [SongItem] {
        let rows = (try? await DatabaseService.shared.fetchAll(
            SongEntity.self,
            sql: """
            SELECT song.* FROM song
            JOIN (SELECT song_id, MAX(timestamp) AS last FROM event GROUP BY song_id) e ON e.song_id = song.id
            WHERE song.title != '' AND song.is_episode = 0
            ORDER BY e.last DESC LIMIT ?
            """,
            arguments: [candidateLimit]
        )) ?? []
        return rows.map(SongItem.init(entity:))
    }

    // MARK: Request

    static func systemPrompt() -> String {
        """
        You are a music curator for Resona.
        The candidates are the user's recently played songs, numbered by "n" (1 = most recent).
        Infer genres, styles, eras and moods from artists, titles and albums, and build up to \(countLimit) personal mixes, each with a distinct identity. Some overlap between mixes is fine.
        For each mix pick fitting candidates by their number and recommend up to \(recommendationsPerMix) more songs by similar artists of the same genre that are not among the candidates. At most \(songsPerMix) songs per mix, no duplicates inside a mix. Quality over quantity.
        Answer with one compact JSON object and nothing else - no Markdown, no explanation:
        {"mixes":[{"title":"Late Night Vibes Mix","description":"one short sentence","songs":[3,1,7],"recommendations":[{"title":"Song Title","artist":"Artist Name"}]}]}
        Every title must contain the word "Mix".
        """
    }

    static func userPrompt(_ candidates: [SongItem]) -> String {
        let list: [[String: Any]] = candidates.enumerated().map { index, song in
            ["n": index + 1, "title": song.title, "artists": song.artists.map(\.name).joined(separator: ", "), "album": song.album ?? ""]
        }
        let payload: [String: Any] = ["maxMixes": countLimit, "maxSongsPerMix": songsPerMix, "candidates": list]
        let data = (try? JSONSerialization.data(withJSONObject: payload)) ?? Data()
        return String(decoding: data, as: UTF8.self)
    }

    /// The model's answer text. Asks for a JSON object; a model or endpoint that
    /// rejects JSON mode (HTTP 400 naming response_format) is asked again without it.
    static func requestAnswer(candidates: [SongItem], model: String, apiKey: String,
                              session: URLSession = .shared) async throws -> String {
        guard !apiKey.isEmpty, let url = URL(string: AILyricsTranslator.endpoint) else { throw Failure.notConfigured }
        for jsonMode in [true, false] {
            var body: [String: Any] = [
                "model": model.isEmpty ? AILyricsTranslator.defaultModel : model,
                "temperature": 0.35,
                "max_tokens": maxTokens,
                "messages": [
                    ["role": "system", "content": systemPrompt()],
                    ["role": "user", "content": userPrompt(candidates)]
                ]
            ]
            if jsonMode { body["response_format"] = ["type": "json_object"] }
            var request = URLRequest(url: url)
            request.httpMethod = "POST"
            // AI mixes with a thinking model took 65–80 s on Android (round 13).
            request.timeoutInterval = 180
            request.setValue("Bearer \(apiKey)", forHTTPHeaderField: "Authorization")
            request.setValue("application/json", forHTTPHeaderField: "Content-Type")
            request.setValue("https://github.com/jackderganove-sudo/Resona", forHTTPHeaderField: "HTTP-Referer")
            request.setValue("Resona", forHTTPHeaderField: "X-Title")
            request.httpBody = try JSONSerialization.data(withJSONObject: body)
            let (data, response) = try await session.data(for: request)
            let status = (response as? HTTPURLResponse)?.statusCode ?? 0
            if status == 400, jsonMode, String(decoding: data, as: UTF8.self).localizedCaseInsensitiveContains("response_format") {
                continue
            }
            guard (200...299).contains(status) else { throw Failure.http(status) }
            guard let content = AILyricsTranslator.messageContent(data), !content.isEmpty else { throw Failure.unreadable }
            return content
        }
        throw Failure.unreadable
    }

    // MARK: Resolve

    private static func normalized(_ text: String) -> String {
        text.lowercased().components(separatedBy: CharacterSet.alphanumerics.inverted).filter { !$0.isEmpty }.joined(separator: " ")
    }

    static func candidate(for track: ParsedMixTrack, in candidates: [SongItem]) -> SongItem? {
        if let n = track.candidateNumber, n >= 1, n <= candidates.count { return candidates[n - 1] }
        if let id = track.videoId { return candidates.first { $0.videoId == id } }
        guard let title = track.title.map(normalized), !title.isEmpty else { return nil }
        return candidates.first { song in
            let songTitle = normalized(song.title)
            let titleMatches = songTitle == title || (title.count > 3 && songTitle.contains(title)) || (songTitle.count > 3 && title.contains(songTitle))
            guard titleMatches else { return false }
            guard let artist = track.artist.map(normalized), !artist.isEmpty else { return true }
            return song.artists.contains { normalized($0.name).contains(artist) || artist.contains(normalized($0.name)) }
        }
    }

    static func resolve(_ parsed: [ParsedMix], candidates: [SongItem]) async -> [Mix] {
        var searches: [String: (title: String, artist: String)] = [:]
        for track in parsed.flatMap(\.tracks) where candidate(for: track, in: candidates) == nil {
            guard let title = track.title, !title.isEmpty else { continue }
            let artist = track.artist ?? ""
            searches["\(title)|\(artist)"] = (title, artist)
        }
        let found = await withTaskGroup(of: (String, SongItem?).self) { group -> [String: SongItem] in
            for (key, query) in searches {
                group.addTask { (key, await search(title: query.title, artist: query.artist)) }
            }
            var result: [String: SongItem] = [:]
            for await (key, song) in group { if let song { result[key] = song } }
            return result
        }
        return parsed.prefix(countLimit).compactMap { mix in
            var seen = Set<String>()
            let songs = mix.tracks.compactMap { track -> SongItem? in
                candidate(for: track, in: candidates) ?? track.title.flatMap { found["\($0)|\(track.artist ?? "")"] }
            }.filter { seen.insert($0.videoId).inserted }
            guard !songs.isEmpty else { return nil }
            return Mix(title: mixTitle(mix.title), description: String(mix.description.prefix(120)), songs: Array(songs.prefix(songsPerMix)))
        }
    }

    static func mixTitle(_ raw: String) -> String {
        let title = String(raw.components(separatedBy: .newlines).first ?? "").trimmingCharacters(in: .whitespaces).prefix(80)
        let base = title.isEmpty ? "Recent Listening Mix" : String(title)
        return base.localizedCaseInsensitiveContains("mix") ? base : base + " Mix"
    }

    private static func search(title: String, artist: String) async -> SongItem? {
        let query = "\(artist) \(title)".trimmingCharacters(in: .whitespaces)
        for params in [SpotifyMatcher.songsFilter, nil] as [String?] {
            guard let json = try? await InnerTubeClient.tropShared.search(query: query, params: params, client: .webRemix) else { continue }
            let songs = SearchParser.parseSearchResults(from: json).flatMap(\.items).compactMap { item -> SongItem? in
                if case .song(let song) = item { return song }
                return nil
            }
            let match = songs.first { song in
                song.title.localizedCaseInsensitiveContains(title)
                    && (artist.isEmpty || song.artists.contains { $0.name.localizedCaseInsensitiveContains(artist) })
            } ?? songs.first
            if let match { return match }
        }
        return nil
    }

    // MARK: Save

    private static let idsKey = "resona.aiMixes.playlistIds"

    /// Replaces the previous AI mixes with personal playlists of `mixes`.
    @discardableResult
    static func save(_ mixes: [Mix]) async throws -> [String] {
        let previous = UserDefaults.standard.stringArray(forKey: idsKey) ?? []
        let entries = mixes.map { mix in (id: "ai-mix-" + UUID().uuidString, mix: mix) }
        try await DatabaseService.shared.write { db in
            for id in previous {
                try db.execute(sql: "DELETE FROM playlist_song_map WHERE playlist_id = ?", arguments: [id])
                try db.execute(sql: "DELETE FROM playlist WHERE id = ?", arguments: [id])
            }
            let now = Date()
            for (offset, entry) in entries.enumerated() {
                let playlist = PlaylistEntity(
                    id: entry.id,
                    browseId: nil,
                    name: entry.mix.title,
                    thumbnailUrl: entry.mix.songs.first?.thumbnailUrl,
                    isEditable: true,
                    bookmarkedAt: now.addingTimeInterval(-Double(offset)),
                    remoteSongCount: entry.mix.songs.count
                )
                try playlist.insert(db)
                for (position, song) in entry.mix.songs.enumerated() {
                    let row = SongEntity(
                        id: song.videoId,
                        title: song.title,
                        artistName: song.artists.isEmpty ? nil : song.artists.map(\.name).joined(separator: ", "),
                        albumName: song.album,
                        duration: song.duration,
                        thumbnailUrl: song.thumbnailUrl ?? ArtworkURLs.fallback(for: song.videoId),
                        liked: false,
                        totalPlayTime: 0,
                        inLibrary: nil,
                        libraryAddToken: "",
                        libraryRemoveToken: "",
                        isEpisode: false,
                        isUploaded: false,
                        isVideo: song.isMusicVideo,
                        createDate: now,
                        modifyDate: now
                    )
                    try row.insert(db, onConflict: .ignore)
                    let map = PlaylistSongMap(id: nil, playlistId: entry.id, songId: song.videoId, position: position, setVideoId: nil)
                    try map.insert(db)
                }
            }
        }
        UserDefaults.standard.set(entries.map(\.id), forKey: idsKey)
        return entries.map(\.id)
    }

    // MARK: Whole run

    static func run(model: String, apiKey: String) async throws -> [Mix] {
        let candidates = await candidates()
        guard !candidates.isEmpty else { throw Failure.noHistory }
        let answer = try await requestAnswer(candidates: candidates, model: model, apiKey: apiKey)
        let parsed = AIMixResponseParser.parse(answer)
        log.info("answer: \(answer.count) chars, hash \(String(format: "%08x", UInt32(truncatingIfNeeded: answer.hashValue)), privacy: .public), \(parsed.count) mixes, \(parsed.reduce(0) { $0 + $1.tracks.count }) tracks")
        guard !parsed.isEmpty else { throw Failure.unreadable }
        let mixes = await resolve(parsed, candidates: candidates)
        guard !mixes.isEmpty else { throw Failure.noSongs }
        try await save(mixes)
        return mixes
    }
}

/// State for the "AI mixes" row in the library.
@MainActor
@Observable
final class AIMixStore {
    static let shared = AIMixStore()
    private(set) var isRunning = false
    private(set) var message: String?

    var isConfigured: Bool { LyricsAccountSecrets.shared.secret(.openRouter)?.isEmpty == false }

    func generate() async {
        guard !isRunning else { return }
        guard let key = LyricsAccountSecrets.shared.secret(.openRouter), !key.isEmpty else {
            message = AIMixGenerator.Failure.notConfigured.errorDescription
            return
        }
        isRunning = true
        message = nil
        defer { isRunning = false }
        do {
            let mixes = try await AIMixGenerator.run(model: SettingsStore.shared.openRouterModel, apiKey: key)
            let songs = mixes.reduce(0) { $0 + $1.songs.count }
            message = String(format: String(localized: "%d mixes with %d songs created – they are in your playlists."), mixes.count, songs)
        } catch let failure as AIMixGenerator.Failure {
            message = failure.errorDescription
        } catch is CancellationError {
            message = nil
        } catch {
            // Network errors only; never the model's answer.
            message = String(localized: "No connection to the AI provider.")
        }
    }
}
