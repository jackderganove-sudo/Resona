//
//  AIMixResponseParser.swift
//  Resona
//
//  Reads the AI's answer for the AI mixes (round 13, same rules and test
//  cases as Resona-Android's AiMixResponseParser). Answers come back in many
//  shapes: wrapped in a Markdown code block, after a "<think>" block or a
//  sentence, cut off at the token limit, with other key names, or as a plain
//  list. The raw answer is never shown or logged.
//

import Foundation

struct ParsedMixTrack: Equatable, Sendable {
    var candidateNumber: Int?
    var videoId: String?
    var title: String?
    var artist: String?
}

struct ParsedMix: Equatable, Sendable {
    var title: String
    var description: String
    var tracks: [ParsedMixTrack]
}

enum AIMixResponseParser {
    private static let mixKeys = ["mixes", "playlists", "mix", "playlist", "result", "data"]
    private static let trackKeys = ["songs", "songIds", "song_ids", "tracks", "candidates", "items", "ids"]
    private static let recommendationKeys = ["recommendations", "recommended", "recs", "suggestions", "extra"]

    static func parse(_ raw: String) -> [ParsedMix] {
        let text = clean(raw)
        for element in jsonCandidates(text) {
            let mixes = mixes(from: element)
            if !mixes.isEmpty { return mixes }
        }
        return parseLines(text)
    }

    /// Removes reasoning blocks and Markdown code fences.
    static func clean(_ raw: String) -> String {
        var text = raw.replacingOccurrences(of: "(?s)<think>.*?</think>", with: "", options: .regularExpression)
        if let open = text.range(of: "<think>") {
            // An unclosed reasoning block: keep what follows the last closing tag, if any.
            if let close = text.range(of: "</think>", options: .backwards) {
                text = String(text[close.upperBound...])
            } else {
                text = String(text[open.upperBound...])
            }
        }
        text = text.replacingOccurrences(of: "```[A-Za-z]*", with: "", options: .regularExpression)
        return text.trimmingCharacters(in: .whitespacesAndNewlines)
    }

    // MARK: - JSON

    /// Every balanced (or repaired) JSON value in the text, the longest first.
    static func jsonCandidates(_ text: String) -> [Any] {
        let chars = Array(text)
        var found: [(Int, Any)] = []
        var index = 0
        var tries = 0
        while index < chars.count && tries < 20 {
            guard let start = chars[index...].firstIndex(where: { $0 == "{" || $0 == "[" }) else { break }
            tries += 1
            if let end = balancedEnd(chars, from: start), let value = parseJSON(String(chars[start...end])) {
                found.append((end - start + 1, value))
                index = end + 1
            } else if let value = repairTruncated(String(chars[start...])) {
                found.append((chars.count - start, value))
                index = chars.count
            } else {
                index = start + 1
            }
        }
        return found.sorted { $0.0 > $1.0 }.map(\.1)
    }

    private static func parseJSON(_ text: String) -> Any? {
        guard let data = text.data(using: .utf8) else { return nil }
        return try? JSONSerialization.jsonObject(with: data, options: [.fragmentsAllowed])
    }

    /// Index of the bracket closing the value that starts at `start`, or nil.
    private static func balancedEnd(_ chars: [Character], from start: Int) -> Int? {
        var depth = 0
        var inString = false
        var escaped = false
        for i in start..<chars.count {
            let c = chars[i]
            if inString {
                if escaped { escaped = false } else if c == "\\" { escaped = true } else if c == "\"" { inString = false }
                continue
            }
            switch c {
            case "\"": inString = true
            case "{", "[": depth += 1
            case "}", "]":
                depth -= 1
                if depth == 0 { return i }
            default: break
            }
        }
        return nil
    }

    /// An answer cut off at the token limit: go back to the last complete
    /// object ('}') and close what is still open.
    static func repairTruncated(_ fragment: String) -> Any? {
        let chars = Array(fragment)
        var end = chars.count
        for _ in 0..<200 {
            guard let cut = chars[..<end].lastIndex(of: "}") else { return nil }
            let prefix = String(chars[...cut])
            if let suffix = closers(prefix), let value = parseJSON(prefix + suffix) { return value }
            end = cut
        }
        return nil
    }

    /// Closing brackets for everything open at the end of `prefix`; nil when it ends inside a string.
    private static func closers(_ prefix: String) -> String? {
        var stack: [Character] = []
        var inString = false
        var escaped = false
        for c in prefix {
            if inString {
                if escaped { escaped = false } else if c == "\\" { escaped = true } else if c == "\"" { inString = false }
                continue
            }
            switch c {
            case "\"": inString = true
            case "{": stack.append("}")
            case "[": stack.append("]")
            case "}", "]": if !stack.isEmpty { stack.removeLast() }
            default: break
            }
        }
        if inString { return nil }
        return String(stack.reversed())
    }

    private static func mixes(from element: Any) -> [ParsedMix] {
        if let object = element as? [String: Any] {
            if let nested = mixKeys.lazy.compactMap({ key -> Any? in
                guard let value = object[key], !(value is NSNull) else { return nil }
                return value
            }).first {
                return mixes(from: nested)
            }
            if looksLikeMix(object), let mix = mix(from: object) { return [mix] }
            return []
        }
        if let array = element as? [Any] {
            let objects = array.compactMap { $0 as? [String: Any] }
            if !objects.isEmpty && objects.contains(where: looksLikeMix) {
                return objects.compactMap(mix(from:))
            }
            // A flat list of songs: one mix.
            let tracks = array.compactMap(track(from:))
            return tracks.isEmpty ? [] : [ParsedMix(title: "", description: "", tracks: tracks)]
        }
        return []
    }

