//
//  SoundCloudDownload.swift
//  Resona
//
//  Round 17 point 4c: downloads of SoundCloud tracks the artist made downloadable.
//  SoundCloud's own download link needs a login (403 without), so the AAC stream is
//  saved: init segment + all media segments of the HLS playlist, one after another,
//  give a fragmented MP4 that AVFoundation / ffmpeg read as is (then tagged as .m4a).
//  Twin of SoundCloudDownload.kt.
//

import Foundation

enum SoundCloudDownload {
    /// Init segment (EXT-X-MAP) first, then the media segments, as absolute URLs.
    static func parsePlaylist(base: URL, text: String) -> [URL] {
        var out: [URL] = []
        for raw in text.split(whereSeparator: \.isNewline) {
            let line = raw.trimmingCharacters(in: .whitespaces)
            if line.hasPrefix("#EXT-X-MAP:") {
                if let r = line.range(of: #"URI="([^"]+)""#, options: .regularExpression) {
                    let uri = line[r].dropFirst(5).dropLast()
                    if let u = URL(string: String(uri), relativeTo: base)?.absoluteURL { out.append(u) }
                }
            } else if !line.isEmpty, !line.hasPrefix("#"), let u = URL(string: line, relativeTo: base)?.absoluteURL {
                out.append(u)
            }
        }
        return out
    }

    static func save(mediaId: String, to destination: URL, progress: @escaping @Sendable (Double) -> Void) async throws {
        let key = ResonaSources.key(of: mediaId)
        // Only tracks the artist made downloadable (asked fresh, not from the UI cache).
        guard try await ResonaSources.soundcloud.track(key).item.capabilities.canDownload else {
            throw SourceError(reason: .restricted, message: "SoundCloud: track not downloadable")
        }
        let stream = try await ResonaSources.soundcloud.resolveStream(key)
        guard let format = stream.formats.first(where: { $0.proto == .hls }) ?? stream.formats.first else {
            throw SourceError(reason: .extractionFailed, message: "SoundCloud: no stream")
        }
        func fetch(_ url: URL) async throws -> Data {
            var req = URLRequest(url: url, timeoutInterval: 60)
            stream.headers.forEach { req.setValue($0.value, forHTTPHeaderField: $0.key) }
            let (data, resp) = try await URLSession.shared.data(for: req)
            guard let http = resp as? HTTPURLResponse, (200...299).contains(http.statusCode) else {
                throw SourceError(reason: .network, message: "SoundCloud download: HTTP \((resp as? HTTPURLResponse)?.statusCode ?? 0)")
            }
            return data
        }
        let parts: [URL]
        if format.proto == .hls {
            let text = String(data: try await fetch(format.url), encoding: .utf8) ?? ""
            parts = parsePlaylist(base: format.url, text: text)
        } else {
            parts = [format.url]
        }
        guard !parts.isEmpty else { throw SourceError(reason: .extractionFailed, message: "SoundCloud: empty playlist") }
        FileManager.default.createFile(atPath: destination.path, contents: nil)
        let handle = try FileHandle(forWritingTo: destination)
        defer { try? handle.close() }
        for (i, part) in parts.enumerated() {
            try Task.checkCancellation()
            try handle.write(contentsOf: try await fetch(part))
            progress(Double(i + 1) / Double(parts.count))
        }
    }
}
