//
//  BassPulse.swift
//  Resona
//
//  Round 15: bass pulse for the player background, from the song's own audio
//  (never the microphone).
//
//  mpv cannot measure levels here: MPVKit builds FFmpeg with only a short
//  filter list (no lowpass/asplit/astats), and an unknown filter in the
//  chain would silence the next song. So a second, silent mpv instance
//  decodes the same source with ao=pcm into a small mono 11 kHz file as fast
//  as it can (a few seconds per song); BassTimeline turns that into one
//  0…1 value per 10 ms of media time. The background then reads the value at
//  PlaybackClock's position — no output-latency guessing.
//

import Foundation
import Libmpv
import os

/// Pure part (unit-tested): mono samples → bass pulse over media time.
/// Same rules as Android's BassEnvelope: two-stage 150 Hz low-pass, power
/// follower (20 ms) sampled every 10 ms; the pulse is the rise above the
/// level of the last ~0.6 s (ratio 1.3 → 0, 2.5 → 1), so kicks pulse and a
/// steady bass line doesn't; fast attack, ~180 ms release.
enum BassTimeline {
    static let sampleRate = 11_025
    static let stepsPerSecond = 100
    static let cutoffHz = 150.0
    static let powerSeconds = 0.02
    static let slowSeconds = 0.6
    static let ratioStart = 1.3
    static let ratioFull = 2.5
    static let floor = 0.01
    static let releaseSeconds = 0.18

    static func envelope(samples: [Int16], sampleRate: Int = BassTimeline.sampleRate) -> [Float] {
        samples.withUnsafeBufferPointer { envelope(buffer: $0, sampleRate: sampleRate) }
    }

    static func envelope(buffer: UnsafeBufferPointer<Int16>, sampleRate: Int) -> [Float] {
        guard sampleRate > 0, !buffer.isEmpty else { return [] }
        let rate = Double(sampleRate)
        let alpha = 1 - exp(-2 * Double.pi * cutoffHz / rate)
        let beta = 1 - exp(-1 / (rate * powerSeconds))
        let chunk = max(1, sampleRate / stepsPerSecond)
        let chunkSeconds = Double(chunk) / rate
        let slowFactor = 1 - exp(-chunkSeconds / slowSeconds)
        let releaseFactor = exp(-chunkSeconds / releaseSeconds)
        var out: [Float] = []
        out.reserveCapacity(buffer.count / chunk + 1)
        var lp1 = 0.0, lp2 = 0.0, power = 0.0, frames = 0
        var slow = 0.0, env = 0.0
        for raw in buffer {
            let x = Double(raw) / 32_768
            lp1 += alpha * (x - lp1)
            lp2 += alpha * (lp1 - lp2)
            power += beta * (lp2 * lp2 - power)
            frames += 1
            if frames == chunk {
                let fast = power.squareRoot()
                let ratio = fast / max(slow, floor)
                let target = min(1, max(0, (ratio - ratioStart) / (ratioFull - ratioStart)))
                slow += slowFactor * (fast - slow)
                env = target > env ? target : env * releaseFactor
                out.append(Float(env))
                frames = 0
            }
        }
        return out
    }

    /// Value at media time `time` (linear between steps, 0 outside).
    static func level(_ timeline: [Float], at time: TimeInterval) -> Float {
        guard !timeline.isEmpty, time >= 0 else { return 0 }
        let position = time * Double(stepsPerSecond)
        let index = Int(position)
        guard index < timeline.count else { return 0 }
        let next = min(index + 1, timeline.count - 1)
        let f = Float(position - Double(index))
        return timeline[index] + (timeline[next] - timeline[index]) * f
    }
}

/// Runs the silent decode and keeps the timelines of the last few songs.
final class BassPulse: @unchecked Sendable {
    static let shared = BassPulse()

    private struct Run {
        let key: String
        let token = UUID()
    }

    private let lock = NSLock()
    private var timelines: [String: [Float]] = [:]
    private var order: [String] = []
    private var running: Run?
    private var cancelled: Set<UUID> = []
    private static let keep = 3
    /// A song longer than this is not analysed (keeps the PCM file small).
    private static let maxSeconds = 20 * 60.0

    func timeline(for key: String) -> [Float]? {
        lock.lock(); defer { lock.unlock() }
        return timelines[key]
    }

    func level(for key: String, at time: TimeInterval) -> Float {
        guard let timeline = timeline(for: key) else { return 0 }
        return BassTimeline.level(timeline, at: time)
    }

