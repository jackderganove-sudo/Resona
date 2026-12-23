//
//  AutoEq.swift
//  Resona
//
//  Round 16: AutoEq headphone profiles (data: github.com/jaakkopasanen/AutoEq, MIT – see
//  CREDITS.md). Parametric results only: low shelf, peaking, high shelf plus preamp.
//  Same rules as Android's AutoEq.kt (bundle line format, matching, maths). mpv plays
//  the curve through firequalizer (MPVKit has no biquad/shelf filters): the exact
//  biquad response is sampled on a log grid plus each filter's centre and −3 dB points
//  (≤ ~80 entries, firequalizer fails above ~100), checked with ffmpeg: ≤ 0.12 dB off.
//

import Foundation

enum AutoEqFilterType: Character, Codable, Sendable {
    case lowShelf = "L", peak = "P", highShelf = "H"
}

struct AutoEqFilter: Equatable, Codable, Sendable {
    var type: AutoEqFilterType
    var frequency: Double
    var gain: Double
    var q: Double
}

struct AutoEqProfile: Equatable, Codable, Sendable, Identifiable {
    var name: String
    var source: String
    var preamp: Double
    var filters: [AutoEqFilter]

    var id: String { name + "|" + source }

    /// One bundle line: `name|source|preamp|T fc gain q,T fc gain q,...` (nil if malformed).
    static func parse(line: String) -> AutoEqProfile? {
        if line.isEmpty || line.hasPrefix("#") { return nil }
        let parts = line.split(separator: "|", omittingEmptySubsequences: false).map(String.init)
        guard parts.count == 4 else { return nil }
        let filters: [AutoEqFilter] = parts[3].split(separator: ",").compactMap { spec in
            let f = spec.trimmingCharacters(in: .whitespaces).split(separator: " ").map(String.init)
            guard f.count == 4, f[0].count == 1, let type = AutoEqFilterType(rawValue: f[0].first!),
                  let fc = Double(f[1]), let gain = Double(f[2]), let q = Double(f[3]), fc > 0, q > 0 else { return nil }
            return AutoEqFilter(type: type, frequency: fc, gain: gain, q: q)
        }
        guard !filters.isEmpty else { return nil }
        return AutoEqProfile(name: parts[0], source: parts[1], preamp: Double(parts[2]) ?? 0, filters: filters)
    }

    /// AutoEq's own ParametricEQ.txt (online fetch for models missing from the bundle).
    static func parse(parametricEQ text: String, name: String, source: String) -> AutoEqProfile? {
        var preamp = 0.0
        var filters: [AutoEqFilter] = []
        for raw in text.split(whereSeparator: \.isNewline) {
            let line = raw.trimmingCharacters(in: .whitespaces)
            let words = line.split(separator: " ").map(String.init)
            if line.hasPrefix("Preamp:"), words.count >= 2, let v = Double(words[1]) { preamp = v; continue }
            // Filter 1: ON LSC Fc 105 Hz Gain -2.9 dB Q 0.70
            guard line.hasPrefix("Filter"), words.count >= 12, words[2] == "ON",
                  let fc = Double(words[5]), let gain = Double(words[8]), let q = Double(words[11]), fc > 0, q > 0 else { continue }
            let type: AutoEqFilterType
            switch words[3] {
            case "LSC", "LS": type = .lowShelf
            case "HSC", "HS": type = .highShelf
            default: type = .peak
            }
            filters.append(AutoEqFilter(type: type, frequency: fc, gain: gain, q: q))
        }
        return filters.isEmpty ? nil : AutoEqProfile(name: name, source: source, preamp: preamp, filters: filters)
    }

    /// Bundle line format (stored per output device).
    var line: String {
        let specs = filters.map { "\($0.type.rawValue) \($0.frequency) \($0.gain) \($0.q)" }.joined(separator: ",")
        return "\(name.replacingOccurrences(of: "|", with: "/"))|\(source.replacingOccurrences(of: "|", with: "/"))|\(preamp)|\(specs)"
    }
}

/// Normalised biquad (a0 = 1).
struct AutoEqBiquad: Equatable {
    var b0, b1, b2, a1, a2: Double

    func magnitudeDB(at frequency: Double, sampleRate: Double) -> Double {
        let w = 2 * Double.pi * frequency / sampleRate
        let nr = b0 + b1 * cos(w) + b2 * cos(2 * w), ni = -(b1 * sin(w) + b2 * sin(2 * w))
        let dr = 1 + a1 * cos(w) + a2 * cos(2 * w), di = -(a1 * sin(w) + a2 * sin(2 * w))
        return 10 * log10(max(nr * nr + ni * ni, 1e-30) / max(dr * dr + di * di, 1e-30))
    }
}

