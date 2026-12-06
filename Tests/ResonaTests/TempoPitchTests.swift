//
//  TempoPitchTests.swift
//  ResonaTests
//
//  Tempo and pitch (round 13): semitone conversion, the lavfi pitch step and
//  the presets taken from ArchiveTune 16.1.
//

import XCTest
@testable import Trop

@MainActor
final class TempoPitchTests: XCTestCase {
    func testSemitonesRoundTrip() {
        XCTAssertEqual(TempoPitch.pitch(forSemitones: 12), 2, accuracy: 1e-9)
        XCTAssertEqual(TempoPitch.pitch(forSemitones: -12), 0.5, accuracy: 1e-9)
        for semitone in -12...12 {
            XCTAssertEqual(TempoPitch.semitones(forPitch: TempoPitch.pitch(forSemitones: Double(semitone))), Double(semitone), accuracy: 1e-9)
        }
    }

    func testPitchFilterKeepsTheTempo() {
        XCTAssertNil(TempoPitch.pitchFilter(1))
        XCTAssertNil(TempoPitch.pitchFilter(1.002))
        // Up a fifth: resampled to 48 kHz, played back faster, then slowed down to the same tempo.
        let filter = TempoPitch.pitchFilter(TempoPitch.pitch(forSemitones: 7))
        XCTAssertEqual(filter, "lavfi=[aresample=48000,asetrate=71919,aresample=48000,atempo=0.66742]")
    }

    func testClamping() {
        XCTAssertEqual(TempoPitch.clampTempo(3), 2)
        XCTAssertEqual(TempoPitch.clampTempo(0.1), 0.5)
        XCTAssertEqual(TempoPitch.clampTempo(.nan), 1)
        XCTAssertEqual(TempoPitch.clampPitch(4), 2, accuracy: 1e-9)
    }

    func testPresetsLikeArchiveTune() {
        XCTAssertTrue(TempoPitchPreset.original.matches(tempo: 1, pitch: 1))
        XCTAssertEqual(TempoPitchPreset.nightcore.values.tempo, 1.25)
        XCTAssertEqual(TempoPitchPreset.nightcore.values.pitch, 1.25)
        XCTAssertEqual(TempoPitchPreset.practice.values.pitch, 1)
        XCTAssertEqual(TempoPitch.semitones(forPitch: TempoPitchPreset.deep.values.pitch), -5, accuracy: 1e-9)
    }
}
