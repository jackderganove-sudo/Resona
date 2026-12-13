//
//  AutoEqTests.swift
//  ResonaTests
//
//  Round 16: AutoEq name matching and filter maths (same cases as Android's AutoEqTest).
//

import XCTest
@testable import Trop

final class AutoEqTests: XCTestCase {
    private static let profiles: [AutoEqProfile] = {
        guard let url = Bundle.main.url(forResource: "autoeq-profiles", withExtension: "txt"),
              let text = try? String(contentsOf: url, encoding: .utf8) else { return [] }
        return text.split(whereSeparator: \.isNewline).compactMap { AutoEqProfile.parse(line: String($0)) }
    }()

    private func match(_ device: String) -> String? { AutoEqMatcher.best(device, in: Self.profiles)?.name }

    func testBundleLoads() {
        XCTAssertGreaterThan(Self.profiles.count, 5_000)
    }

    func testSoundcoreSpaceOneIsRecognised() {
        XCTAssertEqual(match("Soundcore Space One"), "Anker Soundcore Space One")
        XCTAssertEqual(match("soundcore space one"), "Anker Soundcore Space One")
        XCTAssertEqual(match("LE_Soundcore Space One"), "Anker Soundcore Space One")
        XCTAssertEqual(Self.profiles.first { $0.name == "Anker Soundcore Space One" }?.source, "oratory1990")
    }

    func testCommonBluetoothNames() {
        XCTAssertEqual(match("WH-1000XM5"), "Sony WH-1000XM5")
        XCTAssertEqual(match("LE_WH-1000XM4"), "Sony WH-1000XM4")
        XCTAssertEqual(match("Galaxy Buds2 Pro (1A2B)"), "Samsung Galaxy Buds2 Pro")
        XCTAssertEqual(match("MOMENTUM 4"), "Sennheiser Momentum 4 Wireless")
        XCTAssertEqual(match("AirPods Pro"), "Apple AirPods Pro")
        XCTAssertEqual(match("Bose QC Ultra Headphones"), "Bose QuietComfort Ultra Headphones")
    }

    func testSpeakersGetNoProfile() {
        XCTAssertNil(match("Echo Dot"))
        XCTAssertNil(match("iPad"))
        XCTAssertNil(match("Car Multimedia"))
        XCTAssertLessThan(AutoEqMatcher.score(device: "WH-1000XM3", model: "Sony WH-1000XM4"), 0.7)
    }

    func testParsesAutoEqTextAndLines() throws {
        // Invented values in AutoEq's file format.
        let text = "Preamp: -3.5 dB\nFilter 1: ON LSC Fc 105 Hz Gain 3.0 dB Q 0.70\nFilter 2: ON PK Fc 1000 Hz Gain -2.5 dB Q 1.41\n" +
            "Filter 3: ON HSC Fc 10000 Hz Gain 1.0 dB Q 0.70\n"
        let p = try XCTUnwrap(AutoEqProfile.parse(parametricEQ: text, name: "Test Model", source: "test"))
        XCTAssertEqual(p.preamp, -3.5)
        XCTAssertEqual(p.filters.map(\.type), [.lowShelf, .peak, .highShelf])
        XCTAssertEqual(AutoEqProfile.parse(line: "Test Model|test|-3.5|L 105 3 0.7,P 1000 -2.5 1.41,H 10000 1 0.7"), p)
        XCTAssertEqual(AutoEqProfile.parse(line: p.line), p)
        XCTAssertNil(AutoEqProfile.parse(line: "broken|line"))
    }

    func testFilterShapes() {
        let peak = AutoEqMath.biquad(AutoEqFilter(type: .peak, frequency: 1_000, gain: 6, q: 1.41), gain: 6, sampleRate: 48_000)
        XCTAssertEqual(peak.magnitudeDB(at: 1_000, sampleRate: 48_000), 6, accuracy: 0.01)
        XCTAssertEqual(peak.magnitudeDB(at: 20, sampleRate: 48_000), 0, accuracy: 0.05)
        let low = AutoEqMath.biquad(AutoEqFilter(type: .lowShelf, frequency: 105, gain: -4, q: 0.7), gain: -4, sampleRate: 48_000)
        XCTAssertEqual(low.magnitudeDB(at: 20, sampleRate: 48_000), -4, accuracy: 0.3)
        XCTAssertEqual(low.magnitudeDB(at: 105, sampleRate: 48_000), -2, accuracy: 0.05)
        let high = AutoEqMath.biquad(AutoEqFilter(type: .highShelf, frequency: 10_000, gain: 3, q: 0.7), gain: 3, sampleRate: 48_000)
        XCTAssertEqual(high.magnitudeDB(at: 10_000, sampleRate: 48_000), 1.5, accuracy: 0.05)
    }

    func testStrengthAndPreamp() throws {
        let p = try XCTUnwrap(Self.profiles.first { $0.name == "Anker Soundcore Space One" })
        for f in [100.0, 494, 1_335, 3_318] {
            XCTAssertEqual(AutoEqMath.response(p, strength: 0, at: f), 0, accuracy: 1e-9)
            XCTAssertEqual(AutoEqMath.response(p, strength: 0.5, at: f), AutoEqMath.response(p, strength: 1, at: f) / 2, accuracy: 0.35)
        }
        XCTAssertEqual(AutoEqMath.preamp(p, strength: 1), p.preamp, accuracy: 0.6)
        XCTAssertEqual(AutoEqMath.preamp(p, strength: 0), 0, accuracy: 1e-9)
        let sample = Self.profiles.enumerated().filter { $0.offset % 25 == 0 }.map(\.element)
        let off = sample.filter { abs(AutoEqMath.preamp($0, strength: 1) - $0.preamp) > 1 }.count
        XCTAssertLessThanOrEqual(off, sample.count / 20, "\(off) of \(sample.count) preamps differ by more than 1 dB")
    }

    func testMpvFilterStaysBelowFirequalizersEntryLimit() throws {
        // firequalizer refused ~100+ gain entries (ffmpeg test on the PC); every bundled profile must fit.
        let worst = Self.profiles.map { AutoEqMath.gainEntries($0, strength: 1).count }.max() ?? 0
        XCTAssertLessThanOrEqual(worst, 95)
        let p = try XCTUnwrap(Self.profiles.first { $0.name == "Anker Soundcore Space One" })
        let chain = try XCTUnwrap(AutoEqMath.mpvFilters(p, strength: 1))
        XCTAssertTrue(chain.hasPrefix("volume=-"))
        XCTAssertTrue(chain.contains("firequalizer=delay=0.03:zero_phase=on:gain_entry=\"entry("))
        XCTAssertNil(AutoEqMath.mpvFilters(p, strength: 0))
        XCTAssertNil(AutoEqMath.mpvFilters(nil, strength: 1))
    }
}