enum AutoEqMath {
    /// RBJ Audio EQ Cookbook coefficients (what AutoEq designs for).
    static func biquad(_ filter: AutoEqFilter, gain: Double, sampleRate: Double) -> AutoEqBiquad {
        let fc = min(filter.frequency, sampleRate * 0.45)
        let a = pow(10, gain / 40), w0 = 2 * Double.pi * fc / sampleRate, cw = cos(w0)
        let alpha = sin(w0) / (2 * filter.q)
        var b0, b1, b2, a0, a1, a2: Double
        switch filter.type {
        case .peak:
            b0 = 1 + alpha * a; b1 = -2 * cw; b2 = 1 - alpha * a
            a0 = 1 + alpha / a; a1 = -2 * cw; a2 = 1 - alpha / a
        case .lowShelf:
            let k = 2 * sqrt(a) * alpha
            b0 = a * ((a + 1) - (a - 1) * cw + k); b1 = 2 * a * ((a - 1) - (a + 1) * cw); b2 = a * ((a + 1) - (a - 1) * cw - k)
            a0 = (a + 1) + (a - 1) * cw + k; a1 = -2 * ((a - 1) + (a + 1) * cw); a2 = (a + 1) + (a - 1) * cw - k
        case .highShelf:
            let k = 2 * sqrt(a) * alpha
            b0 = a * ((a + 1) + (a - 1) * cw + k); b1 = -2 * a * ((a - 1) + (a + 1) * cw); b2 = a * ((a + 1) + (a - 1) * cw - k)
            a0 = (a + 1) - (a - 1) * cw + k; a1 = 2 * ((a - 1) - (a + 1) * cw); a2 = (a + 1) - (a - 1) * cw - k
        }
        return AutoEqBiquad(b0: b0 / a0, b1: b1 / a0, b2: b2 / a0, a1: a1 / a0, a2: a2 / a0)
    }

    static func biquads(_ profile: AutoEqProfile, strength: Double, sampleRate: Double) -> [AutoEqBiquad] {
        let s = min(1, max(0, strength))
        return profile.filters.map { biquad($0, gain: $0.gain * s, sampleRate: sampleRate) }
    }

    static func response(_ profile: AutoEqProfile, strength: Double, at frequency: Double, sampleRate: Double = 48_000) -> Double {
        biquads(profile, strength: strength, sampleRate: sampleRate).reduce(0) { $0 + $1.magnitudeDB(at: frequency, sampleRate: sampleRate) }
    }

    static func frequencyGrid(perOctave: Int = 24) -> [Double] {
        let n = Int(log2(20_000.0 / 20.0) * Double(perOctave))
        return (0...n).map { 20 * pow(2, Double($0) / Double(perOctave)) }
    }

    /// Preamp against clipping: minus the curve's highest boost (never positive).
    static func preamp(_ profile: AutoEqProfile, strength: Double) -> Double {
        let peak = frequencyGrid().map { response(profile, strength: strength, at: $0) }.max() ?? 0
        return -max(0, peak)
    }

    /// firequalizer gain entries: 1/5-octave grid plus each filter's centre and −3 dB points.
    static func gainEntries(_ profile: AutoEqProfile, strength: Double) -> [(frequency: Double, gain: Double)] {
        var grid = frequencyGrid(perOctave: 5)
        for f in profile.filters {
            let octaves = asinh(1 / (2 * f.q)) / log(2) * 2
            grid += [f.frequency, f.frequency * pow(2, -octaves / 2), f.frequency * pow(2, octaves / 2)]
        }
        var points: [Double] = []
        for f in grid.filter({ $0 >= 20 && $0 <= 20_000 }).sorted() where points.last.map({ f / $0 > 1.01 }) ?? true {
            points.append(f)
        }
        return points.map { ($0, response(profile, strength: strength, at: $0)) }
    }

    /// mpv filter chain part (label @autoeq): preamp, then the curve. nil = nothing to apply.
    static func mpvFilters(_ profile: AutoEqProfile?, strength: Double) -> String? {
        guard let profile, strength > 0 else { return nil }
        let entries = gainEntries(profile, strength: strength)
            .map { String(format: "entry(%.2f,%.3f)", $0.frequency, $0.gain) }
            .joined(separator: ";")
        let pre = preamp(profile, strength: strength)
        return String(format: "volume=%.2fdB,", pre) +
            "firequalizer=delay=0.03:zero_phase=on:gain_entry=\"\(entries)\""
    }
}

