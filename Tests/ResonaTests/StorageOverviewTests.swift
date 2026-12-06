//
//  StorageOverviewTests.swift
//  ResonaTests
//
//  Storage overview (round 13): shares and visible bar segments.
//

import XCTest
@testable import Trop

final class StorageOverviewTests: XCTestCase {
    func testSharesAddUp() {
        let breakdown = StorageBreakdown(downloads: 750, images: 200, lyrics: 50)
        XCTAssertEqual(breakdown.total, 1000)
        XCTAssertEqual(breakdown.parts.map { breakdown.fraction(of: $0) }, [0.75, 0.2, 0.05])
        XCTAssertEqual(breakdown.visibleSegments.reduce(0) { $0 + $1.fraction }, 1, accuracy: 1e-9)
    }

    func testTinyCachesStillShowAsASliver() {
        let breakdown = StorageBreakdown(downloads: 1_000_000, images: 10, lyrics: nil)
        let segments = breakdown.visibleSegments
        XCTAssertEqual(segments.map(\.part.kind), [.downloads, .images])
        XCTAssertGreaterThan(segments[1].fraction, 0.009)
    }

    func testEmpty() {
        let breakdown = StorageBreakdown(downloads: 0, images: nil, lyrics: nil)
        XCTAssertEqual(breakdown.total, 0)
        XCTAssertTrue(breakdown.visibleSegments.isEmpty)
        XCTAssertEqual(breakdown.fraction(of: breakdown.parts[0]), 0)
    }
}
