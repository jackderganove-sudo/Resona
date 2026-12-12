//
//  CrossfadeStyles.swift
//  Resona
//
//  Crossfade "in the style of a mix" (round 13, curves from ArchiveTune 16.1's
//  SmartMixCurves): Smooth (equal power), Rise (the old song is closed with a
//  low-pass sweep while the new one comes in early), Filter (high-pass sweeps
//  on both, bass of the new song held back) and Tape (the old song slows down
//  like a stopping tape deck). Gains are audible amplitudes; CrossfadeEngine
//  turns them into mpv volumes.
//

import Foundation

enum CrossfadeStyle: String, CaseIterable, Identifiable, Codable, Sendable {
    case smooth, rise, filter, tape

    var id: String { rawValue }

    var title: String {
        switch self {
        case .smooth: return String(localized: "Smooth")
        case .rise: return String(localized: "Rise")
        case .filter: return String(localized: "Filter")
        case .tape: return String(localized: "Tape")
        }
    }
}

struct CrossfadeFilter: Equatable, Sendable {
    enum Kind: String, Sendable { case lowPass = "lowpass", highPass = "highpass" }
    var kind: Kind
    var hertz: Double

    /// Round 16: MPVKit builds FFmpeg with a short filter list (no lowpass/highpass:
    /// `af add` failed and the Rise/Filter sweeps did nothing). firequalizer is in it
    /// and takes any gain curve, also at runtime (`af-command xfade gain …`). The curve
    /// is a 2nd-order (12 dB/octave) Butterworth magnitude, like FFmpeg's lowpass/highpass.
    var gainExpression: String {
        let fc = Int(hertz.rounded())
        switch kind {
        case .lowPass: return "max(-90,-10*log(1+pow(f/\(fc),4))/log(10))"
        case .highPass: return "max(-90,-10*log(1+pow(\(fc)/max(f,1),4))/log(10))"
        }
    }

    /// The same curve in Swift (unit tests): gain in dB at `frequency`.
    func gainDB(at frequency: Double) -> Double {
        let ratio = kind == .lowPass ? frequency / hertz : hertz / max(frequency, 1)
        return max(-90, -10 * log10(1 + pow(ratio, 4)))
    }

    /// Filter spec for `af add` (label @xfade). Single quotes keep the commas of the
    /// expression inside the lavfi graph.
    var mpvFilterSpec: String { "@xfade:lavfi=[firequalizer=gain='\(gainExpression)']" }
}

struct CrossfadeFrame: Equatable, Sendable {
    var outgoingGain: Double
    var incomingGain: Double
    var outgoingFilter: CrossfadeFilter?
    var incomingFilter: CrossfadeFilter?
    var outgoingSpeed: Double
}

enum CrossfadeCurves {
    static let minFilterHz = 20.0
    static let maxFilterHz = 20_000.0
    static let minTapeSpeed = 0.35

    static func frame(_ style: CrossfadeStyle, progress: Double) -> CrossfadeFrame {
        let p = min(1, max(0, progress))
        switch style {
        case .smooth:
            return CrossfadeFrame(outgoingGain: out(p), incomingGain: into(p), outgoingFilter: nil, incomingFilter: nil, outgoingSpeed: 1)
        case .rise:
            return CrossfadeFrame(
                outgoingGain: out(smoothStep(0.25, 1, p)),
                incomingGain: into(smoothStep(0, 0.6, p)),
                outgoingFilter: CrossfadeFilter(kind: .lowPass, hertz: logSweep(maxFilterHz, 650, smoothStep(0, 0.9, p))),
                incomingFilter: nil,
                outgoingSpeed: 1
            )
        case .filter:
            return CrossfadeFrame(
                outgoingGain: out(smoothStep(0.35, 1, p)),
                incomingGain: into(smoothStep(0, 0.55, p)),
                outgoingFilter: CrossfadeFilter(kind: .highPass, hertz: logSweep(minFilterHz, 1_200, smoothStep(0.1, 0.85, p))),
                incomingFilter: CrossfadeFilter(kind: .highPass, hertz: logSweep(900, minFilterHz, smoothStep(0.4, 0.7, p))),
                outgoingSpeed: 1
            )
        case .tape:
            return CrossfadeFrame(
                outgoingGain: out(smoothStep(0.3, 0.85, p)),
                incomingGain: into(smoothStep(0.2, 1, p)),
                outgoingFilter: nil,
                incomingFilter: nil,
                outgoingSpeed: 1 - (1 - minTapeSpeed) * smoothStep(0, 0.75, p)
            )
        }
    }

    static func usesFilters(_ style: CrossfadeStyle) -> Bool { style == .rise || style == .filter }

    private static func out(_ p: Double) -> Double { min(1, max(0, cos(p * .pi / 2))) }
    private static func into(_ p: Double) -> Double { min(1, max(0, sin(p * .pi / 2))) }

    static func smoothStep(_ edge0: Double, _ edge1: Double, _ value: Double) -> Double {
        let t = min(1, max(0, (value - edge0) / (edge1 - edge0)))
        return t * t * (3 - 2 * t)
    }

    static func logSweep(_ from: Double, _ to: Double, _ t: Double) -> Double {
        from * pow(to / from, min(1, max(0, t)))
    }
}
