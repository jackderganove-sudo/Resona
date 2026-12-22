//
//  QueueExtras.swift
//  Resona
//
//  Round 15 queue extras — pure helpers and the pause/resume fade, same
//  rules as Android's QueueExtras / PlayPauseFade (unit-tested on both).
//

import Foundation

enum QueueExtras {
    /// Seconds of the songs after the current one.
    static func afterCurrentSeconds(durations: [Int], currentIndex: Int) -> Int {
        guard currentIndex >= 0 else { return durations.reduce(0) { $0 + max(0, $1) } }
        return durations.dropFirst(currentIndex + 1).reduce(0) { $0 + max(0, $1) }
    }

    /// What is left: rest of the current song + everything after it (speed-aware).
    static func remaining(afterCurrent: TimeInterval, currentDuration: TimeInterval,
                          position: TimeInterval, speed: Double = 1) -> TimeInterval {
        let rest = max(0, currentDuration - position) + max(0, afterCurrent)
        let s = speed.isFinite && speed > 0 ? speed : 1
        return rest / s
    }

    /// "Insert at position N" (N from 1 in the visible queue) → 0-based index, clamped.
    static func insertIndex(position: Int, queueSize: Int) -> Int {
        min(max(position, 1), queueSize + 1) - 1
    }

    /// Horizontal swipe in the player: +1 next, −1 previous, 0 nothing. Needs
    /// `minDistance` and to be clearly more horizontal than vertical; a fast
    /// fling counts at half the distance.
    static func swipeDirection(dx: Double, dy: Double, velocityX: Double,
                               minDistance: Double, flingVelocity: Double) -> Int {
        guard abs(dx) >= abs(dy) * 1.5 else { return 0 }
        let far = abs(dx) >= minDistance
        let fling = abs(dx) >= minDistance / 2 && abs(velocityX) >= flingVelocity
        guard far || fling else { return 0 }
        return dx < 0 ? 1 : -1
    }

    /// "1:02:03" / "12:03" for the queue's remaining time.
    static func clock(_ seconds: TimeInterval) -> String {
        let total = Int(seconds.rounded())
        let h = total / 3600, m = (total % 3600) / 60, s = total % 60
        return h > 0 ? String(format: "%d:%02d:%02d", h, m, s) : String(format: "%d:%02d", m, s)
    }
}

/// Soft fade on pause and resume (round 15). Pause: the volume ramps down,
/// then mpv really pauses; resume: starts silent and ramps up. A tap during a
/// fade turns it around from the current level. Time and scheduling are
/// passed in, so it is unit-tested without a run loop.
final class PlayPauseFade {
    private let durationMs: () -> Int
    private let now: () -> TimeInterval
    private let schedule: (_ delay: TimeInterval, _ step: @escaping () -> Void) -> Void
    private let setFactor: (Double) -> Void

    private(set) var factor: Double = 1
    private var target: Double = 1
    private var from: Double = 1
    private var start: TimeInterval = 0
    private var length: TimeInterval = 0
    private var generation = 0
    private var pendingPause: (() -> Void)?

    static let frame: TimeInterval = 1.0 / 60

    var isPausing: Bool { pendingPause != nil }

    init(durationMs: @escaping () -> Int,
         now: @escaping () -> TimeInterval,
         schedule: @escaping (_ delay: TimeInterval, _ step: @escaping () -> Void) -> Void,
         setFactor: @escaping (Double) -> Void) {
        self.durationMs = durationMs
        self.now = now
        self.schedule = schedule
        self.setFactor = setFactor
    }

    /// `playWhenReady` requested; `playing` = audio is running now; `apply` really (un)pauses.
    func request(playWhenReady: Bool, playing: Bool, apply: @escaping (Bool) -> Void) {
        let duration = TimeInterval(durationMs()) / 1000
        if playWhenReady {
            let wasPausing = pendingPause != nil
            pendingPause = nil
            if duration <= 0 || (!wasPausing && playing && factor >= 1) {
                stop(at: 1)
                apply(true)
                return
            }
            if !wasPausing && !playing {
                factor = 0
                setFactor(0)
            }
            apply(true)
            ramp(to: 1, full: duration)
        } else {
            if duration <= 0 || !playing {
                pendingPause = nil
                stop(at: 1)
                apply(false)
                return
            }
            pendingPause = { apply(false) }
            ramp(to: 0, full: duration)
        }
    }

    private func stop(at value: Double) {
        generation += 1
        target = value
        if factor != value {
            factor = value
            setFactor(value)
        }
    }

    private func ramp(to value: Double, full: TimeInterval) {
        generation += 1
        let gen = generation
        from = factor
        target = value
        start = now()
        // A partial fade takes the matching share of the full length.
        length = max(0.001, full * abs(value - from))
        tick(gen)
    }

    private func tick(_ gen: Int) {
        guard gen == generation else { return }
        let t = min(1, max(0, (now() - start) / length))
        let eased = t * t * (3 - 2 * t)
        factor = from + (target - from) * eased
        setFactor(factor)
        if t >= 1 {
            if target == 0 {
                let pause = pendingPause
                pendingPause = nil
                pause?()
                // Paused: back to full volume for whatever plays next.
                factor = 1
                setFactor(1)
            }
            return
        }
        schedule(Self.frame) { [weak self] in self?.tick(gen) }
    }
}
