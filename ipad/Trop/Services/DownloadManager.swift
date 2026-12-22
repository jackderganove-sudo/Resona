//
//  DownloadManager.swift
//  Trop
//
//  Created by 686udjie on 19/07/2026.
//

import AVFoundation
import Combine
import Foundation
import GRDB
import Network
import Nuke
import SwiftUI
import UIKit
import ffmpegkit

@MainActor
final class DownloadManager: ObservableObject {
    static let shared = DownloadManager()

    @Published private(set) var downloads: [String: DownloadState] = [:]
    /// Round 12: bytes so far / total while a song downloads ("12.3 of 58.0 MB · 21 %").
    struct ByteProgress: Equatable { var done: Int64; var total: Int64? }
    @Published fileprivate(set) var downloadBytes: [String: ByteProgress] = [:]
    @Published private(set) var tracks: [DownloadedTrackEntity] = []
    @Published private(set) var persistedDownloadCount = 0
    @Published private(set) var isLoaded = false

    enum DownloadState: Equatable {
        case notStarted
        /// Waiting in the download queue (Resona: playlist downloads).
        case queued
        case downloading(Double)
        case completed
        case failed(String)
    }

    private static let minimumAudioBytes = 8_192

    private let fileManager = FileManager.default
    private let pathMonitor = NWPathMonitor()
    private var currentPath: NWPath?
    private var isReloading = false
    private var cancelledDownloadIds: Set<String> = []
    private var lastReportedProgress: [String: Double] = [:]
    private var activeFFmpegSessions: [String: FFmpegSession] = [:]

    private var tracksById: [String: DownloadedTrackEntity] = [:]
    private var artworkRefreshes: Set<String> = []

    // Resona: bounded download queue so a playlist download doesn't start
    // dozens of stream resolutions and ffmpeg sessions at once.
    private var pendingQueue: [SongItem] = []
    private var activeWorkers = 0
    private let maxConcurrentDownloads = 2

    private var downloadsDir: URL {
        let base = fileManager.urls(for: .documentDirectory, in: .userDomainMask).first
            ?? fileManager.temporaryDirectory
        return base.appendingPathComponent("Downloads", isDirectory: true)
    }

    private init() {
        pathMonitor.pathUpdateHandler = { [weak self] path in
            Task { @MainActor [weak self] in
                self?.currentPath = path
            }
        }
        pathMonitor.start(queue: DispatchQueue(label: "com.trop.network"))

        NotificationCenter.default.addObserver(
            forName: UIApplication.willEnterForegroundNotification,
            object: nil,
            queue: .main
        ) { [weak self] _ in
            Task { @MainActor [weak self] in
                await self?.reload()
            }
        }

        Task { await reload() }
    }

    /// Songs queued by Smart Downloads (marked as smart once completed).
    var smartPending = Set<String>()

    var isOnWiFi: Bool {
        // Until the first path update arrives, don't block downloads.
        guard let currentPath else { return true }
        return currentPath.usesInterfaceType(.wifi) == true
            || currentPath.usesInterfaceType(.wiredEthernet) == true
    }

    // MARK: - Paths

    func fileURL(for song: SongItem) async -> URL {
        await displayDestinationURL(
            title: song.title,
            artist: song.artists.map(\.name).joined(separator: ", "),
            videoId: song.videoId
        )
    }

    func displayDestinationURL(title: String, artist: String, videoId: String) async -> URL {
        ensureDirectories()
        let rawStem = title.isEmpty ? videoId : (artist.isEmpty ? title : "\(artist) - \(title)")
        let stem = Self.sanitizeFileName(rawStem)
        return downloadsDir.appendingPathComponent("\(stem) [\(videoId)].m4a")
    }

    /// Strips characters illegal on filesystems, trims whitespace/dots and
    /// caps length for APFS's 255-byte limit.
    nonisolated static func sanitizeFileName(_ name: String) -> String {
        var stem = name.replacingOccurrences(of: "/", with: "-")
        let illegal = CharacterSet(charactersIn: ":\\?%*|\"<>").union(.controlCharacters)
        stem = stem.components(separatedBy: illegal).joined(separator: "-")
        stem = stem.trimmingCharacters(in: .whitespacesAndNewlines)
        while stem.utf8.count > 150 { stem = String(stem.dropLast()) }
        stem = stem.trimmingCharacters(in: .whitespacesAndNewlines.union(CharacterSet(charactersIn: ".")))
        return stem.isEmpty ? "Untitled" : stem
    }

    /// AAC transcode bitrate for the download quality preference.
    nonisolated static func transcodeBitrate(for quality: DownloadQuality) -> Int {
        switch quality {
        case .auto, .high: return 192_000
        case .standard: return 96_000
        }
    }

    @discardableResult
    func ensureDirectories() -> Bool {
        try? fileManager.createDirectory(at: downloadsDir, withIntermediateDirectories: true)
        return true
    }

