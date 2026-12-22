//
//  LosslessMatchingTests.swift
//  ResonaTests
//
//  Lossless import status: matching rules. Same cases as LosslessMatchingTest.kt.
//

import XCTest
@testable import Trop

final class LosslessMatchingTests: XCTestCase {
    private let pier = LosslessMatching.LocalFile(id: "flac1", title: "Midnight Pier", artists: ["Velvet Static"], durationSeconds: 214, lossless: true)

    private func match(_ title: String, _ artist: String = "Velvet Static", seconds: Int = 214, video: Bool = false,
                       in files: [LosslessMatching.LocalFile]) -> LosslessMatching.Match {
        LosslessMatching.Index(files).match(.init(title: title, artists: [artist], durationSeconds: seconds, isVideo: video))
    }

    private func file(_ change: (inout LosslessMatching.LocalFile) -> Void) -> LosslessMatching.LocalFile {
        var copy = pier
        change(&copy)
        return copy
    }

    func testFindsImportedSong() {
        XCTAssertEqual(match("Midnight Pier", in: [pier]).state, .lossless)
        XCTAssertEqual(match("midnight pier (Remastered 2011)", "VELVET STATIC & Mira Holt", seconds: 218, in: [pier]).state, .lossless)
        XCTAssertEqual(match("Midnight Pier", seconds: 0, in: [pier]).state, .lossless)
        XCTAssertEqual(match("Midnight Pier", in: [pier]).fileId, "flac1")
    }

    func testReportsMissing() {
        XCTAssertEqual(match("Midnight Pier", in: []).state, .missing)
        XCTAssertEqual(match("Midnight Pier", "Nebelwald", in: [pier]).state, .missing)
        XCTAssertEqual(match("Midnight Pier 2", in: [pier]).state, .missing)
        XCTAssertEqual(match("Midnight Pier", seconds: 260, in: [pier]).state, .missing)
        XCTAssertEqual(match("", in: [pier]).state, .missing)
    }

    func testVersionsMustAgree() {
        XCTAssertEqual(match("Midnight Pier (Live)", in: [pier]).state, .missing)
        XCTAssertEqual(match("Midnight Pier - Acoustic", in: [pier]).state, .missing)
        let live = file { $0.title = "Midnight Pier - Live in Bonn" }
        XCTAssertEqual(match("Midnight Pier (Live)", in: [live]).state, .lossless)
        let remix = file { $0.title = "Midnight Pier (Nebelwald Remix)" }
        XCTAssertEqual(match("Midnight Pier - Nebelwald Remix", in: [remix]).state, .lossless)
        XCTAssertEqual(match("Midnight Pier (Mira Holt Remix)", in: [remix]).state, .missing)
        // "Live" as part of the real title is no version.
        XCTAssertEqual(match("Live Wire (Remaster)", in: [file { $0.title = "Live Wire" }]).state, .lossless)
    }

    func testVideosIgnoreLengthAndLeadingArtist() {
        XCTAssertEqual(match("Velvet Static - Midnight Pier (Official Video)", seconds: 260, video: true, in: [pier]).state, .lossless)
    }

    func testAccentsAreEqual() {
        let cafe = file { $0.title = "Cafe Noir"; $0.artists = ["Zoe"] }
        XCTAssertEqual(match("Café Noir", "Zoë", in: [cafe]).state, .lossless)
    }

    func testLosslessWinsOverLossy() {
        let mp3 = file { $0.id = "mp3"; $0.lossless = false }
        XCTAssertEqual(match("Midnight Pier", in: [mp3]).state, .lossy)
        XCTAssertEqual(match("Midnight Pier", in: [mp3, pier]).fileId, "flac1")
    }

    func testFilesWithoutArtistNeedSameLength() {
        XCTAssertEqual(match("Midnight Pier", in: [file { $0.artists = ["<unknown>"] }]).state, .lossless)
        XCTAssertEqual(match("Midnight Pier", seconds: 218, in: [file { $0.artists = ["<unknown>"] }]).state, .missing)
        XCTAssertEqual(match("Midnight Pier", seconds: 0, in: [file { $0.artists = [] }]).state, .missing)
    }

    func testLosslessFormats() {
        XCTAssertTrue(LosslessMatching.isLossless(format: "audio/flac", sizeBytes: 0, durationSeconds: 0))
        XCTAssertTrue(LosslessMatching.isLossless(format: "WAV", sizeBytes: 0, durationSeconds: 0))
        XCTAssertFalse(LosslessMatching.isLossless(format: "audio/mpeg", sizeBytes: 90_000_000, durationSeconds: 200))
        XCTAssertTrue(LosslessMatching.isLossless(format: "m4a", sizeBytes: 25_000_000, durationSeconds: 200))  // ALAC
        XCTAssertFalse(LosslessMatching.isLossless(format: "audio/mp4", sizeBytes: 6_400_000, durationSeconds: 200))  // AAC
    }
}
