//
//  VolumeBoost.swift
//  Resona
//
//  Volume booster: amplifies Resona's own output beyond the system volume
//  (Off, +1 … +12 dB) with FFmpeg's volume filter at the end of the mpv chain.
//  MPVKit builds FFmpeg with a short filter list (no alimiter/acompressor/
//  dynaudnorm), so there is no limiter on iPad: loud masters can clip at high
//  steps. Android uses the system LoudnessEnhancer, which limits. Same steps
//  and texts as Resona-Android's VolumeBoost.kt.
//

import Foundation

enum VolumeBoost {
    static let maxDb = 12.0

    static func clamp(_ db: Double) -> Double {
        guard db.isFinite else { return 0 }
        return max(0, min(maxDb, db.rounded()))
    }

    static func isOn(_ db: Double) -> Bool { clamp(db) >= 1 }

    /// mpv audio filter for the boost, nil when off.
    static func mpvFilter(_ db: Double) -> String? {
        let gain = clamp(db)
        guard gain >= 1 else { return nil }
        return String(format: "volume=%.1fdB", gain)
    }

    /// "Off" or "+6 dB".
    static func label(_ db: Double) -> String {
        let gain = clamp(db)
        return gain >= 1 ? "+\(Int(gain)) dB" : String(localized: "Off")
    }
}
