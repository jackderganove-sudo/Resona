//
//  HistoryImportTests.swift
//  ResonaTests
//
//  Round 18 point 3: import parsers. Same cases as HistoryImportTest.kt; the test files
//  (Fixtures/lastfm-*, spotify-extended.json, takeout-*) are made up, never real exports.
//

import XCTest
@testable import Trop

final class HistoryImportTests: XCTestCase {
    private func fixture(_ name: String, _ ext: String) throws -> Data {
        let url = try XCTUnwrap(Bundle(for: Self.self).url(forResource: name, withExtension: ext))
        return try Data(contentsOf: url)
    }

    private func text(_ name: String, _ ext: String) throws -> String {
        String(decoding: try fixture(name, ext), as: UTF8.self)
    }

    private func utc(_ iso: String) -> Int64 { HistoryImport.parseIso(iso)! }

    func testLastFmCsvWithHeader() throws {
        let p = HistoryImport.parseLastFmCsv(try text("lastfm-ghan", "csv"))
        XCTAssertEqual(p.entries.count, 4)
        XCTAssertEqual(p.ignored, 0)
        XCTAssertEqual(p.entries[0].title, "Kupferregen")
        XCTAssertEqual(p.entries[0].artist, "Nebelwald")
        XCTAssertEqual(p.entries[0].album, "Graue Stunden")
        XCTAssertEqual(p.entries[0].timeMs, 1_765_656_000_000)
        XCTAssertEqual(p.entries[1].title, "Laterne, leise")
        XCTAssertNil(p.entries[2].album)
        XCTAssertEqual(p.entries[3].timeMs, utc("2025-12-13T20:12:00Z"))
    }

    func testLastFmCsvWithoutHeader() throws {
        let p = HistoryImport.parseLastFmCsv(try text("lastfm-nohead", "csv"))
        XCTAssertEqual(p.entries.count, 2)
        XCTAssertEqual(p.entries[1].title, "Midnight Pier")
        XCTAssertEqual(p.entries[1].artist, "Velvet Static")
        XCTAssertEqual(p.entries[1].timeMs, utc("2026-01-01T09:30:00Z"))
    }

    func testLastFmApiPage() throws {
        let data = try fixture("lastfm-page", "json")
        let p = HistoryImport.parseLastFmJson(data)
        XCTAssertEqual(p.entries.count, 2)
        XCTAssertEqual(p.entries[0].timeMs, 1_767_259_800_000)
        XCTAssertEqual(p.entries[0].album, "Neon Bay")
        XCTAssertNil(p.entries[1].album)
        XCTAssertEqual(HistoryImport.lastFmTotalPages(data), 3)
    }

    func testSpotifyExtendedHistory() throws {
        let p = HistoryImport.parseSpotify(try fixture("spotify-extended", "json"))
        XCTAssertEqual(p.entries.count, 3)
        XCTAssertEqual(p.ignored, 1)
        XCTAssertEqual(p.entries[0].title, "Kupferregen")
        XCTAssertEqual(p.entries[0].timeMs, utc("2025-06-01T10:00:00Z"))
        XCTAssertEqual(p.entries[0].playedMs, 210_000)
        XCTAssertFalse(p.entries[0].skipped)
        XCTAssertTrue(p.entries[1].skipped)
        XCTAssertFalse(p.entries[2].skipped)
    }

    func testTakeoutJsonOnlyMusic() throws {
        let p = HistoryImport.parseTakeoutJson(try fixture("takeout-watch-history", "json"))
        XCTAssertEqual(p.entries.count, 2)
        XCTAssertEqual(p.ignored, 3)
        XCTAssertEqual(p.entries[0].videoId, "DDDDDDDDDD4")
        XCTAssertEqual(p.entries[0].title, "Midnight Pier")
        XCTAssertEqual(p.entries[1].videoId, "AAAAAAAAAA1")
        XCTAssertEqual(p.entries[1].title, "Kupferregen")
        XCTAssertEqual(p.entries[1].artist, "Nebelwald")
        XCTAssertEqual(p.entries[1].timeMs, utc("2025-12-13T20:00:00.123Z"))
    }

    func testTakeoutHtmlOnlyMusic() throws {
        let p = HistoryImport.parseTakeoutHtml(try text("takeout-watch-history", "html"), timeZone: TimeZone(identifier: "Europe/Berlin")!)
        XCTAssertEqual(p.entries.count, 2)
        XCTAssertEqual(p.ignored, 1)
        XCTAssertEqual(p.entries[0].videoId, "DDDDDDDDDD4")
        XCTAssertEqual(p.entries[0].title, "Midnight Pier & Co")
        XCTAssertEqual(p.entries[0].artist, "Velvet Static")
        XCTAssertEqual(p.entries[0].timeMs, utc("2025-12-12T08:15:00Z"))
        XCTAssertEqual(p.entries[1].artist, "Nebelwald")
        XCTAssertEqual(p.entries[1].timeMs, utc("2025-12-13T20:00:00Z"))
    }

    func testDetectsFormats() throws {
        func head(_ n: String, _ e: String) throws -> String { String(try text(n, e).prefix(2048)) }
        XCTAssertEqual(HistoryImport.detect(fileName: "Streaming_History_Audio_2025.json", head: try head("spotify-extended", "json")), .spotifyJson)
        XCTAssertEqual(HistoryImport.detect(fileName: "watch-history.json", head: try head("takeout-watch-history", "json")), .takeoutJson)
        XCTAssertEqual(HistoryImport.detect(fileName: "watch-history.html", head: try head("takeout-watch-history", "html")), .takeoutHtml)
        XCTAssertEqual(HistoryImport.detect(fileName: "page.json", head: try head("lastfm-page", "json")), .lastfmJson)
        XCTAssertEqual(HistoryImport.detect(fileName: "scrobbles.csv", head: try head("lastfm-ghan", "csv")), .lastfmCsv)
        XCTAssertNil(HistoryImport.detect(fileName: "bild.png", head: "\u{89}PNG"))
    }
}