    private func resolvedURL(for track: DownloadedTrackEntity) -> URL? {
        let stored = track.localPath
        let url: URL
        if stored.hasPrefix("/") {
            url = URL(fileURLWithPath: stored)
        } else {
            url = downloadsDir.appendingPathComponent(stored)
        }
        if fileManager.fileExists(atPath: url.path) { return url }

        let fileName = (stored as NSString).lastPathComponent
        if !fileName.isEmpty {
            let byName = downloadsDir.appendingPathComponent(fileName)
            if fileManager.fileExists(atPath: byName.path) { return byName }
        }

        return nil
    }

    private func storedPath(for url: URL) -> String {
        url.lastPathComponent
    }

    // MARK: - Reload / reconciliation

    /// Rebuilds the library from the database and the Downloads directory.
    /// Orphaned files are adopted, rows whose files vanished are dropped and
    /// stale absolute paths are rewritten relative to the current container.
    func reload() async {
        guard !isReloading else { return }
        isReloading = true
        defer { isReloading = false }

        ensureDirectories()
        let scanned = scanDownloadedFiles()

        var rebuilt: [String: DownloadedTrackEntity] = [:]
        let databaseTracks = await fetchAllFromDatabase()

        for track in databaseTracks {
            guard let url = resolvedURL(for: track) ?? scanned[track.id] else {
                _ = try? await DatabaseService.shared.delete(track)
                continue
            }
            var fixed = track
            fixed.localPath = storedPath(for: url)
            if fixed.localPath != track.localPath {
                try? await DatabaseService.shared.save(fixed)
            }
            rebuilt[fixed.id] = fixed
        }

        for (videoId, url) in scanned where rebuilt[videoId] == nil {
            let metadata = await songMetadata(for: videoId)
            let entity = DownloadedTrackEntity(
                id: videoId,
                title: metadata?.title ?? Self.displayTitle(from: url),
                artist: metadata?.artistName ?? "",
                duration: metadata?.duration ?? 0,
                thumbnailUrl: metadata?.thumbnailUrl,
                localPath: storedPath(for: url),
                downloadedAt: (try? url.resourceValues(forKeys: [.contentModificationDateKey])
                    .contentModificationDate) ?? Date()
            )
            _ = try? await DatabaseService.shared.insertOrReplace(entity)
            rebuilt[videoId] = entity
            Log.downloadManager.notice("Recovered orphaned download \(videoId) from \(url.lastPathComponent)")
        }

        apply(rebuilt)
        isLoaded = true
    }

    func reconcileDownloadedFiles() async {
        await reload()
    }

    private func apply(_ newTracks: [String: DownloadedTrackEntity]) {
        tracksById = newTracks
        let sorted = newTracks.values.sorted { $0.downloadedAt > $1.downloadedAt }
        if tracks != sorted { tracks = sorted }
        if persistedDownloadCount != newTracks.count { persistedDownloadCount = newTracks.count }
    }

    private func scanDownloadedFiles() -> [String: URL] {
        let keys: [URLResourceKey] = [.fileSizeKey, .contentModificationDateKey]
        guard let urls = try? fileManager.contentsOfDirectory(
            at: downloadsDir,
            includingPropertiesForKeys: keys,
            options: [.skipsHiddenFiles]
        ) else { return [:] }

        var found: [String: URL] = [:]
        var dates: [String: Date] = [:]

        for url in urls where url.pathExtension.lowercased() == "m4a" {
            let values = try? url.resourceValues(forKeys: Set(keys))
            guard (values?.fileSize ?? 0) >= Self.minimumAudioBytes else { continue }
            guard let videoId = Self.videoId(from: url.lastPathComponent) else { continue }
            let modified = values?.contentModificationDate ?? .distantPast
            if let existingDate = dates[videoId], existingDate >= modified { continue }
            found[videoId] = url
            dates[videoId] = modified
        }
        return found
    }

    /// Extracts the video id from `Artist - Title [<id>].m4a`.
    nonisolated static func videoId(from fileName: String) -> String? {
        let base = (fileName as NSString).deletingPathExtension
        guard let range = base.range(of: #"\[([A-Za-z0-9_-]{6,})\]$"#, options: .regularExpression) else {
            return nil
        }
        let bracketed = base[range]
        return bracketed.dropFirst().dropLast().description
    }

    nonisolated private static func displayTitle(from url: URL) -> String {
        var base = (url.lastPathComponent as NSString).deletingPathExtension
        if let range = base.range(of: #"\s*\[[A-Za-z0-9_-]{6,}\]$"#, options: .regularExpression) {
            base.removeSubrange(range)
        }
        return base.isEmpty ? url.lastPathComponent : base
    }

    private func songMetadata(for videoId: String) async -> SongEntity? {
        try? await DatabaseService.shared.fetchOne(SongEntity.self, key: videoId)
    }
}

// MARK: - Download

extension DownloadManager {

