//
//  CrossfadeTestHarness.swift
//  Resona
//
//  DEBUG-only measurement of the real crossfade engine in the simulator.
//  Launched with `-ResonaCrossfadeTest <case>`:
//    fade3 / fade10   crossfade 3 s / 10 s between two songs
//    skip             manual "next" in the middle of a 3 s fade
//    pause            pause for 2 s in the middle of a 3 s fade
//    off              crossfade off (normal song change)
//    filter           round 16: the Rise/Filter sweep filter through MPVKit's own
//                     libavfilter (ao=pcm decode of sine tones, level in dB)
//  Three 60 s sine tones (440 / 660 / 880 Hz) are generated as WAV files
//  and played through the normal queue/playback path (mpv ao=null, real
//  time). Every 10 ms position, volume, pause/idle and file of BOTH mpv
//  instances are logged to Documents/crossfade-<case>.csv; the CI script
//  reconstructs the audible mix from that (RMS, Goertzel, gaps, jumps).
//

#if DEBUG
import Foundation
import QuartzCore
import UIKit
import Libmpv

@MainActor
enum CrossfadeTestHarness {
    static func runIfRequested() {
        guard let testCase = TestMode.crossfadeCase else { return }
        Task { await run(testCase) }
    }

    private static func run(_ testCase: String) async {
        let log = Log.player
        log.info("XFTEST start case=\(testCase)")
        if testCase == "pip" {
            await LyricsPiPCase.run()
            return
        }
        if testCase == "pulse" {
            await BassPulseVideoCase.run()
            return
        }
        if testCase == "filter" {
            let report = await Task.detached { CrossfadeFilterProbe.run() }.value
            let documents = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
            try? report.write(to: documents.appendingPathComponent("crossfade-filter.txt"), atomically: true, encoding: .utf8)
            try? "done".write(to: documents.appendingPathComponent("crossfade-filter.done"), atomically: true, encoding: .utf8)
            log.info("XFTEST done case=filter")
            return
        }
        // Give mpv a moment to come up.
        try? await Task.sleep(for: .seconds(3))

        let tmp = FileManager.default.temporaryDirectory
        // 60 s: the engine needs duration > 2 × fade + 20 (10 s fade → 40).
        let length = 60.0
        let tones: [(id: String, freq: Double)] = [("xf-a", 440), ("xf-b", 660), ("xf-c", 880)]
        for tone in tones {
            let url = tmp.appendingPathComponent("\(tone.id).wav")
            TestMode.writeSine(to: url, frequency: tone.freq, seconds: length)
            TestMode.localOverride[tone.id] = url
        }

        let settings = SettingsStore.shared
        let fade: Double
        switch testCase {
        case "fade10": fade = 10
        case "off": fade = 0
        default: fade = 3
        }
        settings.crossfadeSeconds = fade
        settings.gaplessPlayback = false
        settings.audioNormalization = false
        settings.playerVolume = 1
        settings.sleepFadeSeconds = 0

        let songs = tones.map { tone in
            SongItem(videoId: tone.id, title: "Test \(Int(tone.freq)) Hz", artists: [YTArtist(name: "Resona Test", id: nil)],
                     duration: Int(length), thumbnailUrl: nil, isExplicit: false, musicVideoType: nil)
        }
        PlaybackQueue.play(songs, startIndex: 0, log: log, context: "XFTEST")

        // Wait for the first song, then jump close to the crossfade point.
        let np = NowPlaying.shared
        let player = PlayerController.shared
        for _ in 0..<200 where !(np.videoId == "xf-a" && player.currentTime > 0.2) {
            try? await Task.sleep(for: .milliseconds(50))
        }
        let swapAt = length - fade - 2.5
        let startAt = max(0, (fade > 0 ? swapAt : length) - 6)
        player.seek(to: startAt)
        try? await Task.sleep(for: .milliseconds(300))

        // Sample both instances every 10 ms.
        var rows: [String] = ["t,slot,active,file,pos,volume,paused,idle,videoId"]
        var events: [String] = []
        let start = CACurrentMediaTime()
        var actionDone = false
        var pausedAt: Double?
        let duration: Double = fade > 0 ? (6 + fade + 2.5 + 10) : 18
        while CACurrentMediaTime() - start < duration {
            let t = CACurrentMediaTime() - start
            for probe in player.probeInstances() {
                let file = URL(fileURLWithPath: probe.path).lastPathComponent
                rows.append(String(format: "%.3f,%@,%d,%@,%.4f,%.2f,%d,%d,%@",
                                   t, probe.slot, probe.active ? 1 : 0, file, probe.position, probe.volume,
                                   probe.paused ? 1 : 0, probe.idle ? 1 : 0, np.videoId ?? ""))
            }
            // Actions in the middle of the fade (it starts as soon as the new
            // song runs, ~0.1 s after the swap).
            if !actionDone, np.videoId == "xf-b", player.currentTime > 1.5 {
                if testCase == "skip" {
                    events.append(String(format: "%.3f,skip", t))
                    np.playNext()
                    actionDone = true
                } else if testCase == "pause" {
                    events.append(String(format: "%.3f,pause", t))
                    player.setPaused(true)
                    actionDone = true
                    pausedAt = t
                }
            }
            if let since = pausedAt, t - since >= 2 {
                events.append(String(format: "%.3f,resume", t))
                player.setPaused(false)
                pausedAt = nil
            }
            try? await Task.sleep(for: .milliseconds(10))
        }

        let documents = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        let csv = documents.appendingPathComponent("crossfade-\(testCase).csv")
        let meta = documents.appendingPathComponent("crossfade-\(testCase).events")
        try? rows.joined(separator: "\n").write(to: csv, atomically: true, encoding: .utf8)
        try? (["case=\(testCase)", "fade=\(fade)", "start=\(startAt)", "length=\(length)"] + events).joined(separator: "\n")
            .write(to: meta, atomically: true, encoding: .utf8)
        log.info("XFTEST done case=\(testCase) rows=\(rows.count) file=\(csv.path)")
        try? "done".write(to: documents.appendingPathComponent("crossfade-\(testCase).done"), atomically: true, encoding: .utf8)
    }
}
/// Round 16: decodes sine tones through a silent mpv instance (ao=pcm) with the
/// crossfade filter and measures the level, so the CI shows whether MPVKit's FFmpeg
/// accepts the filter, attenuates as computed and takes the runtime cutoff command.
enum CrossfadeFilterProbe {
    nonisolated static func run() -> String {
        let tmp = FileManager.default.temporaryDirectory
        var lines = ["# Crossfade filter probe (firequalizer in MPVKit)", "",
                     "| case | tone | measured | expected | ok |", "|---|---|---|---|---|"]
        var allOK = true
        func tone(_ hz: Double) -> URL {
            let url = tmp.appendingPathComponent("xf-probe-\(Int(hz)).wav")
            // Long enough that mpv cannot have decoded (and filtered) everything before
            // the af-command arrives.
            TestMode.writeSine(to: url, frequency: hz, seconds: 12, rate: 48_000)
            return url
        }
        let cases: [(String, CrossfadeFilter?, CrossfadeFilter?, Double)] = [
            ("rise start (LP 20 kHz)", CrossfadeFilter(kind: .lowPass, hertz: 20_000), nil, 3_000),
            ("rise end (LP 650 Hz)", CrossfadeFilter(kind: .lowPass, hertz: 650), nil, 3_000),
            ("filter end (HP 1.2 kHz)", CrossfadeFilter(kind: .highPass, hertz: 1_200), nil, 100),
            ("af-command LP 20 kHz → 650 Hz", CrossfadeFilter(kind: .lowPass, hertz: 20_000),
             CrossfadeFilter(kind: .lowPass, hertz: 650), 3_000)
        ]
        // One retry when a run produced no audio file at all (seen once in CI).
        func measure(_ hz: Double, _ filter: CrossfadeFilter?, _ command: CrossfadeFilter?) -> (db: Double, error: String?) {
            let first = level(source: tone(hz).path, filter: filter, command: command)
            return first.db.isFinite ? first : level(source: tone(hz).path, filter: filter, command: command)
        }
        let reference = measure(3_000, nil, nil)
        let referenceLow = measure(100, nil, nil)
        lines.append("| no filter | 3000 Hz | \(fmt(reference.db)) dB | – | \(reference.db.isFinite ? "✓" : "✗") |")
        for (name, filter, command, hz) in cases {
            let result = measure(hz, filter, command)
            let base = hz == 100 ? referenceLow.db : reference.db
            let effective = command ?? filter
            let expected = effective.map { $0.gainDB(at: hz) } ?? 0
            let measured = result.db - base
            let ok = result.error == nil && abs(measured - expected) <= 3
            allOK = allOK && ok
            lines.append("| \(name) | \(Int(hz)) Hz | \(fmt(measured)) dB\(result.error.map { " (\($0))" } ?? "") | \(fmt(expected)) dB | \(ok ? "✓" : "✗") |")
        }
        lines.append("")
        lines.append(allOK ? "**Result: OK** – firequalizer works as the crossfade low-/high-pass."
                           : "**Result: FAILED** – see the rows marked ✗.")
        return lines.joined(separator: "\n") + "\n"
    }

