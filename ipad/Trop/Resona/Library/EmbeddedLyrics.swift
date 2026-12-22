//
//  EmbeddedLyrics.swift
//  Resona
//
//  Lyrics stored inside an imported audio file. Only the substitute when the
//  internet has none (LyricsService). MP3/M4A through AVFoundation, FLAC through
//  its Vorbis comments, which AVFoundation doesn't expose as lyrics.
//

import AVFoundation
import Foundation

enum EmbeddedLyrics {
    /// Name in "Lyrics from …".
    static var providerName: String { String(localized: "Audio file") }

    /// Synced lyrics first.
    private static let commentKeys = ["SYNCEDLYRICS", "LYRICS", "UNSYNCEDLYRICS", "UNSYNCED LYRICS"]

    static func lines(videoId: String) async -> [LyricLine] {
        guard let url = LocalMusicLibrary.fileURL(for: videoId) else { return [] }
        var text = flacLyrics(url)
        if text == nil { text = try? await AVURLAsset(url: url).load(.lyrics) }
        guard let text else { return [] }
        return LyricLine.normalizedTiming(LyricsParsing.parseStoredText(text))
    }

    /// Lyrics of a FLAC file; nil for other formats and files without lyrics.
    static func flacLyrics(_ url: URL) -> String? {
        guard let file = try? FileHandle(forReadingFrom: url) else { return nil }
        defer { try? file.close() }
        guard let magic = try? file.read(upToCount: 4), magic == Data("fLaC".utf8) else { return nil }
        while let raw = try? file.read(upToCount: 4), raw.count == 4 {
            let header = [UInt8](raw)
            let length = Int(header[1]) << 16 | Int(header[2]) << 8 | Int(header[3])
            if header[0] & 0x7F == 4 {
                guard let block = try? file.read(upToCount: length), block.count == length else { return nil }
                return lyrics(vorbisComment: block)
            }
            if header[0] & 0x80 != 0 { return nil }   // last metadata block
            guard let position = try? file.offset(), (try? file.seek(toOffset: position + UInt64(length))) != nil else { return nil }
        }
        return nil
    }

    /// Vendor string, comment count, then "KEY=value" entries, each with a 32-bit little-endian length.
    static func lyrics(vorbisComment data: Data) -> String? {
        let bytes = [UInt8](data)
        var position = 0
        func number() -> Int? {
            guard position + 4 <= bytes.count else { return nil }
            defer { position += 4 }
            return (0..<4).reduce(0) { $0 | Int(bytes[position + $1]) << (8 * $1) }
        }
        guard let vendor = number(), vendor <= bytes.count - position else { return nil }
        position += vendor
        guard let count = number() else { return nil }
        var found: [String: String] = [:]
        for _ in 0..<count {
            guard let length = number(), length <= bytes.count - position else { break }
            let entry = String(decoding: bytes[position..<position + length], as: UTF8.self)
            position += length
            guard let equals = entry.firstIndex(of: "=") else { continue }
            let value = entry[entry.index(after: equals)...].trimmingCharacters(in: .whitespacesAndNewlines)
            if !value.isEmpty { found[entry[..<equals].uppercased()] = value }
        }
        return commentKeys.lazy.compactMap { found[$0] }.first
    }
}
