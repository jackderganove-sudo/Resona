//
//  HistoryMixesTests.swift
//  ResonaTests
//
//  Round 18 point 2: offline mixes. Same cases as HistoryMixesTest.kt.
//  Now = Sunday 13 Dec 2026, 21:30 (local = UTC in these tests).
//

import XCTest
@testable import Trop

final class HistoryMixesTests: XCTestCase {
    private var cal: Calendar = {
        var c = Calendar(identifier: .gregorian)
        c.timeZone = TimeZone(identifier: "UTC")!
        return c
    }()

    private func d(_ s: String) -> Date {
        let f = DateFormatter()
        f.locale = Locale(identifier: "en_US_POSIX")
        f.timeZone = TimeZone(identifier: "UTC")
        f.dateFormat = "yyyy-MM-dd'T'HH:mm:ss"
        return f.date(from: s)!
    }

    private var now: Date { d("2026-12-13T21:30:00") }

    private func p(_ id: String, _ time: String, played: Int64 = 200_000, duration: Int64? = 200_000, skipped: Bool = false) -> HistoryMixes.Play {
        HistoryMixes.Play(songId: id, time: d(time), playedMs: played, durationMs: duration, skipped: skipped)
    }

    private func ids(_ prefix: String, _ n: Int) -> [String] { (1...n).map { "\(prefix)\($0)" } }

    func testDayParts() {
        XCTAssertEqual(HistoryMixes.dayPart(hour: 4), .night)
        XCTAssertEqual(HistoryMixes.dayPart(hour: 5), .morning)
        XCTAssertEqual(HistoryMixes.dayPart(hour: 11), .midday)
        XCTAssertEqual(HistoryMixes.dayPart(hour: 17), .afternoon)
        XCTAssertEqual(HistoryMixes.dayPart(hour: 21), .evening)
        XCTAssertEqual(HistoryMixes.dayPart(hour: 22), .night)
    }

    func testHiddenWithLittleHistory() {
        let few = (1...48).map { p("f\($0)", "2026-12-01T10:00:00") } + [p("x", "2026-11-01T10:00:00")]
        XCTAssertTrue(HistoryMixes.compute(few, now: now, calendar: cal).isEmpty)
        let shortSpan = (1...50).map { p("f\($0)", $0 % 2 == 0 ? "2026-12-10T10:00:00" : "2026-12-12T10:00:00") }
        XCTAssertTrue(HistoryMixes.compute(shortSpan, now: now, calendar: cal).isEmpty)
    }

    func testOneYearAgo() throws {
        var plays = ids("y", 8).enumerated().map { i, id in p(id, "2025-12-1\((i % 5) + 1)T18:00:00") }
        plays.append(p("y8", "2025-12-16T18:00:00"))
        plays += [p("bad", "2025-12-13T18:00:00"), p("bad", "2025-12-13T18:05:00", skipped: true), p("bad", "2025-12-13T18:06:00", skipped: true)]
        plays.append(p("late", "2025-12-17T18:00:00"))
        let mix = try XCTUnwrap(HistoryMixes.oneYearAgo(plays, now: now, calendar: cal))
        XCTAssertEqual(mix.kind, .oneYearAgo)
        XCTAssertEqual(mix.date, d("2025-12-13T00:00:00"))
        XCTAssertEqual(mix.songIds.count, 8)
        XCTAssertEqual(mix.songIds.first, "y8")
        XCTAssertFalse(mix.songIds.contains("bad") || mix.songIds.contains("late"))
        XCTAssertNil(HistoryMixes.oneYearAgo(plays.filter { $0.songId != "y1" }, now: now, calendar: cal))
    }

    func testThisTimeWeightsSameWeekday() throws {
        var plays = ids("e", 8).map { p($0, "2026-12-09T20:00:00") }
        plays += [p("top", "2026-12-06T19:00:00"), p("top", "2026-11-29T19:00:00"), p("e1", "2026-12-02T21:00:00"),
                  p("morning", "2026-12-06T08:00:00"), p("old", "2026-09-01T20:00:00")]
        let mix = try XCTUnwrap(HistoryMixes.thisTime(plays, now: now, calendar: cal))
        XCTAssertEqual(mix.weekday, 1) // Sunday
        XCTAssertEqual(mix.dayPart, .evening)
        XCTAssertEqual(mix.songIds.count, 9)
        XCTAssertEqual(Array(mix.songIds.prefix(2)), ["top", "e1"])
        XCTAssertFalse(mix.songIds.contains("morning") || mix.songIds.contains("old"))
    }