    private static func fmt(_ value: Double) -> String { String(format: "%.1f", value) }

    /// RMS level (dBFS) of the decoded file, without the first second (filter start-up,
    /// audio decoded before a command).
    private static func level(source: String, filter: CrossfadeFilter?, command: CrossfadeFilter?) -> (db: Double, error: String?) {
        let file = FileManager.default.temporaryDirectory.appendingPathComponent("xf-probe-\(UUID().uuidString).raw")
        defer { try? FileManager.default.removeItem(at: file) }
        guard let mpv = mpv_create() else { return (-.infinity, "mpv_create") }
        var options: [(String, String)] = [
            ("vo", "null"), ("vid", "no"), ("audio-display", "no"),
            ("ao", "pcm"), ("ao-pcm-file", file.path), ("ao-pcm-waveheader", "no"),
            ("audio-channels", "mono"), ("audio-samplerate", "48000"), ("audio-format", "s16"),
            // idle=once, not no: with libmpv the core quits if the playlist is still empty
            // when it first looks (race with loadfile) - no audio, only MPV_EVENT_SHUTDOWN.
            ("keep-open", "no"), ("idle", "once"), ("msg-level", "all=warn")
        ]
        if let filter { options.append(("af", filter.mpvFilterSpec)) }
        if command != nil { options.append(("pause", "yes")) }
        for (name, value) in options { mpv_set_option_string(mpv, name, value) }
        guard mpv_initialize(mpv) >= 0 else { mpv_destroy(mpv); return (-.infinity, "mpv_initialize") }
        _ = ["loadfile", source, "replace"].withUnsafeCArg { mpv_command(mpv, $0) }
        var error: String?
        var commandSent = command == nil
        let started = Date()
        loop: while Date().timeIntervalSince(started) < 60 {
            guard let event = mpv_wait_event(mpv, 0.5) else { continue }
            if !commandSent, Date().timeIntervalSince(started) > 8 {
                // Never stay paused: report it and decode the rest unchanged.
                commandSent = true
                error = error ?? "no playback-restart for af-command"
                mpv_set_property_string(mpv, "pause", "no")
            }
            switch event.pointee.event_id {
            case MPV_EVENT_PLAYBACK_RESTART:
                // Only now does the lavfi graph exist: a command sent earlier (audio reconfig)
                // is accepted but lost when mpv builds the graph from the option string.
                if !commandSent, let command {
                    usleep(300_000)
                    let rc = ["af-command", "xfade", "gain", command.gainExpression, "firequalizer"].withUnsafeCArg { mpv_command(mpv, $0) }
                    commandSent = true
                    error = rc < 0 ? "af-command: \(String(cString: mpv_error_string(rc)))" : nil
                    mpv_set_property_string(mpv, "pause", "no")
                }
            case MPV_EVENT_END_FILE:
                if let data = event.pointee.data?.assumingMemoryBound(to: mpv_event_end_file.self),
                   data.pointee.reason != MPV_END_FILE_REASON_EOF {
                    error = error ?? "end-file reason \(data.pointee.reason.rawValue)"
                }
                break loop
            case MPV_EVENT_SHUTDOWN:
                break loop
            default:
                continue
            }
        }
        if filter != nil, error == nil,
           let af = mpv_get_property_string(mpv, "af") {
            if !String(cString: af).contains("firequalizer") { error = "filter missing from af" }
            mpv_free(af)
        }
        mpv_terminate_destroy(mpv)
        guard let data = try? Data(contentsOf: file), data.count > 48_000 * 2 * 8 else {
            let bytes = (try? Data(contentsOf: file))?.count ?? -1
            return (-.infinity, error ?? "no audio, \(bytes) bytes")
        }
        // Command cases: only the second half (audio decoded ahead before the command
        // still has the old curve); otherwise without the first second (start-up).
        let skip = command == nil ? 48_000 : 48_000 * 6
        let samples = data.withUnsafeBytes { Array($0.bindMemory(to: Int16.self)) }.dropFirst(skip)
        let power = samples.reduce(0.0) { $0 + Double($1) * Double($1) } / Double(max(1, samples.count))
        return (10 * log10(max(power, 1e-12) / (32_768.0 * 32_768.0)), error)
    }
}
/// Round 16: bass pulse in the simulator video. A test song with irregular, invented
/// 60 Hz kicks plays with the pulse on and the full player open; the CI script records
/// the simulator screen. A DEBUG marker (top left, see PlayerBackground) flips every
/// 0.25 s of media time, so the video can be mapped to the song position exactly.
/// The kick times go to Documents/crossfade-pulse.kicks.
@MainActor
enum BassPulseVideoCase {
    static func run() async {
        let log = Log.player
        try? await Task.sleep(for: .seconds(3))
        let url = FileManager.default.temporaryDirectory.appendingPathComponent("pulse-kicks.wav")
        let kicks = writeKicks(to: url, seconds: 40)
        TestMode.localOverride["pulse-kicks"] = url

        let settings = SettingsStore.shared
        settings.crossfadeSeconds = 0
        settings.playerBassPulse = true
        settings.playerBackgroundStyle = .dynamic
        settings.playerVolume = 1
        let song = SongItem(videoId: "pulse-kicks", title: "Pulse test", artists: [YTArtist(name: "Resona Test", id: nil)],
                            duration: 40, thumbnailUrl: nil, isExplicit: false, musicVideoType: nil)
        PlaybackQueue.play([song], startIndex: 0, log: log, context: "PULSETEST")
        // expandPlayer() does nothing until the mini player is up.
        for _ in 0..<50 where !NowPlaying.shared.isBarPresented {
            try? await Task.sleep(for: .milliseconds(100))
        }
        try? await Task.sleep(for: .milliseconds(500))
        AppRouter.shared.expandPlayer()
        log.info("XFTEST pulse player expanded bar=\(NowPlaying.shared.isBarPresented)")
        let documents = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        try? kicks.map { String(format: "%.3f", $0) }.joined(separator: "\n")
            .write(to: documents.appendingPathComponent("crossfade-pulse.kicks"), atomically: true, encoding: .utf8)
        // Timeline decode + 25 s of playback.
        // Also sample the pulse level the background reads (media time, level), so the run
        // shows directly whether the level peaks on the kicks.
        var samples: [String] = []
        let start = CACurrentMediaTime()
        while CACurrentMediaTime() - start < 32 {
            let now = PlaybackClock.shared.now()
            samples.append(String(format: "%.3f %.3f", now, BassPulse.shared.level(for: "pulse-kicks", at: now)))
            try? await Task.sleep(for: .milliseconds(20))
        }
        try? samples.joined(separator: "\n")
            .write(to: documents.appendingPathComponent("crossfade-pulse.levels"), atomically: true, encoding: .utf8)
        let ready = BassPulse.shared.timeline(for: "pulse-kicks") != nil
        log.info("XFTEST done case=pulse timeline=\(ready) pulse=\(settings.playerBassPulse) style=\(settings.playerBackgroundStyle.effective) playing=\(NowPlaying.shared.isPlaying) lowPower=\(ProcessInfo.processInfo.isLowPowerModeEnabled)")
        try? "timeline=\(ready)\n".write(to: documents.appendingPathComponent("crossfade-pulse.done"), atomically: true, encoding: .utf8)
    }

