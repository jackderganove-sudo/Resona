//
//  LyricsEditModelTests.swift
//  ResonaTests
//
//  Lyrics editor model (round 15). Invented placeholder lines only; same
//  cases as Android's LyricsEditModelTest.kt.
//

import XCTest
@testable import Trop

final class LyricsEditModelTests: XCTestCase {
    private let lineLRC = "[00:01.00]paper moon\n[00:03.50]quiet river"
    private let wordLRC = "[00:01.00]<00:01.00>pa<00:01.20>per <00:01.50>moon<00:02.00>\n[00:03.50]<00:03.50>quiet <00:04.00>river<00:04.60>"

    func testLoadsLineAndWordLRC() {
        let lines = LyricsEditModel.fromLyrics(lineLRC)
        XCTAssertEqual(lines.map(\.text), ["paper moon", "quiet river"])
        XCTAssertEqual(lines.map(\.startMs), [1000, 3500])
        XCTAssertNil(lines[0].words)

        let words = LyricsEditModel.fromLyrics(wordLRC)
        XCTAssertEqual(words[0].text, "paper moon")
        XCTAssertEqual(words[0].words?.map(\.text), ["pa", "per ", "moon"])
        XCTAssertEqual(words[0].words?.map(\.startMs), [1000, 1200, 1500])
        XCTAssertEqual(words[0].words?.last?.endMs, 2000)
    }

    func testLRCRoundTrip() {
        XCTAssertEqual(LyricsEditModel.toLRC(LyricsEditModel.fromLyrics(lineLRC)), lineLRC)
        XCTAssertEqual(LyricsEditModel.toLRC(LyricsEditModel.fromLyrics(wordLRC)), wordLRC)
    }

    func testPlainTextStaysPlain() {
        let lines = LyricsEditModel.fromLyrics("paper moon\nquiet river")
        XCTAssertEqual(lines.map(\.startMs), [nil, nil])
        XCTAssertEqual(LyricsEditModel.toLRC(lines), "paper moon\nquiet river")
    }

    func testSplitAndMerge() {
        let plain = [EditLine("lantern light over")]
        let split = LyricsEditModel.split(plain, 0, beforeWord: 1)
        XCTAssertEqual(split.map(\.text), ["lantern", "light over"])
        XCTAssertNil(split[1].startMs)
        XCTAssertEqual(LyricsEditModel.merge(split, 0), plain)

        let timed = LyricsEditModel.fromLyrics(wordLRC)
        let s = LyricsEditModel.split(timed, 0, beforeWord: 2)
        XCTAssertEqual(s.map(\.text), ["paper", "moon", "quiet river"])
        XCTAssertEqual(s[1].startMs, 1500)
        XCTAssertEqual(s[0].words?.map(\.text), ["pa", "per"])
        let m = LyricsEditModel.merge(s, 0)
        XCTAssertEqual(m[0].text, "paper moon")
        XCTAssertEqual(m[0].words?.map(\.text), ["pa", "per ", "moon"])
        XCTAssertEqual(LyricsEditModel.split(timed, 0, beforeWord: 0), timed)
        XCTAssertEqual(LyricsEditModel.split(timed, 0, beforeWord: 3), timed)
    }

    func testDeleteAndInsert() {
        let lines = LyricsEditModel.fromLyrics(lineLRC)
        XCTAssertEqual(LyricsEditModel.delete(lines, 0).map(\.text), ["quiet river"])
        let inserted = LyricsEditModel.insertAfter(lines, 0, text: "new line")
        XCTAssertEqual(inserted.map(\.text), ["paper moon", "new line", "quiet river"])
        XCTAssertNil(inserted[1].startMs)
    }

    func testStampLineMovesWords() {
        let moved = LyricsEditModel.stampLine(LyricsEditModel.fromLyrics(wordLRC), 0, 1300)
        XCTAssertEqual(moved[0].startMs, 1300)
        XCTAssertEqual(moved[0].words?.map(\.startMs), [1300, 1500, 1800])
        XCTAssertEqual(moved[0].words?.last?.endMs, 2300)
    }

