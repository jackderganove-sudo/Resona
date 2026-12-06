//
//  CrossfadeStylesTests.swift
//  ResonaTests
//
//  Crossfade transition styles (round 13, curves from ArchiveTune 16.1).
//

import XCTest
@testable import Trop

final class CrossfadeStylesTests: XCTestCase {
    func testSmoothIsEqualPower() {
        for step in 0...20 {
            let t = Double(step) / 20
            let frame = CrossfadeCurves.frame(.smooth, progress: t)
            XCTAssertEqual(frame.outgoingGain, cos(t * .pi / 2), accuracy: 1e-9)
            XCTAssertEqual(frame.incomingGain, sin(t * .pi / 2), accuracy: 1e-9)
            XCTAssertNil(frame.outgoingFilter)
            XCTAssertEqual(frame.outgoingSpeed, 1)
        }
    }

    func testEveryStyleStartsWithTheOldSongAndEndsWithTheNewOne() {
        for style in CrossfadeStyle.allCases {
            let start = CrossfadeCurves.frame(style, progress: 0)
            let end = CrossfadeCurves.frame(style, progress: 1)
            XCTAssertEqual(start.outgoingGain, 1, accuracy: 1e-9, "\(style)")
            XCTAssertEqual(start.incomingGain, 0, accuracy: 1e-9, "\(style)")
            XCTAssertEqual(end.outgoingGain, 0, accuracy: 1e-9, "\(style)")
            XCTAssertEqual(end.incomingGain, 1, accuracy: 1e-9, "\(style)")
            for step in 0...40 {
                let frame = CrossfadeCurves.frame(style, progress: Double(step) / 40)
                XCTAssert((0...1).contains(frame.outgoingGain) && (0...1).contains(frame.incomingGain), "\(style)")
            }
        }
    }

    func testRiseClosesTheOldSongWithALowPass() {
        let start = CrossfadeCurves.frame(.rise, progress: 0)
        let end = CrossfadeCurves.frame(.rise, progress: 1)
        XCTAssertEqual(start.outgoingFilter?.kind, .lowPass)
        XCTAssertEqual(start.outgoingFilter?.hertz ?? 0, 20_000, accuracy: 0.5)
        XCTAssertEqual(end.outgoingFilter?.hertz ?? 0, 650, accuracy: 0.5)
        var last = Double.infinity
        for step in 0...20 {
            let hz = CrossfadeCurves.frame(.rise, progress: Double(step) / 20).outgoingFilter?.hertz ?? 0
            XCTAssertLessThanOrEqual(hz, last + 1e-9)
            last = hz
        }
    }

    func testFilterHoldsBackTheNewSongsBassThenOpens() {
        let early = CrossfadeCurves.frame(.filter, progress: 0.1)
        let late = CrossfadeCurves.frame(.filter, progress: 1)
        XCTAssertEqual(early.incomingFilter?.kind, .highPass)
        XCTAssertEqual(early.incomingFilter?.hertz ?? 0, 900, accuracy: 0.5)
        XCTAssertEqual(late.incomingFilter?.hertz ?? 0, 20, accuracy: 0.5)
    }

    func testTapeSlowsTheOldSongDown() {
        XCTAssertEqual(CrossfadeCurves.frame(.tape, progress: 0).outgoingSpeed, 1, accuracy: 1e-9)
        XCTAssertEqual(CrossfadeCurves.frame(.tape, progress: 1).outgoingSpeed, 0.35, accuracy: 1e-9)
        XCTAssertFalse(CrossfadeCurves.usesFilters(.tape))
        XCTAssertTrue(CrossfadeCurves.usesFilters(.rise))
    }
}
