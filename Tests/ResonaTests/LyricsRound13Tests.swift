//
//  LyricsRound13Tests.swift
//  ResonaTests
//
//  Round 13 (from ArchiveTune 16.1): synced YouTube Music lyrics via the
//  Android Music client, LRC.red matching, global lyrics offset.
//  Only made-up placeholder lines, titles and artists.
//

import XCTest
@testable import Trop

final class LyricsRound13Tests: XCTestCase {
    func testTimedLyricsDataBecomesSyncedLines() {
        let json: [String: Any] = [
            "contents": ["elementRenderer": ["newElement": ["type": ["componentType": ["model": ["timedLyricsModel": ["lyricsData": [
                "timedLyricsData": [
                    ["lyricLine": "♪", "cueRange": ["startTimeMilliseconds": "0", "endTimeMilliseconds": "4200"]],
                    ["lyricLine": "Paper boats on a silver lake", "cueRange": ["startTimeMilliseconds": "4200"]],
                    ["lyricLine": "   "],
                    ["lyricLine": "Humming low\nthrough the morning", "cueRange": ["startTimeMilliseconds": "65430"]]
                ]
            ]]]]]]]
        ]
        let lines = YouTubeMusicLyricsProvider.timedLines(in: json)
        XCTAssertEqual(lines?.map(\.text), ["♪", "Paper boats on a silver lake", "Humming low through the morning"])
        XCTAssertEqual(lines?.map(\.startTime), [0, 4.2, 65.43])
    }

    func testTimedLyricsWithoutCuesAreNotSynced() {
        let json: [String: Any] = ["timedLyricsModel": ["lyricsData": ["timedLyricsData": [
            ["lyricLine": "Paper boats on a silver lake"], ["lyricLine": "Humming low"]
        ]]]]
        XCTAssertNil(YouTubeMusicLyricsProvider.timedLines(in: json))
    }

    func testLrcRedRanking() {
        let hits = [
            LrcRedProvider.Hit(isrc: "QZABC1234567", title: "Paper Lanterns Reprise", artist: "The Velvet Tides", duration: 201, byModel: false),
            LrcRedProvider.Hit(isrc: "QZABC7654321", title: "Paper Lanterns", artist: "The Velvet Tides & Ghost Atlas", duration: 200, byModel: true),
            LrcRedProvider.Hit(isrc: "QZABC0000001", title: "Paper Lanterns", artist: "The Velvet Tides", duration: 199, byModel: false),
            LrcRedProvider.Hit(isrc: "QZABC0000002", title: "Paper Lanterns", artist: "Someone Else", duration: 200, byModel: false),
            LrcRedProvider.Hit(isrc: "QZABC0000003", title: "Paper Lanterns", artist: "The Velvet Tides", duration: 240, byModel: false),
            LrcRedProvider.Hit(isrc: "bad", title: "Paper Lanterns", artist: "The Velvet Tides", duration: 200, byModel: false)
        ]
        let ranked = LrcRedProvider.rank(hits, title: "Paper Lanterns (feat. Ghost Atlas)", artist: "The Velvet Tides, Ghost Atlas", duration: 200)
        // Exact title first (human before model), then contained titles; wrong artist,
        // duration off by more than 3 s and invalid ISRCs are dropped.
        XCTAssertEqual(ranked.map(\.isrc), ["QZABC0000001", "QZABC7654321", "QZABC1234567"])
    }

    func testLrcRedTitleAndArtistCleanup() {
        XCTAssertEqual(LrcRedProvider.cleanTitle("Paper Lanterns (Remastered) - Radio Edit"), "Paper Lanterns")
        XCTAssertEqual(LrcRedProvider.primaryArtist("The Velvet Tides feat. Ghost Atlas"), "The Velvet Tides")
        XCTAssertEqual(LrcRedProvider.splitArtists("Ghost Atlas & Lumen Hollow"), ["ghostatlas", "lumenhollow"])
    }

    @MainActor
    func testGlobalOffsetAppliesToEverySong() {
        let adjustments = LyricsSongAdjustments.shared
        let previousMode = adjustments.useGlobalOffset
        defer { adjustments.useGlobalOffset = previousMode }

        adjustments.useGlobalOffset = false
        adjustments.setOffset(0.4, for: "testSongA00")
        XCTAssertEqual(adjustments.offset(for: "testSongA00"), 0.4, accuracy: 0.0001)
        XCTAssertEqual(adjustments.offset(for: "testSongB00"), 0, accuracy: 0.0001)

        adjustments.useGlobalOffset = true
        adjustments.setOffset(-0.25, for: "testSongA00")
        XCTAssertEqual(adjustments.offset(for: "testSongB00"), -0.25, accuracy: 0.0001)

        adjustments.setOffset(0, for: nil)
        adjustments.useGlobalOffset = false
        adjustments.setOffset(0, for: "testSongA00")
    }
}
