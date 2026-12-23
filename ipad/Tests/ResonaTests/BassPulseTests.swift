import XCTest
import UIKit
@testable import Trop

final class BassPulseTests: XCTestCase {
    private let rate = BassTimeline.sampleRate

    /// [seconds] of a sine at [hz] with [amplitude] as mono s16 samples.
    private func sine(_ hz: Double, _ amplitude: Double, _ seconds: Double) -> [Int16] {
        let count = Int(Double(rate) * seconds)
        return (0..<count).map { i in
            Int16(max(-32_767, min(32_767, amplitude * 32_767 * sin(2 * .pi * hz * Double(i) / Double(rate)))))
        }
    }

    func testKickAfterQuietPartPulses() {
        let samples = sine(60, 0.05, 2) + sine(60, 0.8, 0.1)
        let timeline = BassTimeline.envelope(samples: samples)
        XCTAssertGreaterThan(timeline.last ?? 0, 0.8)
    }

    func testSteadyBassDoesNotPulse() {
        let timeline = BassTimeline.envelope(samples: sine(60, 0.5, 3) + sine(60, 0.15, 1))
        XCTAssertLessThan(timeline[100..<300].max() ?? 1, 0.1)
        XCTAssertEqual(timeline.last ?? 1, 0, accuracy: 0.01)
    }

    func testHighFrequenciesBarelyCount() {
        let timeline = BassTimeline.envelope(samples: sine(60, 0.6, 1) + sine(60, 0, 1) + sine(3_000, 0.8, 0.2))
        XCTAssertLessThan(timeline.last ?? 1, 0.05)
    }

    func testReleaseFadesOverAFewHundredMilliseconds() {
        let kick = BassTimeline.envelope(samples: sine(60, 0.05, 1) + sine(60, 0.8, 0.1))
        let after = BassTimeline.envelope(samples: sine(60, 0.05, 1) + sine(60, 0.8, 0.1) + sine(60, 0, 0.18))
        let atKick = kick.last ?? 0
        let later = after.last ?? 0
        XCTAssertLessThan(later, atKick * 0.5)
        XCTAssertGreaterThan(later, 0.05)
    }

    func testTimelineIsIndexedByMediaTime() {
        // 1 s quiet (its start is an onset too), kick at 1.0–1.1 s, then silence: 100 steps per second.
        let timeline = BassTimeline.envelope(samples: sine(60, 0.05, 1) + sine(60, 0.8, 0.1) + sine(60, 0, 1))
        XCTAssertEqual(timeline.count, 210)
        XCTAssertLessThan(BassTimeline.level(timeline, at: 0.99), 0.05)
        XCTAssertGreaterThan(BassTimeline.level(timeline, at: 1.09), 0.8)
        XCTAssertLessThan(BassTimeline.level(timeline, at: 2.0), 0.05)
        XCTAssertEqual(BassTimeline.level(timeline, at: 99), 0)
        XCTAssertEqual(BassTimeline.level(timeline, at: -1), 0)
        XCTAssertEqual(BassTimeline.level([], at: 1), 0)
    }

    func testUnknownSongHasNoPulse() {
        XCTAssertEqual(BassPulse.shared.level(for: "not-analysed", at: 10), 0)
    }

    func testBlurredCoverIsSmallAndSquare() throws {
        let renderer = UIGraphicsImageRenderer(size: CGSize(width: 400, height: 300))
        let image = renderer.image { ctx in
            UIColor.red.setFill(); ctx.fill(CGRect(x: 0, y: 0, width: 200, height: 300))
            UIColor.blue.setFill(); ctx.fill(CGRect(x: 200, y: 0, width: 200, height: 300))
        }
        let blurred = try XCTUnwrap(BlurredCover.make(from: image))
        XCTAssertEqual(blurred.size.width, BlurredCover.side)
        XCTAssertEqual(blurred.size.height, BlurredCover.side)
    }

    func testPhaseClockHoldsWhilePaused() {
        let clock = CoverPhaseClock()
        let start = Date(timeIntervalSinceReferenceDate: 1_000)
        _ = clock.advance(to: start)
        XCTAssertEqual(clock.advance(to: start.addingTimeInterval(0.05)), 0.05, accuracy: 1e-9)
        let held = clock.hold()
        // Ten minutes later: no jump, it continues from where it stood.
        _ = clock.advance(to: start.addingTimeInterval(600))
        XCTAssertEqual(clock.advance(to: start.addingTimeInterval(600.05)), held + 0.05, accuracy: 1e-9)
    }
}