    func download(song: SongItem) async {
        let videoId = song.videoId
        // Round 17: Mixcloud mixes are streaming only (album / playlist downloads skip them).
        guard ResonaSources.capabilities(of: videoId).canDownload else { return }
        let isSmart = smartPending.remove(videoId) != nil
        if !isSmart { SmartDownloadStore.shared.unmark([videoId]) }
        defer {
            if isSmart, case .completed = downloads[videoId] { SmartDownloadStore.shared.mark(videoId) }
        }
        if case .downloading = downloads[videoId] {
            Log.downloadManager.debug("Download already in progress for \(videoId)")
            return
        }
        // Claim the slot before the first suspension point so a second call
        // for the same song can't slip past the check above.
        cancelledDownloadIds.remove(videoId)
        downloads[videoId] = .downloading(0.01)

        if let existing = await localURL(for: videoId),
           let size = try? existing.resourceValues(forKeys: [.fileSizeKey]).fileSize,
           size >= Self.minimumAudioBytes {
            downloads[videoId] = .completed
            if tracksById[videoId] == nil {
                await adoptExistingFile(at: existing, song: song)
            }
            return
        }

        var bgTask: UIBackgroundTaskIdentifier = .invalid
        bgTask = UIApplication.shared.beginBackgroundTask(withName: "trop-download-\(videoId)") {
            UIApplication.shared.endBackgroundTask(bgTask)
            bgTask = .invalid
        }
        defer {
            if bgTask != .invalid { UIApplication.shared.endBackgroundTask(bgTask) }
        }

        if cancelledDownloadIds.contains(videoId) {
            cancelledDownloadIds.remove(videoId)
            downloads[videoId] = .notStarted
            return
        }
        lastReportedProgress.removeValue(forKey: videoId)
        let credited = song.artists.map(\.name).joined(separator: ", ")
        // Embed a resolved uploader when the song has no credits, so offline
        // playback still shows an artist.
        let artist = credited.isEmpty ? (ArtistNameResolver.shared.cached(videoId) ?? "") : credited
        let downloadStart = CFAbsoluteTimeGetCurrent()
        Log.downloadManager.debug("Starting download: \(artist) - \(song.title) (\(videoId))")

        if SettingsStore.shared.wifiOnlyDownloads, !isOnWiFi {
            downloads[videoId] = .failed("Wi-Fi Only is enabled and you are not on Wi-Fi.")
            return
        }

        setProgress(0.02, for: videoId)

        let fileURL = await fileURL(for: song)
        do {
            if fileManager.fileExists(atPath: fileURL.path) {
                try? fileManager.removeItem(at: fileURL)
            }

            async let artworkData = prefetchArtwork(videoId: videoId, thumbnailUrl: song.thumbnailUrl)

            setProgress(0.05, for: videoId)
            let resolveStart = CFAbsoluteTimeGetCurrent()
            // Round 17 point 4c: full SoundCloud tracks (no Go+ previews) are saved from
            // their AAC stream (SoundCloud's own download link needs a login).
            let isSoundCloud = videoId.isSoundCloudMediaId
            let result: PlaybackResult? = isSoundCloud ? nil : try await PlaybackManager.shared.resolve(
                videoId: videoId,
                forDownload: true
            )
            if cancelledDownloadIds.contains(videoId) { throw CancellationError() }
            let resolveElapsed = CFAbsoluteTimeGetCurrent() - resolveStart
            let mimeType = result?.mimeType ?? "audio/mp4; codecs=mp4a.40.2"
            let isAACStream = mimeType.lowercased().contains("mp4a") || mimeType.lowercased().contains("aac")
            Log.downloadManager.debug("RESOLVE \(String(format: "%.1f", resolveElapsed))s codec=\(mimeType) isAAC=\(isAACStream)")

            let tempDownload = fileManager.temporaryDirectory
                .appendingPathComponent("\(UUID().uuidString).\(isAACStream ? "m4a" : "webm")")
            defer { try? fileManager.removeItem(at: tempDownload) }
            let dlStart = CFAbsoluteTimeGetCurrent()
            if isSoundCloud {
                try await SoundCloudDownload.save(mediaId: videoId, to: tempDownload) { [weak self] fraction in
                    Task { @MainActor in self?.setProgress(0.05 + 0.8 * fraction, for: videoId) }
                }
            } else {
                guard let result, let url = URL(string: result.streamUrl) else {
                    throw DownloadError.invalidStreamURL
                }
                try await downloadToFile(
                    from: url,
                    to: tempDownload,
                    videoId: videoId
                )
            }
            let dlElapsed = CFAbsoluteTimeGetCurrent() - dlStart
            let dlSize = (try? tempDownload.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
            Log.downloadManager.debug("DOWNLOAD \(String(format: "%.1f", dlElapsed))s \(dlSize / 1024)KB")

            let artwork = await artworkData

            ensureDirectories()
            setProgress(0.88, for: videoId)
            let ffmpegStart = CFAbsoluteTimeGetCurrent()
            if isAACStream {
                // AVFoundation can open AAC/MP4; validate before remux.
                let validateStart = CFAbsoluteTimeGetCurrent()
                try await validateDownloadedFile(at: tempDownload)
                Log.downloadManager.debug("VALIDATE \(String(format: "%.1f", CFAbsoluteTimeGetCurrent() - validateStart))s")

                Log.downloadManager.debug("FFMPEG remux (AAC passthrough)...")
                try await attachMetadata(
                    to: tempDownload,
                    title: song.title,
                    artist: artist,
                    artworkData: artwork,
                    videoId: videoId
                )
                try fileManager.moveItem(at: tempDownload, to: fileURL)
            } else {
                // WebM/Opus is not readable by AVFoundation — transcode first,
                // then validate the generated .m4a.
                Log.downloadManager.debug("FFMPEG transcode (Opus -> AAC)...")
                try await processAudio(
                    TranscodeRequest(
                        inputURL: tempDownload,
                        outputURL: fileURL,
                        title: song.title,
                        artist: artist,
                        artworkData: artwork
                    ),
                    videoId: videoId
                )
                let validateStart = CFAbsoluteTimeGetCurrent()
                do {
                    try await validateDownloadedFile(at: fileURL)
                } catch {
                    try? fileManager.removeItem(at: fileURL)
                    throw error
                }
                Log.downloadManager.debug("VALIDATE \(String(format: "%.1f", CFAbsoluteTimeGetCurrent() - validateStart))s")
            }
            Log.downloadManager.debug("FFMPEG \(String(format: "%.1f", CFAbsoluteTimeGetCurrent() - ffmpegStart))s")

            if cancelledDownloadIds.contains(videoId) {
                cancelledDownloadIds.remove(videoId)
                lastReportedProgress.removeValue(forKey: videoId)
                try? fileManager.removeItem(at: fileURL)
                downloads[videoId] = .notStarted
                return
            }

            let entity = DownloadedTrackEntity(
                id: videoId,
                title: song.title,
                artist: artist,
                duration: song.duration,
                thumbnailUrl: song.thumbnailUrl,
                localPath: storedPath(for: fileURL),
                downloadedAt: Date()
            )
            await register(entity)

            downloads[videoId] = .completed
            lastReportedProgress.removeValue(forKey: videoId)
            let totalElapsed = CFAbsoluteTimeGetCurrent() - downloadStart
            Log.downloadManager.debug("DONE \(String(format: "%.1f", totalElapsed))s total: \(artist) - \(song.title)")
        } catch is CancellationError {
            cancelledDownloadIds.remove(videoId)
            lastReportedProgress.removeValue(forKey: videoId)
            try? fileManager.removeItem(at: fileURL)
            downloads[videoId] = .notStarted
        } catch {
            if cancelledDownloadIds.contains(videoId) || (error as? URLError)?.code == .cancelled {
                cancelledDownloadIds.remove(videoId)
                lastReportedProgress.removeValue(forKey: videoId)
                try? fileManager.removeItem(at: fileURL)
                downloads[videoId] = .notStarted
                return
            }
            if downloads[videoId] != .completed {
                try? fileManager.removeItem(at: fileURL)
            }
            downloads[videoId] = .failed(userFacingDownloadError(error))
            lastReportedProgress.removeValue(forKey: videoId)
            Log.downloadManager.error("Failed download \(videoId): \(error.localizedDescription)")
        }
    }

    private func adoptExistingFile(at url: URL, song: SongItem) async {
        let entity = DownloadedTrackEntity(
            id: song.videoId,
            title: song.title,
            artist: song.artists.map(\.name).joined(separator: ", "),
            duration: song.duration,
            thumbnailUrl: song.thumbnailUrl,
            localPath: storedPath(for: url),
            downloadedAt: (try? url.resourceValues(forKeys: [.contentModificationDateKey])
                .contentModificationDate) ?? Date()
        )
        await register(entity)
    }

    private func register(_ entity: DownloadedTrackEntity) async {
        tracksById[entity.id] = entity
        apply(tracksById)
        do {
            try await DatabaseService.shared.insertOrReplace(entity)
        } catch {
            Log.downloadManager.error("Failed to persist download \(entity.id): \(error)")
        }
    }

    // MARK: - Validation & Errors

    private func validateDownloadedFile(at url: URL) async throws {
        let values = try url.resourceValues(forKeys: [.fileSizeKey])
        let size = values.fileSize ?? 0
        // Real audio streams are well above this; error/HTML bodies are not.
        guard size >= Self.minimumAudioBytes else {
            Log.downloadManager.error("Downloaded file too small (\(size) bytes) — likely a dead stream URL")
            throw DownloadError.invalidStreamURL
        }

        let asset = AVURLAsset(url: url)
        let audioTracks: [AVAssetTrack]
        do {
            audioTracks = try await asset.loadTracks(withMediaType: .audio)
        } catch {
            Log.downloadManager.error("Cannot open downloaded file as audio: \(error.localizedDescription)")
            throw DownloadError.invalidStreamURL
        }
        guard !audioTracks.isEmpty else {
            Log.downloadManager.error("Downloaded file has no audio track — rejecting as invalid stream")
            throw DownloadError.invalidStreamURL
        }
    }

    private func userFacingDownloadError(_ error: Error) -> String {
        if let urlError = error as? URLError {
            switch urlError.code {
            case .notConnectedToInternet, .networkConnectionLost:
                return "No internet connection."
            case .timedOut:
                return "The download timed out."
            default:
                break
            }
        }
        if let downloadError = error as? DownloadError {
            return downloadError.errorDescription ?? "Download failed. Try again."
        }
        let nsError = error as NSError
        if nsError.domain == AVFoundationErrorDomain {
            return "Could not process this track for offline playback. Try again."
        }
        return "Download failed. Try again."
    }

    // MARK: - State

    static func shouldRefreshPersistedLibrary(
        old: [String: DownloadState],
        new: [String: DownloadState]
    ) -> Bool {
        for (videoId, newState) in new {
            let oldState = old[videoId] ?? .notStarted
            if oldState == newState { continue }
            switch (oldState, newState) {
            case (.downloading, .completed), (.downloading, .failed),
                 (.completed, .notStarted), (.failed, .notStarted),
                 (.notStarted, .completed):
                return true
            default:
                continue
            }
        }
        for (videoId, oldState) in old where new[videoId] == nil {
            if case .completed = oldState { return true }
        }
        return false
    }

    private func cancelAllActiveDownloads() {
        for (videoId, state) in downloads {
            if case .downloading = state {
                cancelledDownloadIds.insert(videoId)
            }
        }
        for (videoId, session) in activeFFmpegSessions {
            cancelledDownloadIds.insert(videoId)
            session.cancel()
        }
        activeFFmpegSessions.removeAll()
    }

    private func setProgress(_ fraction: Double, for videoId: String) {
        let clamped = min(0.99, max(0, fraction))
        let last = lastReportedProgress[videoId] ?? -1
        guard clamped >= 0.99 || last < 0 || clamped - last >= 0.02 else { return }
        lastReportedProgress[videoId] = clamped
        downloads[videoId] = .downloading(clamped)
    }

    /// Cover in exactly the quality the player loads online (same candidate
    /// chain), embedded without downscaling. The list thumbnail used before
    /// was tiny, so downloaded songs looked pixelated.
    private func prefetchArtwork(videoId: String, thumbnailUrl: String?) async -> Data? {
        guard let image = await ArtworkURLs.loadBest(videoId: videoId, thumbnailUrl: thumbnailUrl) else { return nil }
        return await Task.detached(priority: .utility) {
            image.jpegData(compressionQuality: 0.95)
        }.value
    }

    /// True when the network is reachable (unknown counts as online).
    var isOnline: Bool {
        guard let currentPath else { return true }
        return currentPath.status == .satisfied
    }

    /// Re-embeds a sharp cover into an already downloaded file whose
    /// embedded artwork is low-res (downloads made before the fix).
    func refreshEmbeddedArtwork(videoId: String, thumbnailUrl: String?) {
        guard !artworkRefreshes.contains(videoId), case .completed = state(for: videoId) else { return }
        artworkRefreshes.insert(videoId)
        Task {
            defer { artworkRefreshes.remove(videoId) }
            guard let fileURL = await localURL(for: videoId),
                  let track = tracksById[videoId],
                  let data = await prefetchArtwork(videoId: videoId, thumbnailUrl: thumbnailUrl ?? track.thumbnailUrl) else { return }
            do {
                try await attachMetadata(to: fileURL, title: track.title, artist: track.artist, artworkData: data, videoId: nil)
                Log.downloadManager.debug("Re-embedded high-res artwork for \(videoId)")
            } catch {
                Log.downloadManager.error("Artwork refresh failed for \(videoId): \(error.localizedDescription)")
            }
        }
    }

    // MARK: - File Transfer (ffmpeg)

    /// Round 12: in 8 MB range blocks (ChunkedDownload) instead of one ffmpeg request –
    /// YouTube throttled that to about real time and long mixes broke off and started over.
    /// A refused block (403/410, expired link) gets a freshly resolved link at the same byte.
    private func downloadToFile(
        from url: URL,
        to destination: URL,
        videoId: String
    ) async throws {
        let stats = try await ChunkedDownload.run(
            url: url,
            to: destination,
            refresh: {
                let fresh = try await PlaybackManager.shared.resolve(videoId: videoId, forDownload: true)
                guard let next = URL(string: fresh.streamUrl) else { throw DownloadError.invalidStreamURL }
                return next
            },
            onRetry: { position, status in
                Task {
                    await PlaybackErrorLog.shared.record(PlaybackLogEntry(
                        time: Date(), videoId: videoId, client: "download", stage: .download, httpStatus: status,
                        message: String(format: "block at %.1f MB failed", Double(position) / 1_048_576)
                    ))
                }
            },
            progress: { [weak self] done, total in
                Task { @MainActor in
                    // Known total: real fraction; otherwise the old asymptotic bar.
                    let fraction = total.map { 0.05 + 0.80 * Double(done) / Double(max($0, 1)) }
                        ?? 0.05 + 0.80 * (1 - exp(-Double(done) / 5_000_000))
                    self?.setProgress(fraction, for: videoId)
                    self?.downloadBytes[videoId] = ByteProgress(done: done, total: total)
                }
            }
        )
        downloadBytes[videoId] = nil
        Log.downloadManager.info("DOWNLOAD \(videoId): \(String(format: "%.1f MB in %.1f s (%.0f KB/s)", Double(stats.bytes) / 1_048_576, stats.seconds, Double(stats.bytes) / 1024 / max(stats.seconds, 0.001))), \(stats.requests) requests, \(stats.retries) retries")
    }

    /// Runs FFmpeg off the main actor via the async API; optionally reports size stats.
    private func runFFmpeg(
        arguments: [String],
        videoId: String? = nil,
        onSize: ((Int64) -> Void)? = nil
    ) async throws {
        try await withCheckedThrowingContinuation { (continuation: CheckedContinuation<Void, Error>) in
            let lock = NSLock()
            var finished = false
            let finish: (Result<Void, Error>) -> Void = { result in
                lock.lock()
                defer { lock.unlock() }
                guard !finished else { return }
                finished = true
                continuation.resume(with: result)
            }

            let session = FFmpegKit.execute(
                withArgumentsAsync: arguments,
                withCompleteCallback: { [weak self] session in
                    if let videoId {
                        Task { @MainActor in
                            self?.activeFFmpegSessions.removeValue(forKey: videoId)
                        }
                    }
                    let rc = session?.getReturnCode()
                    if ReturnCode.isSuccess(rc) {
                        finish(.success(()))
                    } else if ReturnCode.isCancel(rc) {
                        finish(.failure(CancellationError()))
                    } else {
                        let output = session?.getOutput() ?? "unknown"
                        Log.downloadManager.debug("FFmpeg output: \(output)")
                        finish(.failure(NSError(
                            domain: "DownloadManager",
                            code: -1,
                            userInfo: [NSLocalizedDescriptionKey: "FFmpeg processing failed"]
                        )))
                    }
                },
                withLogCallback: nil,
                withStatisticsCallback: { statistics in
                    guard let statistics, let onSize else { return }
                    onSize(Int64(statistics.getSize()))
                }
            )

            if let videoId, let session {
                Task { @MainActor in
                    if self.cancelledDownloadIds.contains(videoId) {
                        session.cancel()
                    } else {
                        self.activeFFmpegSessions[videoId] = session
                    }
                }
            }
        }
    }

}

// MARK: - Queue (Resona)

extension DownloadManager {
    /// Queues songs for download (skips ones already downloaded, queued or
    /// in progress); at most `maxConcurrentDownloads` run at once.
    func enqueue(_ songs: [SongItem], smart: Bool = false) {
        if smart {
            smartPending.formUnion(songs.map(\.videoId))
        } else {
            // A manual download of a smart song makes it a manual one.
            SmartDownloadStore.shared.unmark(songs.map(\.videoId))
        }
        for song in songs {
            switch state(for: song.videoId) {
            case .completed, .queued, .downloading: continue
            case .notStarted, .failed: break
            }
            downloads[song.videoId] = .queued
            pendingQueue.append(song)
        }
        pumpQueue()
    }

