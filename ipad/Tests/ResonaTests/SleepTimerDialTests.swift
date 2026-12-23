//
//  SleepTimerDialTests.swift
//  ResonaTests
//
//  Sleep timer dial (round 13): angle → minutes in 5-minute steps.
//

import XCTest
@testable import Trop

@MainActor
final class SleepTimerDialTests: XCTestCase {
    func testTwelveOClockIsTheMinimum() {
        XCTAssertEqual(SleepTimerDial.minutes(forDX: 0, dy: -100), 5)
    }

    func testQuarterTurns() {
        // 3 o'clock: a quarter of 5…120 → 33.75 → 35 (5-minute steps).
        XCTAssertEqual(SleepTimerDial.minutes(forDX: 100, dy: 0), 35)
        // 6 o'clock: half → 62.5 → 60 or 65; rounding gives 65.
        XCTAssertEqual(SleepTimerDial.minutes(forDX: 0, dy: 100), 65)
        // 9 o'clock: three quarters → 91.25 → 90.
        XCTAssertEqual(SleepTimerDial.minutes(forDX: -100, dy: 0), 90)
    }

    func testJustBeforeTwelveIsTheMaximum() {
        XCTAssertEqual(SleepTimerDial.minutes(forDX: -1, dy: -100), 120)
    }

    func testFractionRoundTrip() {
        XCTAssertEqual(SleepTimerDial.fraction(for: 5), 0)
        XCTAssertEqual(SleepTimerDial.fraction(for: 120), 1)
        XCTAssertEqual(SleepTimerDial.fraction(for: 300), 1)
    }
}
