// Resona – lyrics editor model (round 15): pure functions on a list of lines,
// so the sheet stays thin and everything is unit-tested. Same operations,
// rules and test cases as the Android twin (Resona-Android:
// app/src/main/kotlin/moe/rukamori/archivetune/resona/editor/LyricsEditModel.kt).
//
// Times are milliseconds. A line has a start (or none while untimed) and
// optionally word times; words are the line's tokens (WordTimingEstimator
// tokenization: each word keeps its trailing space, CJK characters stand alone).

import Foundation

struct EditWord: Equatable {
    var text: String
    var startMs: Int?
    var endMs: Int?

    init(_ text: String, _ startMs: Int? = nil, _ endMs: Int? = nil) {
        self.text = text
        self.startMs = startMs
        self.endMs = endMs
    }
}

struct EditLine: Equatable, Identifiable {
    /// Stable identity for SwiftUI lists; not part of equality.
    var id = UUID()
    var text: String
    var startMs: Int?
    /// Word times; nil = line-only. Texts always add up to `text`.
    var words: [EditWord]?

    init(_ text: String, _ startMs: Int? = nil, words: [EditWord]? = nil) {
        self.text = text
        self.startMs = startMs
        self.words = words
    }

    static func == (a: EditLine, b: EditLine) -> Bool {
        a.text == b.text && a.startMs == b.startMs && a.words == b.words
    }
}

enum LyricsEditModel {
    /// Fine-adjust step of the ±buttons.
    static let nudgeMs = 10
    /// Length given to the last word of the last line when nothing follows it.
    static let lastWordMs = 600

    // MARK: Load

    static func looksLikeTTML(_ raw: String) -> Bool {
        let t = raw.trimmingCharacters(in: .whitespacesAndNewlines)
        return t.hasPrefix("<") && (t.contains("<tt") || t.contains("<p"))
    }

    /// Any stored format (TTML, enhanced/plain LRC, plain text) → editable lines.
    static func fromLyrics(_ raw: String) -> [EditLine] {
        guard !raw.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty else { return [] }
        let parsed = looksLikeTTML(raw) ? TTMLLyricsParser.parse(raw) : LyricsParsing.parseStoredText(raw)
        let lines = parsed.filter { !$0.text.trimmingCharacters(in: .whitespaces).isEmpty }
        return lines.map { line in
            let ms: (TimeInterval) -> Int = { Int(($0 * 1000).rounded()) }
            var words: [EditWord]?
            if let list = line.words, !list.isEmpty {
                // Bare words (no spaces of their own) get one between them.
                let glued = list.map(\.text).joined().trimmingCharacters(in: .whitespaces) == line.text.trimmingCharacters(in: .whitespaces)
                words = list.enumerated().map { i, w in
                    let text = (glued || i == list.count - 1) ? w.text : trimEnd(w.text) + " "
                    return EditWord(text, ms(w.start), ms(w.end))
                }
            }
            let text = words.map { $0.map(\.text).joined().trimmingCharacters(in: .whitespaces) } ?? line.text.trimmingCharacters(in: .whitespaces)
            return EditLine(text, line.startTime.map(ms), words: words.map(trimLast))
        }
    }

    private static func trimEnd(_ s: String) -> String {
        var s = s
        while let last = s.last, last.isWhitespace { s.removeLast() }
        return s
    }

    private static func trimLast(_ words: [EditWord]) -> [EditWord] {
        var words = words
        if let i = words.indices.last { words[i].text = trimEnd(words[i].text) }
        return words
    }

    // MARK: Text edits

    /// Words of a line: its own word times, or its tokens without times.
    static func wordsOf(_ line: EditLine) -> [EditWord] {
        line.words ?? WordTimingEstimator.tokenize(line.text).map { EditWord($0) }
    }