    /// Cancels queued and running downloads for these songs.
    func cancel(videoIds: [String]) {
        let ids = Set(videoIds)
        pendingQueue.removeAll { ids.contains($0.videoId) }
        for id in ids {
            switch downloads[id] {
            case .queued:
                downloads[id] = .notStarted
            case .downloading:
                cancelledDownloadIds.insert(id)
                if let session = activeFFmpegSessions.removeValue(forKey: id) {
                    session.cancel()
                }
            default:
                break
            }
        }
    }

    /// Deletes the downloaded files of these songs.
    func delete(videoIds: [String]) async {
        cancel(videoIds: videoIds)
        for id in videoIds where isDownloaded(videoId: id) {
            await delete(videoId: id)
        }
    }

    private func pumpQueue() {
        while activeWorkers < maxConcurrentDownloads, !pendingQueue.isEmpty {
            let song = pendingQueue.removeFirst()
            guard case .queued = downloads[song.videoId] else { continue }
            activeWorkers += 1
            Task { @MainActor in
                await self.download(song: song)
                self.activeWorkers -= 1
                self.pumpQueue()
            }
        }
    }
}

// MARK: - Delete & queries

extension DownloadManager {
    func delete(videoId: String) async {
        cancelledDownloadIds.insert(videoId)
        if let session = activeFFmpegSessions.removeValue(forKey: videoId) {
            session.cancel()
        }
        lastReportedProgress.removeValue(forKey: videoId)
        downloads[videoId] = .notStarted
        tracksById.removeValue(forKey: videoId)

        if let entity = try? await DatabaseService.shared.fetchOne(DownloadedTrackEntity.self, key: videoId) {
            if let url = resolvedURL(for: entity) {
                try? fileManager.removeItem(at: url)
            }
            _ = try? await DatabaseService.shared.delete(entity)
        }
        // Also remove any orphaned file matching this id.
        if let scanned = scanDownloadedFiles()[videoId] {
            try? fileManager.removeItem(at: scanned)
        }

        apply(tracksById)
    }

