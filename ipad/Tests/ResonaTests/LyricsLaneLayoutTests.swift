//
//  LyricsLaneLayoutTests.swift
//  ResonaTests
//
//  Renders the lyrics stage and checks on the pixels that right-aligned and
//  centred lines stay inside their column (they were drawn up to 80 pt too
//  far right and cut off at the edge).
//

import SwiftUI
import XCTest
@testable import Trop

@MainActor
final class LyricsLaneLayoutTests: XCTestCase {
    private let size = CGSize(width: 723, height: 600)
    /// Horizontal padding of a stage row.
    private let rowPadding: CGFloat = 28

    func testSecondSingerStaysInsideTheColumn() async throws {
        let ink = try await inkRange(alignment: .left, secondSinger: true)
        XCTAssertEqual(ink.upperBound, size.width - rowPadding, accuracy: 6)
    }

    func testRightAlignedLinesStayInsideTheColumn() async throws {
        let ink = try await inkRange(alignment: .right, secondSinger: false)
        XCTAssertEqual(ink.upperBound, size.width - rowPadding, accuracy: 6)
    }

    func testCentredLinesAreCentred() async throws {
        let ink = try await inkRange(alignment: .center, secondSinger: false)
        XCTAssertEqual((ink.lowerBound + ink.upperBound) / 2, size.width / 2, accuracy: 6)
    }

    func testLeftAlignedLinesStartAtTheRowPadding() async throws {
        let ink = try await inkRange(alignment: .left, secondSinger: false)
        XCTAssertEqual(ink.lowerBound, rowPadding, accuracy: 6)
    }

    /// Leftmost and rightmost bright pixel (pt) of the active line, which wraps.
    private func inkRange(alignment: LyricsAlignment, secondSinger: Bool) async throws -> ClosedRange<CGFloat> {
        // Already sung at 0:00, so every word is full white.
        let text = "Lanterns drifting slowly over the quiet river tonight"
        let words = text.split(separator: " ").map { LyricWord(text: "\($0) ", start: -10, end: -5) }
        let lines = LyricLine.stable([
            LyricLine(text: "Paper", startTime: -20, agent: "v1"),
            LyricLine(text: text, startTime: -10, words: words, agent: secondSinger ? "v2" : "v1")
        ])
        let stage = LyricsStage(
            lines: lines, activeIndex: 1, scrollIndex: 0, romanized: { _ in nil },
            fontSize: 40, alignment: alignment, onSeek: { _ in }
        ) { _ in EmptyView() }
            .environment(SettingsStore.shared)
            .frame(width: size.width, height: size.height)
            .background(Color.black)
            .ignoresSafeArea()

        let scene = try XCTUnwrap(UIApplication.shared.connectedScenes.compactMap { $0 as? UIWindowScene }.first)
        let window = UIWindow(windowScene: scene)
        window.frame = CGRect(origin: .zero, size: size)
        window.rootViewController = UIHostingController(rootView: stage)
        window.isHidden = false
        defer { window.isHidden = true }
        try await Task.sleep(for: .seconds(1.5))

        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        let image = UIGraphicsImageRenderer(size: size, format: format).image { _ in
            window.drawHierarchy(in: window.bounds, afterScreenUpdates: true)
        }
        let shot = XCTAttachment(image: image)
        shot.name = "lyrics-lane-\(alignment.rawValue)-\(secondSinger ? "duet" : "solo")"
        shot.lifetime = .keepAlways
        add(shot)

        let width = Int(size.width), height = Int(size.height)
        var pixels = [UInt8](repeating: 0, count: width * height)
        let context = try XCTUnwrap(CGContext(
            data: &pixels, width: width, height: height, bitsPerComponent: 8, bytesPerRow: width,
            space: CGColorSpaceCreateDeviceGray(), bitmapInfo: CGImageAlphaInfo.none.rawValue
        ))
        context.draw(try XCTUnwrap(image.cgImage), in: CGRect(origin: .zero, size: size))
        // The active line is white, the other one at most 36 %.
        let columns = (0..<width).filter { x in
            (0..<height).contains { pixels[$0 * width + x] > 150 }
        }
        let first = try XCTUnwrap(columns.first), last = try XCTUnwrap(columns.last)
        return CGFloat(first)...CGFloat(last)
    }
}