    private static func looksLikeMix(_ object: [String: Any]) -> Bool {
        (trackKeys + recommendationKeys).contains { object[$0] is [Any] }
    }

    private static func mix(from object: [String: Any]) -> ParsedMix? {
        let tracks = (trackKeys + recommendationKeys)
            .compactMap { object[$0] as? [Any] }
            .flatMap { $0.compactMap(track(from:)) }
        guard !tracks.isEmpty else { return nil }
        return ParsedMix(
            title: string(object, "title", "name") ?? "",
            description: string(object, "description", "desc", "subtitle") ?? "",
            tracks: tracks
        )
    }

    private static func isVideoId(_ text: String) -> Bool {
        text.range(of: "^[A-Za-z0-9_-]{11}$", options: .regularExpression) != nil
    }

    private static func track(from element: Any) -> ParsedMixTrack? {
        if let number = element as? NSNumber, CFGetTypeID(number) != CFBooleanGetTypeID() {
            return ParsedMixTrack(candidateNumber: number.intValue)
        }
        if let text = element as? String {
            let content = text.trimmingCharacters(in: .whitespacesAndNewlines)
            if let number = Int(content) { return ParsedMixTrack(candidateNumber: number) }
            if isVideoId(content) { return ParsedMixTrack(videoId: content) }
            return content.isEmpty ? nil : trackFromLine(content)
        }
        if let object = element as? [String: Any] {
            let numberValue = ["n", "number", "index", "candidate"].lazy.compactMap { object[$0] }.first
            let number: Int? = {
                if let n = numberValue as? NSNumber { return n.intValue }
                if let s = numberValue as? String { return Int(s.trimmingCharacters(in: .whitespaces)) }
                return nil
            }()
            if let number { return ParsedMixTrack(candidateNumber: number) }
            if let id = string(object, "id", "videoId", "songId"), isVideoId(id) { return ParsedMixTrack(videoId: id) }
            if let title = string(object, "title", "song", "track", "name"), !title.isEmpty {
                let artist = string(object, "artist", "artists", "by")
                return ParsedMixTrack(title: title, artist: (artist?.isEmpty ?? true) ? nil : artist)
            }
        }
        return nil
    }

    private static func string(_ object: [String: Any], _ keys: String...) -> String? {
        for key in keys {
            if let value = object[key] as? String {
                let trimmed = value.trimmingCharacters(in: .whitespacesAndNewlines)
                if !trimmed.isEmpty { return trimmed }
            } else if let number = object[key] as? NSNumber {
                return number.stringValue
            } else if let array = object[key] as? [Any] {
                let joined = array.compactMap { ($0 as? String)?.trimmingCharacters(in: .whitespaces) }.joined(separator: ", ")
                if !joined.isEmpty { return joined }
            }
        }
        return nil
    }

    // MARK: - Plain text fallback

    private static let listMarker = "^\\s*(?:[-*•–]|\\d{1,3}[.)])\\s+"

    private static func hasListMarker(_ line: String) -> Bool {
        line.range(of: listMarker, options: .regularExpression) != nil
    }

    /// "Title – Artist", "Title - Artist", "\"Title\" by Artist"; numbered candidates "#12" or "12".
    static func trackFromLine(_ line: String) -> ParsedMixTrack? {
        var text = line.replacingOccurrences(of: listMarker, with: "", options: .regularExpression)
        text = text.replacingOccurrences(of: "**", with: "").trimmingCharacters(in: .whitespaces)
        text = text.trimmingCharacters(in: CharacterSet(charactersIn: "\""))
        guard !text.isEmpty else { return nil }
        if let match = text.firstMatch(of: /^#?(\d{1,3})$/) {
            return ParsedMixTrack(candidateNumber: Int(match.1))
        }
        if let match = text.firstMatch(of: /^"?(.+?)"?\s+[Bb][Yy]\s+(.+)$/) {
            return ParsedMixTrack(
                title: String(match.1).trimmingCharacters(in: CharacterSet(charactersIn: "\" ")),
                artist: String(match.2).trimmingCharacters(in: .whitespaces)
            )
        }
        if let range = text.range(of: "\\s+[–—-]\\s+", options: .regularExpression) {
            let title = String(text[..<range.lowerBound]).trimmingCharacters(in: CharacterSet(charactersIn: "\" "))
            let artist = String(text[range.upperBound...]).trimmingCharacters(in: CharacterSet(charactersIn: "\" "))
            if !title.isEmpty && !artist.isEmpty { return ParsedMixTrack(title: title, artist: artist) }
        }
        return nil
    }

    static func parseLines(_ text: String) -> [ParsedMix] {
        var mixes: [ParsedMix] = []
        var title = ""
        var tracks: [ParsedMixTrack] = []
        func flush() {
            if !tracks.isEmpty { mixes.append(ParsedMix(title: title, description: "", tracks: tracks)) }
            tracks = []
        }
        for rawLine in text.components(separatedBy: .newlines) {
            let line = rawLine.trimmingCharacters(in: .whitespaces)
            guard !line.isEmpty else { continue }
            let isListItem = hasListMarker(rawLine)
            if !isListItem, let match = line.firstMatch(of: /^(?:#{1,6}\s+|\*\*)(.+?)(?:\*\*)?:?\s*$/) {
                flush()
                title = String(match.1).trimmingCharacters(in: CharacterSet(charactersIn: ": "))
                continue
            }
            if !isListItem && line.hasSuffix(":") && line.count <= 80 {
                flush()
                title = String(line.dropLast()).trimmingCharacters(in: .whitespaces)
                continue
            }
            if isListItem, let track = trackFromLine(line) { tracks.append(track) }
        }
        flush()
        return mixes
    }
}