    func deleteAll() async {
        pendingQueue.removeAll()
        cancelAllActiveDownloads()

        // Remove files directly so orphaned downloads are cleaned too.
        for url in scanDownloadedFiles().values {
            try? fileManager.removeItem(at: url)
        }
        let tracks = await fetchAllFromDatabase()
        for track in tracks {
            _ = try? await DatabaseService.shared.delete(track)
        }

        tracksById.removeAll()
        downloads.removeAll()
        // Keep cancelledDownloadIds so in-flight download(song:) ops still see cancel.
        lastReportedProgress.removeAll()
        apply([:])
    }

    // MARK: - Local URL Resolution

    func localURL(for videoId: String) async -> URL? {
        #if DEBUG
        if let url = TestMode.localOverride[videoId] { return url }
        #endif
        // Round 10: music imported from the Files app.
        if let url = LocalMusicLibrary.fileURL(for: videoId) { return url }
        if let track = tracksById[videoId], let url = resolvedURL(for: track) {
            repairStoredPathIfNeeded(track, url: url)
            return url
        }

        guard let entity = try? await DatabaseService.shared.fetchOne(
            DownloadedTrackEntity.self,
            key: videoId
        ) else {
            Log.downloadManager.debug("localURL: no DB entity for \(videoId)")
            return nil
        }

        guard let url = resolvedURL(for: entity) else {
            Log.downloadManager.debug("localURL: \(videoId) file not found (stored=\(entity.localPath))")
            return nil
        }

        var fixed = entity
        fixed.localPath = storedPath(for: url)
        tracksById[fixed.id] = fixed
        if fixed.localPath != entity.localPath {
            try? await DatabaseService.shared.save(fixed)
        }
        apply(tracksById)
        return url
    }

