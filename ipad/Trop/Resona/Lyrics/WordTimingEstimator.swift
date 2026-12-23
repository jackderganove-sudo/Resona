// Resona – estimated word timing for line-synced lyrics (round 15).
// Real word timings always win; this only fills in lines that have a start
// (and maybe an end) but no words. Same rules, constants and test cases as
// the Android twin (Resona-Android: app/src/main/kotlin/moe/rukamori/
// archivetune/resona/WordTimingEstimator.kt).
//
// - Weight per word = syllables (vowel groups; one per CJK/kana/hangul
//   character; digits count half), at least 1.
// - Pauses after punctuation: , ; : → 0.5 syllable, . ! ? … → 0.8 syllable.
// - Natural pace 0.28 s per syllable, 25 % slack; never longer than 92 % of
//   the gap to the next line; a known line end is filled exactly.

import Foundation

enum WordTimingEstimator {
    static let secondsPerSyllable = 0.28
    static let slack = 1.25
    static let fillShare = 0.92
    static let defaultGapSeconds = 6.0
    static let shortPause = 0.5
    static let longPause = 0.8
    static let minSpanSeconds = 0.4

    struct Word: Equatable {
        let text: String
        let start: Double
        let end: Double
    }

    private static let vowels: Set<Character> = Set(
        "aeiouyäöüáàâãåæéèêëíìîïóòôõøœúùûýÿ" + "аеёиоуыэюяіїє" + "αεηιουωάέήίόύώ"
    )
    private static let shortPauseChars: Set<Character> = Set(",;:、，；：")
    private static let longPauseChars: Set<Character> = Set(".!?…。！？")

    /// CJK ideographs, kana and hangul syllables: one syllable each, own token.
    static func isCJK(_ v: UInt32) -> Bool {
        (0x4E00...0x9FFF).contains(v) || (0x3400...0x4DBF).contains(v) || (0xF900...0xFAFF).contains(v)
            || (0x20000...0x2FA1F).contains(v) || (0x3040...0x30FF).contains(v) || (0x31F0...0x31FF).contains(v)
            || (0xAC00...0xD7AF).contains(v) || (0x1100...0x11FF).contains(v) || (0x3130...0x318F).contains(v)
    }

    /// Latin, Greek and Cyrillic blocks: syllables are counted by vowel groups.
    static func isLatinLike(_ v: UInt32) -> Bool {
        (0x0041...0x024F).contains(v) || (0x1E00...0x1EFF).contains(v) || (0x2C60...0x2C7F).contains(v)
            || (0xA720...0xA7FF).contains(v) || (0xAB30...0xAB6F).contains(v)
            || (0x0370...0x03FF).contains(v) || (0x1F00...0x1FFF).contains(v)
            || (0x0400...0x052F).contains(v) || (0x2DE0...0x2DFF).contains(v) || (0xA640...0xA69F).contains(v)
    }

    static func isLetter(_ s: Unicode.Scalar) -> Bool {
        switch s.properties.generalCategory {
        case .uppercaseLetter, .lowercaseLetter, .titlecaseLetter, .modifierLetter, .otherLetter: return true
        default: return false
        }
    }

    static func isDigit(_ s: Unicode.Scalar) -> Bool {
        s.properties.generalCategory == .decimalNumber
    }

    /// Words with their trailing spaces; every CJK character is its own token.
    static func tokenize(_ text: String) -> [String] {
        var tokens: [String] = []
        var current = String.UnicodeScalarView()
        func flush() {
            if !current.isEmpty {
                tokens.append(String(current))
                current = String.UnicodeScalarView()
            }
        }
        for s in text.unicodeScalars {
            if s.properties.isWhitespace {
                current.append(s)
                flush()
            } else if isCJK(s.value) {
                flush()
                current.append(s)
            } else {
                // Letters after a CJK character start a new token; punctuation stays with it.
                if let last = current.last, isCJK(last.value), isLetter(s) || isDigit(s) {
                    flush()
                }
                current.append(s)
            }
        }
        flush()
        return tokens
    }

    /// Syllables of one token (0 for punctuation-only tokens).
    static func syllables(_ token: String) -> Double {
        var cjk = 0, digits = 0, vowelGroups = 0, otherLetters = 0, latinLike = 0
        var inVowel = false
        for s in token.lowercased().unicodeScalars {
            if isCJK(s.value) {
                cjk += 1
                inVowel = false
            } else if isDigit(s) {
                digits += 1
                inVowel = false
            } else if isLetter(s) {
                if isLatinLike(s.value) {
                    latinLike += 1
                    let vowel = vowels.contains(Character(s))
                    if vowel && !inVowel { vowelGroups += 1 }
                    inVowel = vowel
                } else {
                    otherLetters += 1
                    inVowel = false
                }
            } else {
                inVowel = false
            }
        }
        if cjk + digits + latinLike + otherLetters == 0 { return 0 }
        let latin = latinLike > 0 ? max(1, vowelGroups) : 0
        let other = otherLetters > 0 ? max(1, Int((Double(otherLetters) / 3).rounded(.up))) : 0
        let numbers = digits > 0 ? Int((Double(digits) / 2).rounded(.up)) : 0
        return max(1, Double(cjk + latin + other + numbers))
    }

    /// Pause after a token, in syllables.
    static func pauseAfter(_ token: String) -> Double {
        guard let last = token.trimmingCharacters(in: .whitespacesAndNewlines).last else { return 0 }
        if longPauseChars.contains(last) { return longPause }
        if shortPauseChars.contains(last) { return shortPause }
        return 0
    }

    /// Start/end (seconds) for each token of a line starting at `start`.
    /// `end`: the line's own end when the source gives one (filled exactly);
    /// otherwise the next line's start `nextStart` limits the singing time.
    static func estimate(tokens: [String], start: Double, end: Double? = nil, nextStart: Double? = nil) -> [Word] {
        guard !tokens.isEmpty else { return [] }
        let weights = tokens.map(syllables)
        let pauses = tokens.indices.map { $0 < tokens.count - 1 ? pauseAfter(tokens[$0]) : 0 }
        let total = weights.reduce(0, +) + pauses.reduce(0, +)
        let evenFallback = total <= 0
        let units = evenFallback ? Double(tokens.count) : total
        let span: Double
        if let end, end > start {
            span = end - start
        } else {
            let gap = max(0, (nextStart ?? (start + defaultGapSeconds)) - start)
            let natural = units * secondsPerSyllable * slack
            let s = min(gap * fillShare, natural)
            span = s > 0 ? s : minSpanSeconds
        }
        let perUnit = span / units
        var t = start
        return tokens.indices.map { i in
            let d = evenFallback ? perUnit : weights[i] * perUnit
            let word = Word(text: tokens[i], start: t, end: t + d)
            t += d + pauses[i] * perUnit
            return word
        }
    }

    static func estimate(text: String, start: Double, end: Double? = nil, nextStart: Double? = nil) -> [Word] {
        estimate(tokens: tokenize(text), start: start, end: end, nextStart: nextStart)
    }
}