    /// New text; word times survive when the word count stays the same.
    static func setText(_ lines: [EditLine], _ index: Int, _ text: String) -> [EditLine] {
        update(lines, index) { line in
            let tokens = WordTimingEstimator.tokenize(text)
            var copy = line
            copy.text = text
            if let old = line.words, old.count == tokens.count {
                copy.words = zip(old, tokens).map { EditWord($1, $0.startMs, $0.endMs) }
            } else {
                copy.words = nil
            }
            return copy
        }
    }

    /// Splits a line before word `beforeWord`; the right part starts at that word's time.
    static func split(_ lines: [EditLine], _ index: Int, beforeWord: Int) -> [EditLine] {
        guard lines.indices.contains(index) else { return lines }
        let line = lines[index]
        let words = wordsOf(line)
        guard beforeWord > 0, beforeWord < words.count else { return lines }
        let timed = line.words != nil
        let left = Array(words[..<beforeWord])
        let right = Array(words[beforeWord...])
        let leftLine = EditLine(trimEnd(left.map(\.text).joined()), line.startMs, words: timed ? trimLast(left) : nil)
        let rightLine = EditLine(trimEnd(right.map(\.text).joined()), timed ? right[0].startMs : nil, words: timed ? right : nil)
        var result = lines
        result[index] = leftLine
        result.insert(rightLine, at: index + 1)
        return result
    }

    /// Joins a line with the next one (start of the first, words of both).
    static func merge(_ lines: [EditLine], _ index: Int) -> [EditLine] {
        guard lines.indices.contains(index), lines.indices.contains(index + 1) else { return lines }
        let a = lines[index], b = lines[index + 1]
        var words: [EditWord]?
        if a.words != nil || b.words != nil {
            var left = wordsOf(a)
            if let i = left.indices.last, !left[i].text.hasSuffix(" ") { left[i].text += " " }
            words = left + wordsOf(b)
        }
        let text = [a.text, b.text].map { $0.trimmingCharacters(in: .whitespaces) }.filter { !$0.isEmpty }.joined(separator: " ")
        var result = lines
        result[index] = EditLine(text, a.startMs ?? b.startMs, words: words)
        result[index].id = a.id
        result.remove(at: index + 1)
        return result
    }

    static func delete(_ lines: [EditLine], _ index: Int) -> [EditLine] {
        guard lines.indices.contains(index) else { return lines }
        var result = lines
        result.remove(at: index)
        return result
    }

    static func insertAfter(_ lines: [EditLine], _ index: Int, text: String = "") -> [EditLine] {
        var result = lines
        result.insert(EditLine(text), at: min(max(index + 1, 0), result.count))
        return result
    }

    // MARK: Timing

    /// Sets a line's start; its word times move along so the rhythm stays.
    static func stampLine(_ lines: [EditLine], _ index: Int, _ ms: Int) -> [EditLine] {
        update(lines, index) { line in
            var copy = line
            if let old = line.startMs {
                let delta = ms - old
                copy.words = line.words?.map { EditWord($0.text, $0.startMs.map { $0 + delta }, $0.endMs.map { $0 + delta }) }
            }
            copy.startMs = max(0, ms)
            return copy
        }
    }

    /// Sets the start of word `word` (tapping in rhythm). The previous word
    /// ends here; the first word also sets the line start.
    static func stampWord(_ lines: [EditLine], _ index: Int, _ word: Int, _ ms: Int) -> [EditLine] {
        update(lines, index) { line in
            var words = wordsOf(line)
            guard words.indices.contains(word) else { return line }
            let t = max(0, ms)
            words[word].startMs = t
            if let end = words[word].endMs, end <= t { words[word].endMs = nil }
            if word > 0 { words[word - 1].endMs = t }
            var copy = line
            copy.words = words
            copy.startMs = word == 0 ? t : (line.startMs ?? t)
            return copy
        }
    }

