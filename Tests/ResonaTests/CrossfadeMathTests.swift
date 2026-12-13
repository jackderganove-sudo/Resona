//
//  CrossfadeMathTests.swift
//  ResonaTests
//
//  mpv applies its software volume cubically; the crossfade must pass the
//  cube roots so the audible amplitudes follow sin/cos (equal power).
//

import XCTest
@testable import Trop

final class CrossfadeMathTests: XCTestCase {
    func testVolumeFactorInvertsMpvsCubicCurve() {
        for amplitude in stride(from: 0.0, through: 1.0, by: 0.05) {
            let factor = CrossfadeEngine.volumeFactor(forAmplitude: amplitude)
            XCTAssertEqual(pow(factor, 3), amplitude, accuracy: 1e-9)
        }
        XCTAssertEqual(CrossfadeEngine.volumeFactor(forAmplitude: -0.2), 0)
        XCTAssertEqual(CrossfadeEngine.volumeFactor(forAmplitude: 1.7), 1)
    }

    func testEqualPowerThroughTheWholeFade() {
        for step in 0...100 {
            let t = Double(step) / 100
            let new = pow(CrossfadeEngine.volumeFactor(forAmplitude: sin(t * .pi / 2)), 3)
            let old = pow(CrossfadeEngine.volumeFactor(forAmplitude: cos(t * .pi / 2)), 3)
            XCTAssertEqual(new * new + old * old, 1, accuracy: 1e-9, "power sum at t=\(t)")
        }
    }

    // Round 16: the Rise/Filter sweeps run through firequalizer (MPVKit has no lowpass/highpass).
    func testCrossfadeFilterCurvesAreSecondOrder() {
        let low = CrossfadeFilter(kind: .lowPass, hertz: 650)
        XCTAssertEqual(low.gainDB(at: 650), -3.01, accuracy: 0.01)
        XCTAssertEqual(low.gainDB(at: 3_000), -26.6, accuracy: 0.1)   // ffmpeg on the PC: −26.6 dB measured
        XCTAssertGreaterThan(low.gainDB(at: 100), -0.01)
        let high = CrossfadeFilter(kind: .highPass, hertz: 1_200)
        XCTAssertEqual(high.gainDB(at: 1_200), -3.01, accuracy: 0.01)
        XCTAssertEqual(high.gainDB(at: 100), -43.2, accuracy: 0.1)
        XCTAssertGreaterThan(high.gainDB(at: 10_000), -0.01)
        XCTAssertEqual(high.gainDB(at: 0), -90)
    }

    func testCrossfadeFilterSpecUsesFirequalizer() {
        let filter = CrossfadeFilter(kind: .lowPass, hertz: 649.6)
        XCTAssertEqual(filter.gainExpression, "max(-90,-10*log(1+pow(f/650,4))/log(10))")
        XCTAssertEqual(filter.mpvFilterSpec, "@xfade:lavfi=[firequalizer=gain='max(-90,-10*log(1+pow(f/650,4))/log(10))']")
        XCTAssertFalse(filter.mpvFilterSpec.contains("lowpass"))
        XCTAssertEqual(CrossfadeFilter(kind: .highPass, hertz: 20).gainExpression,
                       "max(-90,-10*log(1+pow(20/max(f,1),4))/log(10))")
    }
}
