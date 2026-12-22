import XCTest
@testable import Trop

/// Round 15 queue extras — same cases as Android's QueueExtrasTest.
final class QueueExtrasTests: XCTestCase {
    func testAfterCurrentSumsOnlyFollowingSongs() {
        XCTAssertEqual(QueueExtras.afterCurrentSeconds(durations: [100, 200, 300, -1, 50], currentIndex: 1), 350)
        XCTAssertEqual(QueueExtras.afterCurrentSeconds(durations: [100, 200], currentIndex: 1), 0)
        XCTAssertEqual(QueueExtras.afterCurrentSeconds(durations: [100, 200], currentIndex: -1), 300)
    }

    func testRemainingAddsRestOfCurrentAndHonoursSpeed() {
        XCTAssertEqual(QueueExtras.remaining(afterCurrent: 300, currentDuration: 200, position: 50), 450, accuracy: 0.001)
        XCTAssertEqual(QueueExtras.remaining(afterCurrent: 300, currentDuration: 200, position: 50, speed: 1.5), 300, accuracy: 0.001)
        XCTAssertEqual(QueueExtras.remaining(afterCurrent: 0, currentDuration: 200, position: 250), 0, accuracy: 0.001)
        XCTAssertEqual(QueueExtras.remaining(afterCurrent: 10, currentDuration: 0, position: 0, speed: 0), 10, accuracy: 0.001)
    }

    func testInsertIndexIsClamped() {
        XCTAssertEqual(QueueExtras.insertIndex(position: 1, queueSize: 5), 0)
        XCTAssertEqual(QueueExtras.insertIndex(position: 3, queueSize: 5), 2)
        XCTAssertEqual(QueueExtras.insertIndex(position: 6, queueSize: 5), 5)
        XCTAssertEqual(QueueExtras.insertIndex(position: 99, queueSize: 5), 5)
        XCTAssertEqual(QueueExtras.insertIndex(position: 0, queueSize: 5), 0)
        XCTAssertEqual(QueueExtras.insertIndex(position: -4, queueSize: 0), 0)
    }

    func testSwipeDirection() {
        XCTAssertEqual(QueueExtras.swipeDirection(dx: -100, dy: 10, velocityX: 0, minDistance: 72, flingVelocity: 900), 1)
        XCTAssertEqual(QueueExtras.swipeDirection(dx: 100, dy: 10, velocityX: 0, minDistance: 72, flingVelocity: 900), -1)
        // Too vertical.
        XCTAssertEqual(QueueExtras.swipeDirection(dx: -100, dy: 80, velocityX: 0, minDistance: 72, flingVelocity: 900), 0)
        // Too short, unless it is a fast fling over half the distance.
        XCTAssertEqual(QueueExtras.swipeDirection(dx: -40, dy: 0, velocityX: -200, minDistance: 72, flingVelocity: 900), 0)
        XCTAssertEqual(QueueExtras.swipeDirection(dx: -40, dy: 0, velocityX: -1200, minDistance: 72, flingVelocity: 900), 1)
        XCTAssertEqual(QueueExtras.swipeDirection(dx: -20, dy: 0, velocityX: -3000, minDistance: 72, flingVelocity: 900), 0)
    }

    func testClock() {
        XCTAssertEqual(QueueExtras.clock(0), "0:00")
        XCTAssertEqual(QueueExtras.clock(723), "12:03")
        XCTAssertEqual(QueueExtras.clock(3723), "1:02:03")
    }
}

/// Pause/resume fade with a manual clock and scheduler (no run loop).
final class PlayPauseFadeTests: XCTestCase {
    private var clock: TimeInterval = 0
    private var queue: [(at: TimeInterval, step: () -> Void)] = []
    private var factors: [Double] = []
    private var playWhenReady = false
    private var durationMs = 200

    private lazy var fade = PlayPauseFade(
        durationMs: { [unowned self] in self.durationMs },
        now: { [unowned self] in self.clock },
        schedule: { [unowned self] delay, step in self.queue.append((at: self.clock + delay, step: step)) },
        setFactor: { [unowned self] in self.factors.append($0) }
    )

    private func run(for seconds: TimeInterval) {
        let end = clock + seconds
        while let index = queue.indices.min(by: { queue[$0].at < queue[$1].at }), queue[index].at <= end {
            let next = queue.remove(at: index)
            clock = next.at
            next.step()
        }
        clock = end
    }

    private func request(_ play: Bool) {
        fade.request(playWhenReady: play, playing: playWhenReady) { [unowned self] in self.playWhenReady = $0 }
    }

    func testPauseFadesOutThenPausesAndRestoresVolume() {
        playWhenReady = true
        request(false)
        XCTAssertTrue(playWhenReady)
        XCTAssertTrue(fade.isPausing)
        run(for: 0.1)
        XCTAssertTrue((0.2...0.8).contains(fade.factor))
        XCTAssertTrue(playWhenReady)
        run(for: 0.15)
        XCTAssertFalse(playWhenReady)
        XCTAssertFalse(fade.isPausing)
        XCTAssertEqual(fade.factor, 1)
        XCTAssertEqual(factors.dropLast().last ?? -1, 0, accuracy: 0.001)
    }

    func testResumeStartsSilentAndFadesIn() {
        playWhenReady = false
        request(true)
        XCTAssertTrue(playWhenReady)
        XCTAssertEqual(factors.first ?? -1, 0)
        run(for: 0.25)
        XCTAssertEqual(fade.factor, 1)
    }

    func testTapDuringFadeOutTurnsBackWithoutPausing() {
        playWhenReady = true
        request(false)
        run(for: 0.1)
        let mid = fade.factor
        request(true)
        XCTAssertTrue(playWhenReady)
        XCTAssertEqual(factors.last ?? -1, mid, accuracy: 0.05)
        run(for: 0.3)
        XCTAssertTrue(playWhenReady)
        XCTAssertEqual(fade.factor, 1)
    }

    func testZeroDurationIsImmediate() {
        durationMs = 0
        playWhenReady = true
        request(false)
        XCTAssertFalse(playWhenReady)
        request(true)
        XCTAssertTrue(playWhenReady)
        XCTAssertTrue(queue.isEmpty)
    }

    func testPauseWhileNotPlayingIsImmediate() {
        playWhenReady = false
        fade.request(playWhenReady: false, playing: false) { [unowned self] in self.playWhenReady = $0 }
        XCTAssertFalse(playWhenReady)
        XCTAssertTrue(queue.isEmpty)
    }
}
