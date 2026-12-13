//
//  LiveLyricsTimeline.swift
//  Resona
//
//  Round 16: lyrics outside the app (iPad: Picture in Picture). Same rules as Android's
//  LiveLyricsTimeline: synced lines with word times (from the source, or the round-15
//  estimate), the line/word at a position, and when the next change happens — the PiP
//  renderer sleeps until then instead of drawing every frame.
//

import Foundation

struct LiveWord: Equatable, Sendable {
    /// Keeps its spacing: the words joined give the line back (CJK has none).
    var text: String
    var start: TimeInterval
    var end: TimeInterval
}

struct LiveLine: Equatable, Sendable {
    var start: TimeInterval
    var text: String
    var words: [LiveWord]
}

struct LiveLyricsState: Equatable, Sendable {
    var lineIndex: Int
    var line: LiveLine?
    var next: LiveLine?
    /// −1 = the line has not started singing yet.
    var wordIndex: Int
}

enum LiveLyricsTimeline {
    static let minSleep: TimeInterval = 0.016
    static let maxSleep: TimeInterval = 1.0

    /// Synced, non-empty lines only. Empty = nothing to show.
    static func build(_ lines: [LyricLine]) -> [LiveLine] {
        let synced = lines.compactMap { line -> (TimeInterval, LyricLine)? in
            guard let start = line.startTime, !line.text.trimmingCharacters(in: .whitespaces).isEmpty else { return nil }
            return (start, line)
        }.sorted { $0.0 < $1.0 }
        guard !synced.isEmpty, synced.contains(where: { $0.0 > 0 }) else { return [] }
        return synced.enumerated().map { index, item in
            let (start, line) = item
            let nextStart = index + 1 < synced.count ? synced[index + 1].0 : nil
            let words: [LiveWord]
            if let real = line.words?.filter({ !$0.text.trimmingCharacters(in: .whitespaces).isEmpty }), !real.isEmpty {
                words = real.map { LiveWord(text: $0.text, start: $0.start, end: $0.end) }
            } else {
                words = WordTimingEstimator.estimate(text: line.text, start: start, nextStart: nextStart)
                    .map { LiveWord(text: $0.text, start: $0.start, end: $0.end) }
            }
            return LiveLine(start: start, text: line.text.trimmingCharacters(in: .whitespaces), words: words)
        }
    }

    /// Last line that started at or before `time`; −1 before the first.
    static func lineAt(_ lines: [LiveLine], time: TimeInterval) -> Int {
        var low = 0, high = lines.count - 1
        while low <= high {
            let mid = (low + high) / 2
            if lines[mid].start <= time { low = mid + 1 } else { high = mid - 1 }
        }
        return high
    }

    static func wordAt(_ line: LiveLine, time: TimeInterval) -> Int {
        line.words.lastIndex { $0.start <= time } ?? -1
    }

    /// Next line or word start after `time`; nil = nothing changes any more.
    static func nextChange(_ lines: [LiveLine], time: TimeInterval) -> TimeInterval? {
        let index = lineAt(lines, time: time)
        let nextLine = index + 1 < lines.count ? lines[index + 1].start : nil
        let nextWord = index >= 0 ? lines[index].words.first(where: { $0.start > time })?.start : nil
        return [nextLine, nextWord].compactMap { $0 }.min()
    }

    static func state(_ lines: [LiveLine], time: TimeInterval) -> LiveLyricsState {
        let index = lineAt(lines, time: time)
        let line = index >= 0 ? lines[index] : nil
        return LiveLyricsState(
            lineIndex: index,
            line: line,
            next: index + 1 < lines.count ? lines[index + 1] : nil,
            wordIndex: line.map { wordAt($0, time: time) } ?? -1
        )
    }

    /// Sleep until `next` at playback `rate`; bounded (1 s catches seeks without player events).
    static func sleep(time: TimeInterval, next: TimeInterval?, rate: Double) -> TimeInterval {
        guard let next else { return maxSleep }
        return min(maxSleep, max(minSleep, (next - time) / max(0.1, rate)))
    }
}
