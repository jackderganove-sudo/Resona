//
//  ImportMatchingTests.swift
//  ResonaTests
//
//  Round 18 point 3: matching rules. Same cases as ImportMatchingTest.kt.
//

import XCTest
@testable import Trop

final class ImportMatchingTests: XCTestCase {
    private let pier = ImportMatching.Candidate(id: "vid1", title: "Midnight Pier", artists: ["Velvet Static"], durationSeconds: 214)

    func testAcceptsSameSong() {
        XCTAssertTrue(ImportMatching.accepts(title: "Midnight Pier", artist: "Velvet Static", durationMs: nil, candidate: pier))
        XCTAssertTrue(ImportMatching.accepts(title: "midnight pier (Official Audio)", artist: "VELVET STATIC", durationMs: 215_000, candidate: pier))
        XCTAssertTrue(ImportMatching.accepts(title: "Midnight Pier - Remastered 2011", artist: "Velvet Static & Mira Holt", durationMs: nil, candidate: pier))
        var multi = pier
        multi.artists = ["Mira Holt, Velvet Static"]
        XCTAssertTrue(ImportMatching.accepts(title: "Midnight Pier", artist: "Velvet Static", durationMs: nil, candidate: multi))
    }

    func testRejectsInsteadOfGuessing() {
        XCTAssertFalse(ImportMatching.accepts(title: "Midnight Pier", artist: "Nebelwald", durationMs: nil, candidate: pier))
        XCTAssertFalse(ImportMatching.accepts(title: "Midnight Pier 2", artist: "Velvet Static", durationMs: nil, candidate: pier))
        XCTAssertFalse(ImportMatching.accepts(title: "Midnight Pier", artist: "Velvet Static", durationMs: 260_000, candidate: pier))
        XCTAssertFalse(ImportMatching.accepts(title: "Midnight Pier - Live in Bonn", artist: "Velvet Static", durationMs: nil, candidate: pier))
        var empty = pier
        empty.title = ""
        XCTAssertFalse(ImportMatching.accepts(title: "", artist: "Velvet Static", durationMs: nil, candidate: empty))
    }

    func testPicksFirstAcceptable() {
        let wrong = ImportMatching.Candidate(id: "vid0", title: "Midnight Pier", artists: ["Cover Band"], durationSeconds: 200)
        XCTAssertEqual(ImportMatching.pick(title: "Midnight Pier", artist: "Velvet Static", durationMs: nil, candidates: [wrong, pier])?.id, "vid1")
        XCTAssertNil(ImportMatching.pick(title: "Midnight Pier", artist: "Velvet Static", durationMs: nil, candidates: [wrong]))
    }

    func testKeyGroupsSpellings() {
        XCTAssertEqual(ImportMatching.key(title: "Midnight Pier (Remastered)", artist: "Velvet Static"),
                       ImportMatching.key(title: "midnight pier", artist: "Velvet-Static"))
    }

    func testDedupesAgainstHistoryAndWithinImport() {
        let existing: [String: [Int64]] = ["a": [1_000_000, 5_000_000]]
        let planned: [(String, Int64)] = [("a", 1_100_000), ("a", 1_200_000), ("a", 1_210_000), ("b", 1_100_000), ("a", 4_900_000)]
        XCTAssertEqual(ImportMatching.dedupe(existing: existing, planned: planned), [1, 3])
    }

    func testPreviewNumbers() {
        let p = ImportMatching.Preview(total: 200, matched: 173, duplicates: 20, firstMs: 0, lastMs: 1, unmatched: [])
        XCTAssertEqual(p.matchPercent, 87)
        XCTAssertEqual(p.toImport, 153)
    }
}

final class ListenRulesTests: XCTestCase {
    func testSkippedBeforeHalf() {
        XCTAssertTrue(ListenRules.isSkipped(playedMs: 40_000, durationMs: 240_000))
        XCTAssertTrue(ListenRules.isSkipped(playedMs: 119_999, durationMs: 240_000))
        XCTAssertFalse(ListenRules.isSkipped(playedMs: 120_000, durationMs: 240_000))
        XCTAssertFalse(ListenRules.isSkipped(playedMs: 240_000, durationMs: 240_000))
    }

    func testLongMixesNeedTenMinutes() {
        XCTAssertTrue(ListenRules.isSkipped(playedMs: 9 * 60_000, durationMs: 2 * 3_600_000))
        XCTAssertFalse(ListenRules.isSkipped(playedMs: 10 * 60_000, durationMs: 2 * 3_600_000))
    }

    func testUnknownLengthIsNeverSkipped() {
        XCTAssertFalse(ListenRules.isSkipped(playedMs: 31_000, durationMs: nil))
        XCTAssertFalse(ListenRules.isSkipped(playedMs: 31_000, durationMs: 0))
    }

    func testSourceFromMediaId() {
        XCTAssertEqual(ListenRules.source(of: "AAAAAAAAAA1"), "youtube")
        XCTAssertEqual(ListenRules.source(of: "soundcloud:123"), "soundcloud")
        XCTAssertEqual(ListenRules.source(of: "mixcloud:/dj/mix/"), "mixcloud")
        XCTAssertEqual(ListenRules.source(of: "local-abc"), "local")
        XCTAssertEqual(ListenRules.source(of: "AAAAAAAAAA1", isLocal: true), "local")
    }
}