    private func repairStoredPathIfNeeded(_ track: DownloadedTrackEntity, url: URL) {
        let current = storedPath(for: url)
        guard track.localPath != current else { return }
        var fixed = track
        fixed.localPath = current
        tracksById[fixed.id] = fixed
        apply(tracksById)
        Task { try? await DatabaseService.shared.save(fixed) }
    }

    // MARK: - Query Helpers

    func isDownloaded(videoId: String) -> Bool {
        tracksById[videoId] != nil
    }

    func fetchAll() async -> [DownloadedTrackEntity] {
        Array(tracksById.values)
    }

    func fetchAllSorted() async -> [DownloadedTrackEntity] {
        tracks
    }

    private func fetchAllFromDatabase() async -> [DownloadedTrackEntity] {
        (try? await DatabaseService.shared.fetchAll(DownloadedTrackEntity.self)) ?? []
    }

    var activeDownloads: [(videoId: String, progress: Double)] {
        downloads.compactMap { videoId, state in
            if case .downloading(let progress) = state {
                return (videoId, progress)
            }
            return nil
        }
        .sorted { $0.progress > $1.progress }
    }

    /// File size of every downloaded song (round 13: download overview).
    func fileSizes() async -> [String: Int64] {
        var sizes: [String: Int64] = [:]
        for track in tracksById.values {
            guard let url = resolvedURL(for: track) else { continue }
            sizes[track.id] = Int64((try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0)
        }
        return sizes
    }

    /// Running, waiting and failed downloads for the overview card.
    var queueOverview: DownloadOverview.Queue {
        var running: [String: Double] = [:]
        var waiting = 0
        var failed = 0
        for (id, state) in downloads {
            switch state {
            case .downloading(let progress): running[id] = progress
            case .queued: waiting += 1
            case .failed: failed += 1
            case .notStarted, .completed: break
            }
        }
        var bytes: [String: (done: Int64, total: Int64?)] = [:]
        for (id, progress) in downloadBytes { bytes[id] = (progress.done, progress.total) }
        return DownloadOverview.queue(running: running, waiting: waiting, failed: failed, bytes: bytes)
    }

    /// Ids of everything queued or running (for "Cancel all").
    var pendingDownloadIds: [String] {
        downloads.compactMap { id, state in
            switch state {
            case .queued, .downloading: return id
            default: return nil
            }
        }
    }

    func totalStorageBytes() async -> Int64 {
        var total: Int64 = 0
        for track in tracksById.values {
            guard let url = resolvedURL(for: track) else { continue }
            let size = (try? url.resourceValues(forKeys: [.fileSizeKey]).fileSize) ?? 0
            total += Int64(size)
        }
        return total
    }

    func state(for videoId: String) -> DownloadState {
        if let state = downloads[videoId], state != .notStarted {
            return state
        }
        return tracksById[videoId] != nil ? .completed : .notStarted
    }

    private func ffmpegMetadataArgs(title: String, artist: String) -> [String] {
        ["-metadata", "title=\(title)", "-metadata", "artist=\(artist)"]
    }

    private func writeTempArtwork(_ data: Data?) throws -> URL? {
        guard let data else { return nil }
        let url = fileManager.temporaryDirectory.appendingPathComponent("\(UUID().uuidString).jpg")
        try data.write(to: url)
        return url
    }

    /// Uses ffmpeg to remux an existing AAC file with metadata (title/artist/artwork).
    /// `-c copy` avoids re-encoding — just copies the audio stream and injects metadata atoms.
    private func attachMetadata(
        to fileURL: URL,
        title: String,
        artist: String,
        artworkData: Data?,
        videoId: String?
    ) async throws {
        let tempOutput = fileManager.temporaryDirectory.appendingPathComponent("\(UUID().uuidString).m4a")
        let artworkURL = try writeTempArtwork(artworkData)
        defer {
            try? fileManager.removeItem(at: tempOutput)
            if let artworkURL {
                try? fileManager.removeItem(at: artworkURL)
            }
        }

        var args = ["-y", "-i", fileURL.path]
        if let artworkURL {
            args += [
                "-i", artworkURL.path,
                "-map", "0:a",
                "-map", "1",
                "-c:a", "copy",
                // Copy the JPEG as-is: re-encoding with ffmpeg's mjpeg
                // defaults (~200 kbit/s) visibly blurred the cover.
                "-c:v", "copy",
                "-disposition:v", "attached_pic"
            ]
        } else {
            args += ["-c", "copy"]
        }
        args += ffmpegMetadataArgs(title: title, artist: artist)
        args.append(tempOutput.path)

        try await runFFmpeg(arguments: args, videoId: videoId)
        try? fileManager.removeItem(at: fileURL)
        try fileManager.moveItem(at: tempOutput, to: fileURL)
    }

    /// Transcodes a non-AAC stream (Opus, etc.) to AAC with metadata using ffmpeg.
    private func processAudio(_ request: TranscodeRequest, videoId: String) async throws {
        let bitrate = Self.transcodeBitrate(for: SettingsStore.shared.downloadQuality)
        let tempOutput = fileManager.temporaryDirectory.appendingPathComponent("\(UUID().uuidString).m4a")
        let artworkURL = try writeTempArtwork(request.artworkData)
        defer {
            try? fileManager.removeItem(at: tempOutput)
            if let artworkURL {
                try? fileManager.removeItem(at: artworkURL)
            }
        }

        var args = ["-y", "-i", request.inputURL.path]
        if let artworkURL {
            args += [
                "-i", artworkURL.path,
                "-map", "0:a",
                "-map", "1",
                "-c:a", "aac",
                "-b:a", "\(bitrate)",
                "-c:v", "copy",
                "-disposition:v", "attached_pic"
            ]
        } else {
            args += ["-c:a", "aac", "-b:a", "\(bitrate)"]
        }
        args += ffmpegMetadataArgs(title: request.title, artist: request.artist)
        args.append(tempOutput.path)

        try await runFFmpeg(arguments: args, videoId: videoId)
        try? fileManager.removeItem(at: request.outputURL)
        try fileManager.moveItem(at: tempOutput, to: request.outputURL)
    }

    /// Lossless file → temporary AAC .m4a for the PS5 stick (the caller deletes it). No cover: the
    /// PS5 shows none for USB music.
    func compressedCopy(of url: URL, title: String, artist: String) async throws -> URL {
        let output = fileManager.temporaryDirectory.appendingPathComponent("\(UUID().uuidString).m4a")
        let args = ["-y", "-i", url.path, "-map", "0:a:0", "-c:a", "aac", "-b:a", "256000",
                    "-af", "aformat=sample_rates=44100|48000"]
            + ffmpegMetadataArgs(title: title, artist: artist) + [output.path]
        do {
            try await runFFmpeg(arguments: args)
        } catch {
            try? fileManager.removeItem(at: output)
            throw error
        }
        return output
    }

    private struct TranscodeRequest {
        let inputURL: URL
        let outputURL: URL
        let title: String
        let artist: String
        let artworkData: Data?
    }
}

enum DownloadError: Error, LocalizedError {
    case invalidStreamURL
    case transcodeFailed

    var errorDescription: String? {
        switch self {
        case .invalidStreamURL:
            return "The stream URL returned by the server was invalid"
        case .transcodeFailed:
            return "Could not convert this track for offline playback."
        }
    }
}

// MARK: - Environment

private struct DownloadManagerEnvironmentKey: EnvironmentKey {
    @MainActor static var defaultValue: DownloadManager { .shared }
}

extension EnvironmentValues {
    var downloadManager: DownloadManager {
        get { self[DownloadManagerEnvironmentKey.self] }
        set { self[DownloadManagerEnvironmentKey.self] = newValue }
    }
}
