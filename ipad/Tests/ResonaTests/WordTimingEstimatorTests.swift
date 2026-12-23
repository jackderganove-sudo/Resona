//
//  WordTimingEstimatorTests.swift
//  ResonaTests
//
//  Estimated word timing and word style curves (round 15). Invented
//  placeholder words only; same cases as Android's WordTimingEstimatorTest.kt.
//

import XCTest
@testable import Trop

final class WordTimingEstimatorTests: XCTestCase {
    private func assertWord(_ w: WordTimingEstimator.Word, _ start: Double, _ end: Double, file: StaticString = #filePath, line: UInt = #line) {
        XCTAssertEqual(w.start, start, accuracy: 1e-3, "start of '\(w.text)'", file: file, line: line)
        XCTAssertEqual(w.end, end, accuracy: 1e-3, "end of '\(w.text)'", file: file, line: line)
    }

    func testSyllablesWeightWords() {
        let words = WordTimingEstimator.estimate(text: "lantern light", start: 10, nextStart: 20)
        XCTAssertEqual(words.count, 2)
        assertWord(words[0], 10, 10.7)
        assertWord(words[1], 10.7, 11.05)
    }

    func testPunctuationAddsPause() {
        let words = WordTimingEstimator.estimate(text: "rain, falls", start: 10, nextStart: 11)
        assertWord(words[0], 10, 10.35)
        assertWord(words[1], 10.525, 10.875)
    }

    func testExplicitEndIsFilledExactly() {
        let words = WordTimingEstimator.estimate(text: "lantern light", start: 10, end: 12)
        assertWord(words[0], 10, 11.3333)
        assertWord(words[1], 11.3333, 12)
    }

    func testShortGapCompresses() {
        let words = WordTimingEstimator.estimate(text: "lantern light", start: 10, nextStart: 10.5)
        XCTAssertEqual(words.last!.end, 10.46, accuracy: 1e-6)
        XCTAssertEqual(words[0].end, 10.3067, accuracy: 1e-3)
    }

    func testCJKCharactersAreOwnWords() {
        let words = WordTimingEstimator.estimate(text: "灯火通明", start: 0, nextStart: 10)
        XCTAssertEqual(words.count, 4)
        for (i, w) in words.enumerated() { assertWord(w, Double(i) * 0.35, Double(i + 1) * 0.35) }
    }

    func testSyllableCounts() {
        XCTAssertEqual(WordTimingEstimator.syllables("Liebe"), 2)
        XCTAssertEqual(WordTimingEstimator.syllables("Sonnenschein"), 3)
        XCTAssertEqual(WordTimingEstimator.syllables("2026"), 2)
        XCTAssertEqual(WordTimingEstimator.syllables("—"), 0)
        XCTAssertEqual(WordTimingEstimator.syllables("rhythm"), 1)
    }

    func testTokenizeKeepsText() {
        let text = "Hello 世界, test"
        let tokens = WordTimingEstimator.tokenize(text)
        XCTAssertEqual(tokens, ["Hello ", "世", "界, ", "test"])
        XCTAssertEqual(tokens.joined(), text)
        XCTAssertTrue(WordTimingEstimator.tokenize("").isEmpty)
        XCTAssertTrue(WordTimingEstimator.estimate(text: "", start: 1).isEmpty)
    }

    func testWordsAreMonotonic() {
        let words = WordTimingEstimator.estimate(text: "over the hills, far — away again.", start: 5, nextStart: 9)
        var t = 5.0
        for w in words {
            XCTAssertGreaterThanOrEqual(w.start, t - 1e-6)
            XCTAssertGreaterThanOrEqual(w.end, w.start)
            t = w.end
        }
        XCTAssertLessThanOrEqual(words.last!.end, 5 + 4 * 0.92 + 1e-6)
    }

    func testRealWordTimesWin() {
        let real = [LyricWord(text: "fol", start: 1, end: 1.2), LyricWord(text: "low", start: 1.2, end: 2)]
        let line = LyricLine(text: "follow", startTime: 1, words: real)
        XCTAssertEqual(KaraokeTiming.words(for: line, nextStart: 5), real)
    }

    func testLineSyncedLinesAreEstimated() {
        let line = LyricLine(text: "lantern light", startTime: 10)
        let words = KaraokeTiming.words(for: line, nextStart: 20)
        XCTAssertEqual(words.map(\.text), ["lantern ", "light"])
        XCTAssertEqual(words[1].end, 11.05, accuracy: 1e-3)
    }

    func testGlowFlashesAndEndsWithTheWord() {
        XCTAssertEqual(LyricsWordCurves.glow(time: 0.99, start: 1, end: 2), 0)
        XCTAssertEqual(LyricsWordCurves.glow(time: 1.04, start: 1, end: 2), 0.5, accuracy: 1e-9)
        XCTAssertEqual(LyricsWordCurves.glow(time: 1.08, start: 1, end: 2), 1, accuracy: 1e-9)
        // Decays to calm white…
        XCTAssertLessThan(LyricsWordCurves.glow(time: 1.6, start: 1, end: 2), 0.1)
        // …and is exactly 0 from the end on (no afterglow).
        XCTAssertEqual(LyricsWordCurves.glow(time: 2, start: 1, end: 2), 0)
        XCTAssertEqual(LyricsWordCurves.glow(time: 2.5, start: 1, end: 2), 0)
    }

    func testBounceAndWaveLift() {
        XCTAssertEqual(LyricsWordCurves.lift(.bounce, elapsed: 0), 0)
        XCTAssertGreaterThan(LyricsWordCurves.lift(.bounce, elapsed: 0.2), 0.05)
        XCTAssertEqual(LyricsWordCurves.lift(.bounce, elapsed: 0.42), 0)
        XCTAssertEqual(LyricsWordCurves.lift(.wave, elapsed: 0.14), 0.08, accuracy: 1e-9)
        XCTAssertEqual(LyricsWordCurves.lift(.wave, elapsed: 0.7), 0)
        XCTAssertEqual(LyricsWordCurves.lift(.fill, elapsed: 0.2), 0)
        XCTAssertEqual(LyricsWordCurves.lift(.glow, elapsed: 0.2), 0)
    }
}

/// Offscreen render cost per word style (simulator; numbers go into the log
/// as "R15BENCH" and into docs/progress-runde15.md).
@MainActor
final class KaraokeRenderBenchTests: XCTestCase {
    func testRenderCostPerStyle() {
        _ = KaraokeRenderBench.averageFrameMs(style: .fill, frames: 10) // warm-up
        for style in LyricsWordStyle.allCases {
            let ms = KaraokeRenderBench.averageFrameMs(style: style)
            print(String(format: "R15BENCH style=%@ avg_frame_ms=%.2f", style.rawValue, ms))
            // Generous bound: catches a style that is far out of line, not CI noise.
            XCTAssertLessThan(ms, 100, "\(style.rawValue) render cost")
        }
    }
}