    /// Ends the last word (tap after the last word of a line).
    static func endLastWord(_ lines: [EditLine], _ index: Int, _ ms: Int) -> [EditLine] {
        update(lines, index) { line in
            guard var words = line.words, let last = words.indices.last else { return line }
            words[last].endMs = ms
            var copy = line
            copy.words = words
            return copy
        }
    }

    /// ±`nudgeMs` on a line (with its words).
    static func nudgeLine(_ lines: [EditLine], _ index: Int, _ deltaMs: Int) -> [EditLine] {
        guard lines.indices.contains(index), let start = lines[index].startMs else { return lines }
        return stampLine(lines, index, max(0, start + deltaMs))
    }

    /// ±`nudgeMs` on one word start (the previous word's end follows).
    static func nudgeWord(_ lines: [EditLine], _ index: Int, _ word: Int, _ deltaMs: Int) -> [EditLine] {
        guard lines.indices.contains(index), let words = lines[index].words, words.indices.contains(word),
              let start = words[word].startMs else { return lines }
        return stampWord(lines, index, word, start + deltaMs)
    }

    /// Line playing at `ms` (last line that started), or -1.
    static func activeLine(_ lines: [EditLine], _ ms: Int) -> Int {
        var active = -1
        for (i, line) in lines.enumerated() { if let s = line.startMs, s <= ms { active = i } }
        return active
    }

    /// Word playing at `ms` within a line, or -1.
    static func activeWord(_ line: EditLine, _ ms: Int) -> Int {
        guard let words = line.words else { return -1 }
        var active = -1
        for (i, w) in words.enumerated() { if let s = w.startMs, s <= ms { active = i } }
        return active
    }

    /// Lines whose start is earlier than the line before (shown as a warning).
    static func outOfOrder(_ lines: [EditLine]) -> Set<Int> {
        var result = Set<Int>()
        var last = Int.min
        for (i, line) in lines.enumerated() {
            guard let s = line.startMs else { continue }
            if s < last { result.insert(i) }
            last = max(last, s)
        }
        return result
    }

    static func isSynced(_ lines: [EditLine]) -> Bool { lines.contains { $0.startMs != nil } }

    /// Untimed lines in synced lyrics get a time between their neighbours
    /// (evenly spaced), so nothing is lost on export.
    static func fillMissingTimes(_ lines: [EditLine]) -> [EditLine] {
        guard isSynced(lines) else { return lines }
        var result = lines
        var i = 0
        while i < result.count {
            if result[i].startMs != nil { i += 1; continue }
            var j = i
            while j < result.count && result[j].startMs == nil { j += 1 }
            let gapCount = j - i + 1
            let before = i > 0 ? result[i - 1].startMs : nil
            let after = j < result.count ? result[j].startMs : nil
            let from = before ?? max(0, (after ?? 0) - gapCount * 1000)
            let to = after ?? (from + gapCount * 2000)
            let step = (to - from) / gapCount
            for k in i..<j { result[k].startMs = from + step * (k - i + 1) }
            i = j
        }
        return result
    }

    // MARK: Export

    private static func stamp(_ ms: Int) -> String {
        let centis = (max(0, ms) + 5) / 10
        return String(format: "%02d:%02d.%02d", centis / 6000, centis / 100 % 60, centis % 100)
    }

    private static func timedWords(_ line: EditLine) -> [EditWord]? {
        guard let words = line.words, words.allSatisfy({ $0.startMs != nil }) else { return nil }
        return words
    }

    /// Enhanced LRC when a line has word times, plain LRC otherwise; plain text when unsynced.
    static func toLRC(_ lines: [EditLine]) -> String {
        let filled = fillMissingTimes(lines)
        guard isSynced(filled) else { return filled.map(\.text).joined(separator: "\n") }
        return filled.enumerated().map { i, line in
            let start = line.startMs ?? 0
            guard let words = timedWords(line) else { return "[\(stamp(start))]\(line.text)" }
            let end = wordEnd(filled, i, words.count - 1)
            return "[\(stamp(start))]" + words.map { "<\(stamp($0.startMs!))>\($0.text)" }.joined() + "<\(stamp(end))>"
        }
        .joined(separator: "\n")
    }