    /// Starts decoding `source` for `key` unless it is cached or already running.
    func prepare(key: String, source: String) {
        lock.lock()
        if timelines[key] != nil {
            lock.unlock()
            return
        }
        if let current = running {
            if current.key == key, !cancelled.contains(current.token) {
                lock.unlock()
                return
            }
            cancelled.insert(current.token)
        }
        let run = Run(key: key)
        running = run
        lock.unlock()

        let token = run.token
        Log.player.info("PULSE decode start key=\(key) source=\(source.hasPrefix("http") ? "stream" : "file")")
        let thread = Thread { [weak self] in
            let samples = Self.decode(source: source) { [weak self] in self?.isCancelled(token) ?? true }
            let timeline = samples.map { BassTimeline.envelope(samples: $0) }
            self?.finish(key: key, token: token, timeline: timeline)
        }
        thread.name = "com.resona.bassPulse"
        thread.qualityOfService = .utility
        thread.start()
    }

    /// Stops a running decode for `key` (the song changed or the pulse is off).
    func cancel(key: String) {
        lock.lock(); defer { lock.unlock() }
        if let current = running, current.key == key { cancelled.insert(current.token) }
    }

    private func isCancelled(_ token: UUID) -> Bool {
        lock.lock(); defer { lock.unlock() }
        return cancelled.contains(token)
    }

    private func finish(key: String, token: UUID, timeline: [Float]?) {
        lock.lock(); defer { lock.unlock() }
        if running?.token == token { running = nil }
        let wasCancelled = cancelled.remove(token) != nil
        guard let timeline, !timeline.isEmpty, !wasCancelled else { return }
        timelines[key] = timeline
        order.removeAll { $0 == key }
        order.append(key)
        while order.count > Self.keep {
            timelines[order.removeFirst()] = nil
        }
        Log.player.info("PULSE bass timeline ready: \(timeline.count) steps")
    }

    /// Decodes with a silent mpv instance (ao=pcm, mono s16 11 kHz) and returns the samples.
    private static func decode(source: String, isCancelled: @escaping () -> Bool) -> [Int16]? {
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("resona-bass-\(UUID().uuidString).raw")
        defer { try? FileManager.default.removeItem(at: file) }
        guard let mpv = mpv_create() else { return nil }
        let options: [(String, String)] = [
            ("vo", "null"), ("vid", "no"), ("sid", "no"), ("audio-display", "no"),
            ("ao", "pcm"), ("ao-pcm-file", file.path), ("ao-pcm-waveheader", "no"),
            ("audio-channels", "mono"), ("audio-samplerate", String(BassTimeline.sampleRate)),
            ("audio-format", "s16"), ("cache", "yes"), ("keep-open", "no"),
            // idle=once, not no: with libmpv the core quits if the playlist is still empty
            // when it first looks (race with loadfile) - no audio, only MPV_EVENT_SHUTDOWN.
            ("msg-level", "all=error"), ("idle", "once"), ("length", String(Int(maxSeconds)))
        ]
        for (name, value) in options { mpv_set_option_string(mpv, name, value) }
        guard mpv_initialize(mpv) >= 0 else {
            mpv_destroy(mpv)
            return nil
        }
        PlayerController.applyPostInitProperties(mpv)
        // Local files as a plain path, like the filter probe (which decodes fine in the simulator).
        let target = source.hasPrefix("file://") ? (URL(string: source)?.path ?? source) : source
        let rc = ["loadfile", target, "replace"].withUnsafeCArg { mpv_command(mpv, $0) }
        if rc < 0 { Log.player.info("PULSE loadfile rc=\(rc) \(String(cString: mpv_error_string(rc)))") }
        var seen: [String] = []

        let started = Date()
        var ok = false
        loop: while true {
            if isCancelled() || Date().timeIntervalSince(started) > 180 { break }
            guard let event = mpv_wait_event(mpv, 0.5) else { continue }
            if event.pointee.event_id != MPV_EVENT_NONE, seen.count < 12 { seen.append("\(event.pointee.event_id.rawValue)") }
            switch event.pointee.event_id {
            case MPV_EVENT_END_FILE:
                if let data = event.pointee.data?.assumingMemoryBound(to: mpv_event_end_file.self) {
                    ok = data.pointee.reason == MPV_END_FILE_REASON_EOF
                    if !ok { Log.player.info("PULSE decode ended reason=\(data.pointee.reason.rawValue) error=\(data.pointee.error)") }
                }
                break loop
            case MPV_EVENT_SHUTDOWN:
                break loop
            default:
                continue
            }
        }
        mpv_terminate_destroy(mpv)
        let size = (try? FileManager.default.attributesOfItem(atPath: file.path)[.size] as? Int) ?? 0
        if !ok || isCancelled() || size < 2 {
            Log.player.info("PULSE decode no timeline ok=\(ok) cancelled=\(isCancelled()) bytes=\(size) seconds=\(Int(Date().timeIntervalSince(started))) events=\(seen.joined(separator: ","))")
        }
        guard ok, !isCancelled(), let data = try? Data(contentsOf: file), data.count >= 2 else { return nil }
        return data.withUnsafeBytes { raw in
            Array(raw.bindMemory(to: Int16.self))
        }
    }
}
