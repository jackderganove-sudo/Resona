import XCTest
@testable import Resona

/// Same cases as Android's PlayingQualityTest.
@MainActor
final class PlayingQualityTests: XCTestCase {
    private func label(_ mime: String, codecs: String? = "", bitrate: Int = 0, size: Int64 = 0, seconds: Int = 200) -> String? {
        PlayingQuality.label(mime: mime, codecs: codecs, bitrate: bitrate, sizeBytes: size, durationSeconds: seconds)
    }

    func testLossless() {
        XCTAssertEqual(label("audio/flac", size: 25_000_000), "Lossless")
        XCTAssertEqual(label("audio/x-wav"), "Lossless")
        XCTAssertEqual(label("audio/mp4", codecs: "flac"), "Lossless")
        // ALAC in M4A: only the average bitrate tells it apart from AAC.
        XCTAssertEqual(label("audio/mp4", size: 25_000_000), "Lossless")
    }

    func testCompressed() {
        XCTAssertEqual(label("audio/webm; codecs=\"opus\"", codecs: "opus", bitrate: 149_000), "Opus · 149 kbps")
        XCTAssertEqual(label("audio/mp4", codecs: "mp4a.40.2", bitrate: 256_000), "AAC · 256 kbps")
        XCTAssertEqual(label("audio/mp3", size: 8_000_000), "MP3 · 320 kbps")
        XCTAssertEqual(label("audio/m4a", size: 6_400_000), "AAC · 256 kbps")
        XCTAssertEqual(label("audio/mp4", codecs: "mp4a.40.2", bitrate: 800_000, size: 20_000_000), "AAC · 800 kbps")
    }

    func testUnknown() {
        XCTAssertNil(label(""))
        XCTAssertEqual(label("audio/mpeg", seconds: 0), "MP3")
    }
}

/// Lyrics in the Vorbis comments of an imported FLAC.
final class EmbeddedLyricsTests: XCTestCase {
    private func number(_ value: Int) -> Data { Data((0..<4).map { UInt8(value >> (8 * $0) & 0xFF) }) }

    private func comments(_ entries: [String]) -> Data {
        var data = number(4) + Data("test".utf8) + number(entries.count)
        for entry in entries { data += number(entry.utf8.count) + Data(entry.utf8) }
        return data
    }

    func testPrefersSyncedLyrics() {
        let data = comments(["TITLE=Größe", "lyrics=Plain", "SYNCEDLYRICS=[00:01.00]Zeile"])
        XCTAssertEqual(EmbeddedLyrics.lyrics(vorbisComment: data), "[00:01.00]Zeile")
        XCTAssertNil(EmbeddedLyrics.lyrics(vorbisComment: comments(["TITLE=x", "LYRICS= "])))
    }

    func testDamagedDataIsIgnored() {
        XCTAssertNil(EmbeddedLyrics.lyrics(vorbisComment: Data([1, 2])))
        XCTAssertNil(EmbeddedLyrics.lyrics(vorbisComment: number(9_999)))
        XCTAssertNil(EmbeddedLyrics.lyrics(vorbisComment: number(0) + number(3) + number(500) + Data("LYRICS=a".utf8)))
    }

    func testFlacFile() throws {
        func block(_ type: UInt8, _ body: Data) -> Data {
            Data([type, UInt8(body.count >> 16 & 0xFF), UInt8(body.count >> 8 & 0xFF), UInt8(body.count & 0xFF)]) + body
        }
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("\(UUID().uuidString).flac")
        defer { try? FileManager.default.removeItem(at: url) }
        try (Data("fLaC".utf8) + block(0, Data(count: 34)) + block(0x84, comments(["LYRICS=a\nb"]))).write(to: url)
        XCTAssertEqual(EmbeddedLyrics.flacLyrics(url), "a\nb")
        try Data("ID3 no flac".utf8).write(to: url)
        XCTAssertNil(EmbeddedLyrics.flacLyrics(url))
    }
}