    func testUnderratedHeardCompletelyButRarely() throws {
        var plays = ids("u", 8).enumerated().map { i, id in p(id, "2026-11-0\(i + 1)T12:00:00", played: 196_000) }
        plays.append(p("u8", "2026-11-20T12:00:00", played: 200_000))
        plays += (1...4).map { p("often", "2026-11-1\($0)T12:00:00") }
        plays.append(p("half", "2026-11-25T12:00:00", played: 100_000))
        plays += [p("skip", "2026-11-26T12:00:00"), p("skip", "2026-11-27T12:00:00", played: 40_000, skipped: true)]
        plays.append(p("nolen", "2026-11-28T12:00:00", duration: nil))
        let mix = try XCTUnwrap(HistoryMixes.underrated(plays, now: now))
        XCTAssertEqual(mix.songIds, ["u8", "u7", "u6", "u5", "u4", "u3", "u2", "u1"])
    }

    func testLongTimeNoHear() throws {
        let old = "2026-09-01T12:00:00"
        var plays = ids("l", 8).flatMap { id in (1...5).map { _ in p(id, old) } }
        plays += (1...6).map { p("l1", "2026-08-0\($0)T12:00:00") }
        plays += (1...5).map { _ in p("recent", old) } + [p("recent", "2026-12-01T12:00:00")]
        plays += (1...4).map { _ in p("four", old) }
        let mix = try XCTUnwrap(HistoryMixes.longTime(plays, now: now, calendar: cal))
        XCTAssertEqual(mix.songIds.count, 8)
        XCTAssertEqual(mix.songIds.first, "l1")
        XCTAssertFalse(mix.songIds.contains("recent") || mix.songIds.contains("four"))
    }

    func testOnRepeatSkipsCountNegative() throws {
        var plays = ids("r", 8).flatMap { id in (1...2).map { p(id, "2026-12-0\($0)T12:00:00") } }
        plays += (1...3).map { p("r3", "2026-12-1\($0)T08:00:00") }
        plays += (1...3).map { p("skippy", "2026-12-0\($0)T12:00:00") }
        plays += (1...2).map { p("skippy", "2026-12-0\($0)T13:00:00", played: 31_000, skipped: true) }
        plays += (1...3).map { p("old", "2026-11-0\($0)T12:00:00") }
        let mix = try XCTUnwrap(HistoryMixes.onRepeat(plays, now: now, calendar: cal))
        XCTAssertEqual(mix.songIds.count, 8)
        XCTAssertEqual(mix.songIds.first, "r3")
        XCTAssertFalse(mix.songIds.contains("skippy") || mix.songIds.contains("old"))
    }

    func testDiscoveredLastMonthOrBefore() throws {
        let nov = ids("n", 8).map { p($0, "2026-11-15T12:00:00") } + [p("known", "2026-10-02T12:00:00"), p("known", "2026-11-03T12:00:00")]
        let mix = try XCTUnwrap(HistoryMixes.discovered(nov, now: now, calendar: cal))
        XCTAssertEqual(mix.month, d("2026-11-01T00:00:00"))
        XCTAssertFalse(mix.songIds.contains("known"))
        let oct = ids("o", 8).map { p($0, "2026-10-10T12:00:00") } + ids("n", 3).map { p($0, "2026-11-15T12:00:00") }
        XCTAssertEqual(HistoryMixes.discovered(oct, now: now, calendar: cal)?.month, d("2026-10-01T00:00:00"))
        let skipped = ids("s", 8).map { p($0, "2026-11-10T12:00:00", played: 31_000, skipped: true) }
        XCTAssertNil(HistoryMixes.discovered(skipped, now: now, calendar: cal))
    }

    func testComputeKeepsOrderAndIgnoresFuture() {
        let plays = ids("y", 8).map { p($0, "2025-12-12T18:00:00") }
            + ids("r", 8).flatMap { id in (1...2).map { p(id, "2026-12-0\($0)T12:00:00") } }
            + ids("n", 30).map { p($0, "2026-11-20T09:00:00") }
            + [p("future", "2026-12-14T09:00:00")]
        let mixes = HistoryMixes.compute(plays, now: now, calendar: cal)
        XCTAssertEqual(mixes.map(\.kind), [.oneYearAgo, .underrated, .onRepeat, .discovered])
        XCTAssertFalse(mixes.contains { $0.songIds.contains("future") })
    }
}
