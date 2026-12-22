//
//  EqualizerCurveTests.swift
//  ResonaTests
//
//  Equalizer response curve (round 13): smooth segments through every band
//  point that never overshoot past a band's value.
//

import XCTest
@testable import Trop

@MainActor
final class EqualizerCurveTests: XCTestCase {
    func testSegmentsJoinTheBandPoints() {
        let points = [CGPoint(x: 0, y: 50), CGPoint(x: 10, y: 10), CGPoint(x: 20, y: 90), CGPoint(x: 30, y: 50)]
        let segments = EqualizerGraph.curveSegments(points)
        XCTAssertEqual(segments.count, 3)
        for (i, segment) in segments.enumerated() {
            XCTAssertEqual(segment.0, points[i])
            XCTAssertEqual(segment.1, points[i + 1])
        }
    }

    func testControlPointsStayBetweenNeighbours() {
        let points = [CGPoint(x: 0, y: 50), CGPoint(x: 10, y: 10), CGPoint(x: 20, y: 90), CGPoint(x: 30, y: 50), CGPoint(x: 40, y: 50)]
        for (start, end, c1, c2) in EqualizerGraph.curveSegments(points) {
            let low = min(start.y, end.y), high = max(start.y, end.y)
            XCTAssert((low...high).contains(c1.y) && (low...high).contains(c2.y))
        }
    }

    func testFlatStaysFlat() {
        let points = (0..<10).map { CGPoint(x: Double($0) * 10, y: 40) }
        for (_, _, c1, c2) in EqualizerGraph.curveSegments(points) {
            XCTAssertEqual(c1.y, 40)
            XCTAssertEqual(c2.y, 40)
        }
    }
}
