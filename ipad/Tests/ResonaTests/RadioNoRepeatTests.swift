//
//  RadioNoRepeatTests.swift
//  ResonaTests
//
//  Radio without repeats (round 15); same cases as Android's RadioNoRepeatTest.kt.
//

import XCTest
@testable import Trop

final class RadioNoRepeatTests: XCTestCase {
    private typealias Play = RadioNoRepeat.Play
    private typealias Config = RadioNoRepeat.Config
    private let hour: Int64 = 3_600_000
    private var now: Int64 { 100 * hour }

    func testBlocksRecentHoursAndLastSongs() {
        let history = [Play(id: "old", atMs: now - 10 * hour), Play(id: "a", atMs: now - 2 * hour), Play(id: "b", atMs: now - 4 * hour)]
        XCTAssertEqual(RadioNoRepeat.blocked(history: history, nowMs: now, config: Config(hours: 3, songs: 2)), ["a", "b"])
        XCTAssertEqual(RadioNoRepeat.blocked(history: history, nowMs: now, config: Config(hours: 3, songs: 0)), ["a"])
        XCTAssertEqual(RadioNoRepeat.blocked(history: history, nowMs: now, config: Config(hours: 0, songs: 50)), ["a", "b", "old"])
        XCTAssertTrue(RadioNoRepeat.blocked(history: history, nowMs: now, config: Config(enabled: false)).isEmpty)
    }

    func testLastSongsCountDistinctSongs() {
        let history = [Play(id: "x", atMs: now - 9 * hour), Play(id: "y", atMs: now - 8 * hour),
                       Play(id: "y", atMs: now - 7 * hour), Play(id: "z", atMs: now - 6 * hour)]
        XCTAssertEqual(RadioNoRepeat.blocked(history: history, nowMs: now, config: Config(hours: 0, songs: 2)), ["z", "y"])
    }

    func testFreshFiltersBlockedQueuedAndDuplicates() {
        let fresh = RadioNoRepeat.fresh(["seed", "a", "b", "c", "b", "d"], id: { $0 },
                                        blocked: ["seed", "a"], alreadyQueued: ["c"], keep: ["seed"])
        XCTAssertEqual(fresh, ["seed", "b", "d"])
    }

    func testInterleaveTakesTurns() {
        let merged = RadioNoRepeat.interleave([["a1", "a2", "x"], ["b1", "x", "b3"], ["c1"]], id: { $0 })
        XCTAssertEqual(merged, ["a1", "b1", "c1", "a2", "x", "b3"])
    }

    func testSeedsAlternate() {
        let seeds = RadioNoRepeat.seeds(radioSeed: "seed", playedInRadio: ["p1", "p2", "p3", "seed"])
        XCTAssertEqual(seeds, ["seed", "p3", "p2"])
        XCTAssertEqual((0...3).map { RadioNoRepeat.seed(for: seeds, reload: $0) }, ["seed", "p3", "p2", "seed"])
        XCTAssertNil(RadioNoRepeat.seed(for: [], reload: 0))
    }
}
