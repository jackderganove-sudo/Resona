//
//  DownloadOverviewTests.swift
//  ResonaTests
//
//  Download overview (round 13): sorting and the queue summary.
//

import XCTest
@testable import Trop

final class DownloadOverviewTests: XCTestCase {
    private func track(_ id: String, _ title: String, day: Int) -> DownloadedTrackEntity {
        DownloadedTrackEntity(id: id, title: title, artist: "The Paper Kites Of Nowhere", duration: 180,
                              thumbnailUrl: nil, localPath: "\(id).m4a",
                              downloadedAt: Date(timeIntervalSince1970: TimeInterval(day * 86_400)))
    }

    private var tracks: [DownloadedTrackEntity] {
        [track("a", "Lantern Weather", day: 2), track("b", "amber static", day: 3), track("c", "Copper Tide", day: 1)]
    }

    func testSortsByDateNameAndSize() {
        let sizes: [String: Int64] = ["a": 5_000_000, "b": 1_000_000, "c": 9_000_000]
        XCTAssertEqual(DownloadOverview.sorted(tracks, sizes: sizes, field: .date, ascending: false).map(\.id), ["b", "a", "c"])
        XCTAssertEqual(DownloadOverview.sorted(tracks, sizes: sizes, field: .name, ascending: true).map(\.id), ["b", "c", "a"])
        XCTAssertEqual(DownloadOverview.sorted(tracks, sizes: sizes, field: .size, ascending: false).map(\.id), ["c", "a", "b"])
    }

    func testUnknownSizesSortAsZeroAndTiesByName() {
        let sorted = DownloadOverview.sorted(tracks, sizes: ["c": 10], field: .size, ascending: true)
        XCTAssertEqual(sorted.map(\.id), ["b", "a", "c"])
    }

    func testQueueProgressCountsWaitingSongsAsZero() {
        let queue = DownloadOverview.queue(running: ["x": 0.5, "y": 1.0], waiting: 2, failed: 1,
                                           bytes: ["x": (5_000_000, 10_000_000), "y": (4_000_000, 4_000_000)])
        XCTAssertEqual(queue.running, 2)
        XCTAssertEqual(queue.waiting, 2)
        XCTAssertEqual(queue.failed, 1)
        XCTAssertEqual(queue.progress, 0.375, accuracy: 1e-9)
        XCTAssertEqual(queue.percent, 38)
        XCTAssertEqual(queue.bytesDone, 9_000_000)
        XCTAssertEqual(queue.bytesTotal, 14_000_000)
        XCTAssertFalse(queue.isEmpty)
    }

    func testTotalUnknownWhileASongHasNoSize() {
        let queue = DownloadOverview.queue(running: ["x": 0.2, "y": 0.4], waiting: 0, failed: 0,
                                           bytes: ["x": (1_000, 5_000)])
        XCTAssertNil(queue.bytesTotal)
        XCTAssertEqual(queue.bytesDone, 1_000)
        XCTAssertEqual(DownloadOverview.progressText(queue), DownloadOverview.byteText(1_000))
    }

    func testEmptyQueue() {
        let queue = DownloadOverview.queue(running: [:], waiting: 0, failed: 3, bytes: [:])
        XCTAssertTrue(queue.isEmpty)
        XCTAssertEqual(queue.progress, 0)
        XCTAssertNil(queue.bytesTotal)
    }
}