/// Finds the AutoEq model for an output name (same scoring as Android's AutoEqMatcher).
enum AutoEqMatcher {
    private static let fillers: Set<String> = [
        "le", "bt", "ble", "tws", "the", "my", "headphones", "headphone", "headset", "earbuds",
        "earphones", "wireless", "bluetooth", "stereo", "audio", "hands", "free", "handsfree"
    ]
    private static let aliases = ["qc": "quietcomfort", "mtw": "momentumtruewireless"]

    static func tokens(_ name: String) -> [String] {
        var s = name.lowercased()
        s = s.replacingOccurrences(of: #"\([^)]*\)"#, with: " ", options: .regularExpression)
        s = s.replacingOccurrences(of: #"(?<=[a-z0-9])[-.](?=[a-z0-9])"#, with: "", options: .regularExpression)
        return s.components(separatedBy: CharacterSet.alphanumerics.inverted)
            .filter { !$0.isEmpty && !fillers.contains($0) }
            .map { aliases[$0] ?? $0 }
    }

    private static func digits(_ s: String) -> String { s.filter(\.isNumber) }

    private static func formFactor(_ name: String) -> Character? {
        let lower = name.lowercased()
        if lower.range(of: #"\b(headphones?|headset|over-ear)\b"#, options: .regularExpression) != nil { return "H" }
        if lower.range(of: #"\b(earbuds?|earphones?|in-ear|iem)\b"#, options: .regularExpression) != nil { return "E" }
        return nil
    }

    private static func near(_ a: String, _ b: String) -> Bool {
        guard abs(a.count - b.count) <= 1, digits(a) == digits(b) else { return false }
        let x = Array(a), y = Array(b)
        var i = 0, j = 0, edits = 0
        while i < x.count, j < y.count {
            if x[i] == y[j] { i += 1; j += 1; continue }
            edits += 1
            if edits > 1 { return false }
            if x.count > y.count { i += 1 } else if x.count < y.count { j += 1 } else { i += 1; j += 1 }
        }
        return edits + (x.count - i) + (y.count - j) <= 1
    }

    static func score(device deviceName: String, model: String) -> Double {
        let device = tokens(deviceName), modelTokens = tokens(model)
        guard !device.isEmpty, !modelTokens.isEmpty else { return 0 }
        let deviceJoined = device.joined(), modelJoined = modelTokens.joined()
        var fuzzy = 0
        let matched: Int
        if modelJoined.contains(deviceJoined) {
            matched = device.count
        } else {
            matched = device.filter { token in
                let exact = modelTokens.contains { m in
                    m == token || (token.count >= 4 && m.count >= 4 && (m.hasPrefix(token) || token.hasPrefix(m)) && digits(m) == digits(token))
                }
                let typo = !exact && token.count >= 5 && modelTokens.contains { near($0, token) }
                if typo { fuzzy += 1 }
                return exact || typo
            }.count
        }
        let coverage = Double(matched) / Double(device.count)
        if coverage < 1 { return coverage * 0.5 }
        let extra = Double(max(0, modelJoined.count - deviceJoined.count))
        let variant = model.range(of: #"\([^)]*\)"#, options: .regularExpression) != nil ? 0.02 : 0
        let formDevice = formFactor(deviceName), formModel = formFactor(model)
        let form = (formDevice != nil && formModel != nil && formDevice != formModel) ? 0.1 : 0
        return 1 - min(0.3, extra / 100) - variant - 0.1 * Double(fuzzy) - form
    }

    static func best(_ deviceName: String, in profiles: [AutoEqProfile], minScore: Double = 0.7) -> AutoEqProfile? {
        var best: (AutoEqProfile, Double)?
        for p in profiles {
            let s = score(device: deviceName, model: p.name)
            if s >= minScore, s > (best?.1 ?? -1) { best = (p, s) }
        }
        return best?.0
    }

    static func search<T>(_ query: String, in items: [T], name: (T) -> String, limit: Int = 50) -> [T] {
        let words = query.lowercased().split(whereSeparator: \.isWhitespace)
            .map { $0.filter { $0.isLetter || $0.isNumber } }.filter { !$0.isEmpty }
        guard !words.isEmpty else { return [] }
        return items.filter { item in
            let collapsed = name(item).lowercased().filter { $0.isLetter || $0.isNumber }
            return words.allSatisfy { collapsed.contains($0) }
        }
        .sorted { name($0).count < name($1).count }
        .prefix(limit).map { $0 }
    }
}
