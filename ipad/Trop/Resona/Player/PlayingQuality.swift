//
//  PlayingQuality.swift
//  Resona
//
//  Glowing "Lossless" (or codec and bitrate) of the song playing now, between the
//  times under the progress bar. Twin of resona/lossless/PlayingQuality in Resona-Android.
//

import SwiftUI

@MainActor
enum PlayingQuality {
    static let lossless = "Lossless"
    private static let lossyMp4Codecs = ["mp4a", "ec-3", "ac-3", "opus"]

    /// "Lossless", otherwise "Opus · 149 kbps"; nil when nothing is known about the stream
    /// yet. `bitrate` in bit/s, 0 = unknown (imported files).
    static func label(mime: String, codecs: String?, bitrate: Int, sizeBytes: Int64, durationSeconds: Int) -> String? {
        let codec = (codecs ?? "").trimmingCharacters(in: .whitespaces).lowercased()
        if codec.hasPrefix("flac") || codec.hasPrefix("alac") { return lossless }
        if !lossyMp4Codecs.contains(where: codec.hasPrefix),
           LosslessMatching.isLossless(format: mime, sizeBytes: sizeBytes, durationSeconds: durationSeconds) { return lossless }
        let container = StreamInfoLine.container(from: mime)
        let name: String
        if let known = StreamInfoLine.codecName(codecs: codecs, mime: mime) {
            name = known
        } else {
            switch container {
            case "MPEG", "MP3": name = "MP3"
            case "MP4", "M4A", "X-M4A", "AAC", "MP4A-LATM", "AAC-ADTS": name = "AAC"
            default: name = container
            }
        }
        var kbps = bitrate / 1000
        if bitrate <= 0, durationSeconds > 0 { kbps = Int(sizeBytes * 8 / Int64(durationSeconds) / 1000) }
        let label = [name, kbps > 0 ? "\(kbps) kbps" : ""].filter { !$0.isEmpty }.joined(separator: " · ")
        return label.isEmpty ? nil : label
    }

    struct File {
        let mime: String
        let sizeBytes: Int64
        let durationSeconds: Int
        /// Average of the whole file.
        var bitrate: Int { durationSeconds > 0 ? Int(sizeBytes * 8 / Int64(durationSeconds)) : 0 }
    }

    /// The imported file that plays for `videoId`: itself or in place of a stream.
    static func file(videoId: String) -> File? {
        guard let url = LosslessPlayback.shared.activeURL(videoId) ?? LocalMusicLibrary.fileURL(for: videoId) else { return nil }
        let size = (try? url.resourceValues(forKeys: [.fileSizeKey]))?.fileSize ?? 0
        let duration = LocalMusicLibrary.shared.tracks.first { $0.fileName == url.lastPathComponent }?.duration ?? 0
        return File(mime: "audio/\(url.pathExtension)", sizeBytes: Int64(size), durationSeconds: duration)
    }

    /// Quality of the imported file, or of the stream the player resolved.
    static func current(videoId: String) async -> String? {
        if let file = file(videoId: videoId) {
            return label(mime: file.mime, codecs: nil, bitrate: 0, sizeBytes: file.sizeBytes, durationSeconds: file.durationSeconds)
        }
        let stream = await StreamCache.shared.get(videoId: videoId)
        let format = try? await DatabaseService.shared.fetchOne(FormatEntity.self, key: videoId)
        guard let mime = stream?.mimeType ?? format?.mimeType else { return nil }
        let bitrate = (stream?.bitrate).flatMap { $0 > 0 ? $0 : nil } ?? format?.bitrate ?? 0
        return label(mime: mime, codecs: format?.codecs, bitrate: bitrate, sizeBytes: format?.contentLength ?? 0, durationSeconds: 0)
    }
}

/// What the quality texts depend on: the song, and whether a lossless file stands in.
@MainActor
struct PlayingSource: Equatable {
    let videoId: String?
    let file: URL?

    init(videoId: String?) {
        self.videoId = videoId
        file = LosslessPlayback.shared.activeURL(videoId)
    }
}

struct PlayingQualityLabel: View {
    let videoId: String?
    let isPlaying: Bool
    var tint: Color = .white

    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @State private var text: String?

    var body: some View {
        ZStack {
            if let text {
                GlowText(text: text, tint: tint, animate: isPlaying && !reduceMotion)
                    .accessibilityIdentifier("player.quality")
            }
        }
        .task(id: PlayingSource(videoId: videoId)) { await load() }
    }

    private func load() async {
        text = nil
        guard let videoId else { return }
        // Give the resolver a moment so a freshly started song has its stream.
        for attempt in 0..<6 {
            let label = await PlayingQuality.current(videoId: videoId)
            if Task.isCancelled { return }
            if let label {
                text = label
                return
            }
            if attempt < 5 { try? await Task.sleep(for: .seconds(1.5)) }
            if Task.isCancelled { return }
        }
    }
}

/// Text with a soft glow and a light sweeping over the letters, resting between two passes.
private struct GlowText: View {
    let text: String
    let tint: Color
    let animate: Bool

    /// 0 = the light is left of the text, 1 = right of it.
    @State private var sweep: CGFloat = 0

    var body: some View {
        label
            .foregroundStyle(tint.opacity(animate ? 0.7 : 0.95))
            .overlay {
                GeometryReader { geo in
                    LinearGradient(colors: [tint.opacity(0), tint, tint.opacity(0)], startPoint: .leading, endPoint: .trailing)
                        .frame(width: geo.size.width * 0.7)
                        .offset(x: (sweep * 2 - 0.85) * geo.size.width)
                }
                .mask { label }
                .accessibilityHidden(true)
            }
            .shadow(color: tint.opacity(0.75), radius: 6)
            .task(id: animate) {
                sweep = 0
                while animate, !Task.isCancelled {
                    try? await Task.sleep(for: .seconds(0.1))
                    if Task.isCancelled { return }
                    withAnimation(.linear(duration: 1.3)) { sweep = 1 }
                    try? await Task.sleep(for: .seconds(2.9))
                    sweep = 0
                }
            }
    }

    private var label: some View {
        Text(verbatim: text)
            .font(.poppins(13, weight: .semibold))
            .lineLimit(1)
            .fixedSize()
    }
}
