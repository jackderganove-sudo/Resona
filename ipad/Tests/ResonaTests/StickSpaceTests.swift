//
//  StickSpaceTests.swift
//  ResonaTests
//
//  Same cases as Resona-Android's StickSpaceTest.
//

import XCTest
@testable import Trop

final class StickSpaceTests: XCTestCase {
    private let mb: Int64 = 1024 * 1024

    private func song(_ id: String, plays: Int, copies: Int = 1, compressed: Int64 = 5) -> StickSpace.Song {
        .init(id: id, copies: copies, losslessBytes: 20 * mb, compressedBytes: compressed * mb, plays: plays)
    }

    private var songs: [StickSpace.Song] { [song("a", plays: 9), song("b", plays: 0), song("c", plays: 3), song("d", plays: 0)] }

    func testEverythingStaysLosslessWhenItFits() {
        XCTAssertEqual(StickSpace.compressed(songs, otherBytes: 0, capacity: 100 * mb), [])
    }

    func testLeastPlayedGoFirstAndOnlyAsManyAsNeeded() {
        XCTAssertEqual(StickSpace.compressed(songs, otherBytes: 0, capacity: 70 * mb), ["d"])
        XCTAssertEqual(StickSpace.compressed(songs, otherBytes: 0, capacity: 55 * mb), ["d", "b"])
        XCTAssertEqual(StickSpace.compressed(songs, otherBytes: 0, capacity: 40 * mb), ["d", "b", "c"])
        XCTAssertEqual(StickSpace.compressed(songs, otherBytes: 10 * mb, capacity: 80 * mb), ["d"])
    }

    func testCopiesCountAndNoGainIsLeftAlone() {
        XCTAssertEqual(StickSpace.compressed([song("y", plays: 5), song("x", plays: 1, copies: 3)], otherBytes: 0, capacity: 40 * mb), ["x"])
        XCTAssertEqual(StickSpace.compressed([song("x", plays: 0, compressed: 20), song("y", plays: 5)], otherBytes: 0, capacity: 30 * mb), ["y"])
    }

    func testTooSmallForAnythingCompressesAll() {
        XCTAssertEqual(StickSpace.compressed(songs, otherBytes: 0, capacity: 5 * mb), ["a", "b", "c", "d"])
    }
}