    /// End of a word: its own end, else the next word's start, else the next line's start (≤ +600 ms after the last word).
    static func wordEnd(_ lines: [EditLine], _ index: Int, _ word: Int) -> Int {
        let words = lines[index].words ?? []
        let w = words[word]
        if let end = w.endMs { return end }
        if word + 1 < words.count, let next = words[word + 1].startMs { return next }
        let start = w.startMs ?? lines[index].startMs ?? 0
        let next = lines[(index + 1)...].lazy.compactMap(\.startMs).first
        if let next, next > start { return min(next, start + lastWordMs) }
        return start + lastWordMs
    }

    private static func ttmlTime(_ ms: Int) -> String {
        let t = max(0, ms)
        return String(format: "%02d:%02d:%02d.%03d", t / 3_600_000, t / 60_000 % 60, t / 1000 % 60, t % 1000)
    }

    private static func xml(_ text: String) -> String {
        text.replacingOccurrences(of: "&", with: "&amp;")
            .replacingOccurrences(of: "<", with: "&lt;")
            .replacingOccurrences(of: ">", with: "&gt;")
            .replacingOccurrences(of: "\"", with: "&quot;")
    }

    /// TTML (word spans when the line has word times). Line end = next line start or last word end.
    static func toTTML(_ lines: [EditLine], durationMs: Int? = nil) -> String {
        let filled = fillMissingTimes(lines)
        let synced = isSynced(filled)
        let timing = filled.contains { timedWords($0) != nil } ? "Word" : (synced ? "Line" : "None")
        var out = #"<tt xmlns="http://www.w3.org/ns/ttml" xmlns:itunes="http://music.apple.com/lyric-ttml-internal" itunes:timing="\#(timing)">"#
        if synced, !filled.isEmpty {
            out += #"<body dur="\#(ttmlTime(lineEnd(filled, filled.count - 1, durationMs)))"><div>"#
        } else {
            out += "<body><div>"
        }
        for (i, line) in filled.enumerated() {
            guard synced else {
                out += "<p>\(xml(line.text))</p>"
                continue
            }
            out += #"<p begin="\#(ttmlTime(line.startMs ?? 0))" end="\#(ttmlTime(lineEnd(filled, i, durationMs)))">"#
            if let words = timedWords(line) {
                for (k, w) in words.enumerated() {
                    out += #"<span begin="\#(ttmlTime(w.startMs!))" end="\#(ttmlTime(wordEnd(filled, i, k)))">"#
                    out += xml(trimEnd(w.text)) + "</span>"
                    if w.text.hasSuffix(" ") { out += " " }
                }
            } else {
                out += xml(line.text)
            }
            out += "</p>"
        }
        return out + "</div></body></tt>"
    }

    private static func lineEnd(_ lines: [EditLine], _ index: Int, _ durationMs: Int?) -> Int {
        let line = lines[index]
        let start = line.startMs ?? 0
        let lastWord = timedWords(line).map { wordEnd(lines, index, $0.count - 1) }
        let next = lines[(index + 1)...].lazy.compactMap(\.startMs).first.flatMap { $0 > start ? $0 : nil }
        if let lastWord {
            if let next { return min(max(lastWord, start + 1), next) }
            return lastWord
        }
        if let next { return next }
        if let durationMs, durationMs > start { return min(durationMs, start + 5000) }
        return start + 5000
    }

    // MARK: Helpers

    private static func update(_ lines: [EditLine], _ index: Int, _ block: (EditLine) -> EditLine) -> [EditLine] {
        guard lines.indices.contains(index) else { return lines }
        var result = lines
        result[index] = block(lines[index])
        return result
    }
}
