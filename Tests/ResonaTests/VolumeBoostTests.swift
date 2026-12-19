//
//  VolumeBoostTests.swift
//  ResonaTests
//
//  Volume booster: steps, mpv filter.
//

import XCTest
@testable import Trop

final class VolumeBoostTests: XCTestCase {
    func testClampAndSteps() {
        XCTAssertEqual(VolumeBoost.clamp(-3), 0)
        XCTAssertEqual(VolumeBoost.clamp(5.6), 6)
        XCTAssertEqual(VolumeBoost.clamp(40), 12)
        XCTAssertEqual(VolumeBoost.clamp(.nan), 0)
        XCTAssertFalse(VolumeBoost.isOn(0.4))
        XCTAssertTrue(VolumeBoost.isOn(1))
    }

    func testFilter() {
        XCTAssertNil(VolumeBoost.mpvFilter(0))
        XCTAssertEqual(VolumeBoost.mpvFilter(6), "volume=6.0dB")
        XCTAssertEqual(VolumeBoost.mpvFilter(30), "volume=12.0dB")
    }

    func testLabel() {
        XCTAssertEqual(VolumeBoost.label(9), "+9 dB")
    }
}