    /// Quiet 60 Hz bed with 120 ms kicks at irregular (seeded) gaps of 0.35–1.2 s.
    static func writeKicks(to url: URL, seconds: Double, rate: Int = 11_025) -> [Double] {
        var kicks: [Double] = []
        var seed: UInt64 = 0x5EED
        var t = 1.0
        while t < seconds - 1 {
            kicks.append(t)
            seed = seed &* 6364136223846793005 &+ 1442695040888963407
            t += 0.35 + Double(seed >> 33) / Double(1 << 31) * 0.85
        }
        let count = Int(Double(rate) * seconds)
        var samples = [Int16](repeating: 0, count: count)
        var k = 0
        for i in 0..<count {
            let time = Double(i) / Double(rate)
            while k + 1 < kicks.count, time >= kicks[k + 1] { k += 1 }
            let since = time - kicks[k]
            let kick = since >= 0 && since < 0.12 ? 0.9 * exp(-since * 12) : 0
            let amp = 0.06 + kick
            samples[i] = Int16(max(-1, min(1, amp * sin(2 * Double.pi * 60 * time))) * 32767)
        }
        var data = Data()
        func append<T>(_ value: T) { withUnsafeBytes(of: value) { data.append(contentsOf: $0) } }
        data.append(contentsOf: Array("RIFF".utf8)); append(UInt32(36 + count * 2).littleEndian)
        data.append(contentsOf: Array("WAVEfmt ".utf8)); append(UInt32(16).littleEndian)
        append(UInt16(1).littleEndian); append(UInt16(1).littleEndian)
        append(UInt32(rate).littleEndian); append(UInt32(rate * 2).littleEndian)
        append(UInt16(2).littleEndian); append(UInt16(16).littleEndian)
        data.append(contentsOf: Array("data".utf8)); append(UInt32(count * 2).littleEndian)
        samples.withUnsafeBytes { data.append(contentsOf: $0) }
        try? data.write(to: url)
        return kicks
    }
}
/// Round 16: lyrics in Picture in Picture. Plays a placeholder song (invented lyrics,
/// 4 s per line), starts PiP and counts rendered frames and CPU time for 20 s — the
/// renderer should draw once per line/word change, not per screen frame.
/// Writes Documents/crossfade-pip.txt and a sample frame crossfade-pip.png.
@MainActor
enum LyricsPiPCase {
    static func run() async {
        let log = Log.player
        let documents = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask)[0]
        var report: [String] = ["## Lyrics PiP", "", "supported: \(LyricsPiP.isSupported)"]
        try? await Task.sleep(for: .seconds(3))
        let song = SongItem(videoId: "uitest-1", title: "Testtitel 01", artists: [YTArtist(name: "Testband", id: nil)],
                            duration: 180, thumbnailUrl: nil, isExplicit: false, musicVideoType: nil)
        PlaybackQueue.play([song], startIndex: 0, log: log, context: "PIPTEST")
        for _ in 0..<100 where !(NowPlaying.shared.isPlaying && PlayerController.shared.currentTime > 0.5) {
            try? await Task.sleep(for: .milliseconds(100))
        }
        // Warm-up: the first ~20 s after the song starts cost about twice the CPU (buffering,
        // bass-pulse decode), whichever phase came first - measure both phases warm.
        try? await Task.sleep(for: .seconds(25))
        let pip = LyricsPiP.shared
        for _ in 0..<50 where !pip.isPossible { try? await Task.sleep(for: .milliseconds(100)) }
        report.append("possible: \(pip.isPossible)")
        pip.start()
        for _ in 0..<50 where !pip.isActive { try? await Task.sleep(for: .milliseconds(100)) }
        report.append("active after start: \(pip.isActive)")
        let cpuBefore = cpuSeconds()
        let framesBefore = pip.framesRendered
        try? await Task.sleep(for: .seconds(20))
        let frames = pip.framesRendered - framesBefore
        let cpu = cpuSeconds() - cpuBefore
        report.append(String(format: "frames in 20 s: %d (%.1f/s; a frame loop would be 1200)", frames, Double(frames) / 20))
        report.append(String(format: "app CPU time in 20 s: %.2f s (%.1f %% of one core, whole app incl. mpv)", cpu, cpu / 20 * 100))
        pip.stop()
        // Baseline afterwards (warm, song already buffered): the same playback for 20 s without PiP.
        try? await Task.sleep(for: .seconds(2))
        let baseStart = cpuSeconds()
        try? await Task.sleep(for: .seconds(20))
        let baseline = cpuSeconds() - baseStart
        report.append(String(format: "app CPU time in 20 s without PiP (afterwards): %.2f s (%.1f %% of one core)", baseline, baseline / 20 * 100))
        // Sample frame of the current state (placeholder lyrics, CI artifact only — never in docs/).
        let lines = LiveLyricsTimeline.build(await LyricsService.shared.currentLines(videoId: "uitest-1"))
        let state = LiveLyricsTimeline.state(lines, time: PlaybackClock.shared.now())
        let image = LyricsPiPRenderer.image(state: state, title: "Testtitel 01", artist: "Testband")
        try? image.pngData()?.write(to: documents.appendingPathComponent("crossfade-pip.png"))
        report.append("lines: \(lines.count), estimated words in line 1: \(lines.first?.words.count ?? 0)")
        try? report.joined(separator: "\n").write(to: documents.appendingPathComponent("crossfade-pip.txt"), atomically: true, encoding: .utf8)
        try? "done".write(to: documents.appendingPathComponent("crossfade-pip.done"), atomically: true, encoding: .utf8)
        log.info("XFTEST done case=pip")
    }

    private static func cpuSeconds() -> Double {
        var usage = rusage()
        getrusage(RUSAGE_SELF, &usage)
        return Double(usage.ru_utime.tv_sec + usage.ru_stime.tv_sec) + Double(usage.ru_utime.tv_usec + usage.ru_stime.tv_usec) / 1e6
    }
}
#endif

