//
//  AutoEqLibrary.swift
//  Resona
//
//  Round 16: ~6000 AutoEq profiles bundled (Resources/AutoEq/autoeq-profiles.txt, built by
//  Resona-Android's scripts/autoeq_bundle.py, one per model) plus an optional online
//  lookup in AutoEq's full index for newer models or other sources.
//

import Foundation

actor AutoEqLibrary {
    static let shared = AutoEqLibrary()
    private static let raw = "https://raw.githubusercontent.com/jaakkopasanen/AutoEq/master/results/"

    struct OnlineEntry: Equatable, Sendable, Identifiable {
        var name: String
        var source: String
        var path: String
        var id: String { path }
    }

    private var bundled: [AutoEqProfile]?
    private var onlineIndex: [OnlineEntry]?

    func profiles() -> [AutoEqProfile] {
        if let bundled { return bundled }
        var loaded: [AutoEqProfile] = []
        if let url = Bundle.main.url(forResource: "autoeq-profiles", withExtension: "txt"),
           let text = try? String(contentsOf: url, encoding: .utf8) {
            loaded = text.split(whereSeparator: \.isNewline).compactMap { AutoEqProfile.parse(line: String($0)) }
        }
        bundled = loaded
        return loaded
    }

    func match(_ deviceName: String) -> AutoEqProfile? {
        AutoEqMatcher.best(deviceName, in: profiles())
    }

    func search(_ query: String) -> [AutoEqProfile] {
        Array(AutoEqMatcher.search(query, in: profiles(), name: \.name).prefix(8))
    }

    /// AutoEq's full index (~850 KB), loaded once on demand.
    func searchOnline(_ query: String) async -> [OnlineEntry] {
        if onlineIndex == nil, let url = URL(string: Self.raw + "INDEX.md"),
           let result = try? await URLSession.shared.data(from: url),
           (result.1 as? HTTPURLResponse)?.statusCode == 200,
           let text = String(data: result.0, encoding: .utf8) {
            onlineIndex = Self.parseIndex(text)
        }
        return Array(AutoEqMatcher.search(query, in: onlineIndex ?? [], name: \.name).prefix(12))
    }

    func fetch(_ entry: OnlineEntry) async -> AutoEqProfile? {
        let folder = entry.path.split(separator: "/").map {
            String($0).addingPercentEncoding(withAllowedCharacters: .urlPathAllowed.subtracting(CharacterSet(charactersIn: "/"))) ?? String($0)
        }.joined(separator: "/")
        let file = "\(entry.name) ParametricEQ.txt".addingPercentEncoding(withAllowedCharacters: .urlPathAllowed) ?? ""
        guard let url = URL(string: Self.raw + folder + "/" + file),
              let result = try? await URLSession.shared.data(from: url),
              (result.1 as? HTTPURLResponse)?.statusCode == 200,
              let text = String(data: result.0, encoding: .utf8) else { return nil }
        return AutoEqProfile.parse(parametricEQ: text, name: entry.name, source: entry.source)
    }

    /// `- [Name](./source/rig/Name) by source on rig` lines of INDEX.md.
    nonisolated static func parseIndex(_ text: String) -> [OnlineEntry] {
        let pattern = #"^- \[(.+?)\]\(\./(.+?)\) by (.+?)(?: on .*)?$"#
        guard let regex = try? NSRegularExpression(pattern: pattern) else { return [] }
        return text.split(whereSeparator: \.isNewline).compactMap { raw in
            let line = raw.trimmingCharacters(in: .whitespaces)
            guard let m = regex.firstMatch(in: line, range: NSRange(line.startIndex..., in: line)), m.numberOfRanges == 4,
                  let name = Range(m.range(at: 1), in: line), let path = Range(m.range(at: 2), in: line),
                  let source = Range(m.range(at: 3), in: line) else { return nil }
            let decoded = String(line[path]).removingPercentEncoding ?? String(line[path])
            return OnlineEntry(name: String(line[name]), source: String(line[source]), path: decoded)
        }
    }
}
