//
//  LiveLyricsTimelineTests.swift
//  ResonaTests
//
//  Round 16: same cases as Android's LiveLyricsTimelineTest. Invented placeholder lines only.
//

import XCTest
@testable import Trop

final class LiveLyricsTimelineTests: XCTestCase {
    private let source: [LyricLine] = [
        LyricLine(text: "Platzhalter eins zwei", startTime: 1, words: [
            LyricWord(text: "Platzhalter ", start: 1.0, end: 1.6),
            LyricWord(text: "eins ", start: 1.6, end: 2.0),
            LyricWord(text: "zwei", start: 2.0, end: 2.5),
        ]),
        LyricLine(text: "", startTime: 4),
        LyricLine(text: "Testzeile drei vier", startTime: 6),
        LyricLine(text: "Ende der Probe", startTime: 9),
    ]

    func testBuildsLinesWithSourceAndEstimatedWords() {
        let lines = LiveLyricsTimeline.build(source)
        XCTAssertEqual(lines.map(\.start), [1, 6, 9])
        XCTAssertEqual(lines[0].words.map(\.start), [1.0, 1.6, 2.0])
        let estimated = lines[1].words
        XCTAssertEqual(estimated.map(\.text).joined().trimmingCharacters(in: .whitespaces), "Testzeile drei vier")
        XCTAssertEqual(estimated.first?.start ?? -1, 6, accuracy: 0.001)
        XCTAssertTrue(zip(estimated, estimated.dropFirst()).allSatisfy { $0.start < $1.start })
        XCTAssertLessThanOrEqual(estimated.last?.end ?? 99, 9)
    }

    func testUnsyncedTextGivesNothing() {
        XCTAssertTrue(LiveLyricsTimeline.build([LyricLine(text: "Nur Text ohne Zeiten", startTime: nil)]).isEmpty)
        XCTAssertTrue(LiveLyricsTimeline.build([]).isEmpty)
    }

    func testLineWordAndNextChange() {
        let lines = LiveLyricsTimeline.build(source)
        XCTAssertEqual(LiveLyricsTimeline.lineAt(lines, time: 0.5), -1)
        XCTAssertEqual(LiveLyricsTimeline.nextChange(lines, time: 0.5), 1)
        let s = LiveLyricsTimeline.state(lines, time: 1.7)
        XCTAssertEqual(s.lineIndex, 0)
        XCTAssertEqual(s.wordIndex, 1)
        XCTAssertEqual(s.next?.text, "Testzeile drei vier")
        XCTAssertEqual(LiveLyricsTimeline.nextChange(lines, time: 1.7), 2.0)
        XCTAssertEqual(LiveLyricsTimeline.nextChange(lines, time: 3), 6)
        XCTAssertNil(LiveLyricsTimeline.nextChange(lines, time: 60))
    }

    func testSleepIsBoundedAndFollowsRate() {
        XCTAssertEqual(LiveLyricsTimeline.sleep(time: 1, next: 1.5, rate: 1), 0.5, accuracy: 1e-9)
        XCTAssertEqual(LiveLyricsTimeline.sleep(time: 1, next: 1.5, rate: 2), 0.25, accuracy: 1e-9)
        XCTAssertEqual(LiveLyricsTimeline.sleep(time: 1, next: 1.001, rate: 1), LiveLyricsTimeline.minSleep)
        XCTAssertEqual(LiveLyricsTimeline.sleep(time: 1, next: 60, rate: 1), LiveLyricsTimeline.maxSleep)
        XCTAssertEqual(LiveLyricsTimeline.sleep(time: 1, next: nil, rate: 1), LiveLyricsTimeline.maxSleep)
    }
}