    func testTapWordsInRhythm() {
        var lines = [EditLine("lantern light", 500)]
        lines = LyricsEditModel.stampWord(lines, 0, 0, 1000)
        lines = LyricsEditModel.stampWord(lines, 0, 1, 1400)
        lines = LyricsEditModel.endLastWord(lines, 0, 1900)
        XCTAssertEqual(lines[0].startMs, 1000)
        XCTAssertEqual(lines[0].words, [EditWord("lantern ", 1000, 1400), EditWord("light", 1400, 1900)])
        XCTAssertEqual(LyricsEditModel.toLRC(lines), "[00:01.00]<00:01.00>lantern <00:01.40>light<00:01.90>")
    }

    func testNudgeByTenMilliseconds() {
        let lines = LyricsEditModel.fromLyrics(wordLRC)
        XCTAssertEqual(LyricsEditModel.nudgeLine(lines, 0, LyricsEditModel.nudgeMs)[0].startMs, 1010)
        let w = LyricsEditModel.nudgeWord(lines, 0, 1, -LyricsEditModel.nudgeMs)[0].words!
        XCTAssertEqual(w[1].startMs, 1190)
        XCTAssertEqual(w[0].endMs, 1190)
        XCTAssertEqual(LyricsEditModel.nudgeLine([EditLine("a", 5)], 0, -10)[0].startMs, 0)
    }

    func testSetTextKeepsWordTimesWhenCountMatches() {
        let lines = LyricsEditModel.fromLyrics("[00:03.50]<00:03.50>quiet <00:04.00>river<00:04.60>")
        let same = LyricsEditModel.setText(lines, 0, "silent river")
        XCTAssertEqual(same[0].words?.map(\.startMs), [3500, 4000])
        XCTAssertEqual(same[0].words?.map(\.text), ["silent ", "river"])
        let other = LyricsEditModel.setText(lines, 0, "a silent river")
        XCTAssertNil(other[0].words)
        XCTAssertEqual(other[0].startMs, 3500)
    }

    func testMissingTimesAreFilledBetweenNeighbours() {
        let lines = [EditLine("a", 1000), EditLine("b"), EditLine("c"), EditLine("d", 4000)]
        XCTAssertEqual(LyricsEditModel.fillMissingTimes(lines).map(\.startMs), [1000, 2000, 3000, 4000])
        XCTAssertEqual(LyricsEditModel.fillMissingTimes([EditLine("a", 1000), EditLine("b")]).map(\.startMs), [1000, 3000])
    }

    func testActiveLineAndWordForPreview() {
        let lines = LyricsEditModel.fromLyrics(wordLRC)
        XCTAssertEqual(LyricsEditModel.activeLine(lines, 500), -1)
        XCTAssertEqual(LyricsEditModel.activeLine(lines, 1600), 0)
        XCTAssertEqual(LyricsEditModel.activeLine(lines, 9000), 1)
        XCTAssertEqual(LyricsEditModel.activeWord(lines[0], 1600), 2)
        XCTAssertEqual(LyricsEditModel.outOfOrder([EditLine("a", 2000), EditLine("b", 1000), EditLine("c", 3000)]), [1])
    }

    func testTTMLRoundTrip() {
        let lines = LyricsEditModel.fromLyrics(wordLRC)
        let ttml = LyricsEditModel.toTTML(lines, durationMs: 10_000)
        XCTAssertTrue(ttml.contains(#"<p begin="00:00:01.000" end="00:00:02.000">"#))
        XCTAssertTrue(ttml.contains(#"<span begin="00:00:01.200" end="00:00:01.500">per</span> "#))
        let back = LyricsEditModel.fromLyrics(ttml)
        XCTAssertEqual(back.map(\.text), lines.map(\.text))
        XCTAssertEqual(back.map(\.startMs), lines.map(\.startMs))
        XCTAssertEqual(back[0].words?.map(\.startMs), lines[0].words?.map(\.startMs))

        let lineOnly = LyricsEditModel.toTTML(LyricsEditModel.fromLyrics(lineLRC), durationMs: 10_000)
        XCTAssertEqual(LyricsEditModel.fromLyrics(lineOnly).map(\.startMs), [1000, 3500])
        XCTAssertTrue(LyricsEditModel.toTTML([EditLine("salt & <sea>", 0)]).contains("salt &amp; &lt;sea&gt;"))
    }
}
