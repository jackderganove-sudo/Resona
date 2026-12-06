//
//  CoverMorphTests.swift
//  ResonaTests
//
//  Mini player → player cover morph (round 13): the flying cover starts on the
//  mini artwork and ends on the open player's cover, whatever the sheet offset.
//

import XCTest
@testable import Trop

@MainActor
final class CoverMorphTests: XCTestCase {
    private let mini = CGRect(x: 30, y: 900, width: 42, height: 42)
    private let playerOpen = CGRect(x: 48, y: 120, width: 300, height: 300)

    func testStartsOnTheMiniCover() {
        let height: CGFloat = 1000
        let rect = CoverMorph.frame(mini: mini, player: playerOpen.offsetBy(dx: 0, dy: height), sheetOffset: height, expansion: 0)
        XCTAssertEqual(rect, mini)
    }

    func testEndsOnTheOpenPlayerCover() {
        let rect = CoverMorph.frame(mini: mini, player: playerOpen, sheetOffset: 0, expansion: 1)
        XCTAssertEqual(rect, playerOpen)
    }

    func testHalfwayWhileDragging() {
        // Sheet half open: the laid-out cover is 500 pt lower; the target stays the open position.
        let rect = CoverMorph.frame(mini: mini, player: playerOpen.offsetBy(dx: 0, dy: 500), sheetOffset: 500, expansion: 0.5)
        XCTAssertEqual(rect.minX, 39, accuracy: 0.001)
        XCTAssertEqual(rect.minY, 510, accuracy: 0.001)
        XCTAssertEqual(rect.width, 171, accuracy: 0.001)
    }
}
