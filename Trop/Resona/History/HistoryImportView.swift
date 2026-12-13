//
//  HistoryImportView.swift
//  Resona
//
//  Round 18 point 3: Settings › Content › Import history. Same steps and texts as
//  Android (HistoryImportScreen.kt): choose files or a Last.fm user, progress, preview
//  (entries, period, match rate, duplicates), unmatched list, import, undo.
//

import SwiftUI
import UniformTypeIdentifiers

struct HistoryImportView: View {
    @ObservedObject private var store = HistoryImportStore.shared
    @State private var user = ""
    @State private var picking = false
    @State private var undoTarget: HistoryImportRecord?

    var body: some View {
        List {
            Section {
                Text(String(localized: "Bring your listening history from other services into Resona. It shows up in your statistics and in the mixes from your history. Every import can be undone."))
                    .font(.subheadline)
                hint(String(localized: "Last.fm: enter your username (public profile) or choose a CSV/JSON export."))
                hint(String(localized: "Spotify: in your account under Privacy, request the “Extended streaming history”, unzip it and choose the Streaming_History_Audio_*.json files."))
                hint(String(localized: "YouTube / YouTube Music: in Google Takeout export “YouTube and YouTube Music › history” and choose watch-history.json or .html. Only YouTube Music entries are imported."))
            }
            Section {
                Button(String(localized: "Choose files")) { picking = true }
                    .disabled(store.state.isBusy)
                    .accessibilityIdentifier("historyImport.files")
                HStack {
                    TextField(String(localized: "Last.fm username"), text: $user)
                        .textInputAutocapitalization(.never)
                        .autocorrectionDisabled()
                        .onSubmit(loadUser)
                    Button(String(localized: "Load"), action: loadUser)
                        .disabled(user.trimmingCharacters(in: .whitespaces).isEmpty || store.state.isBusy)
                }
            }
            stateSection
            if case .preview(let plan) = store.state, !plan.preview.unmatched.isEmpty {
                Section(String(localized: "Not matched (\(plan.preview.unmatched.reduce(0) { $0 + $1.count }))")) {
                    ForEach(plan.preview.unmatched.prefix(300)) { u in
                        Text("\(u.title) – \(u.artist)" + (u.count > 1 ? " (×\(u.count))" : ""))
                            .font(.footnote).foregroundStyle(.secondary)
                    }
                }
            }
            if !store.imports.isEmpty {
                Section(String(localized: "Imports")) {
                    ForEach(store.imports) { record in
                        HStack {
                            VStack(alignment: .leading, spacing: 2) {
                                Text(Self.sourceName(record.source) + " · " + record.label).font(.subheadline)
                                Text(String(localized: "\(record.eventCount + record.skipCount) entries · \(record.createdAt.formatted(date: .abbreviated, time: .omitted))"))
                                    .font(.caption).foregroundStyle(.secondary)
                            }
                            Spacer()
                            Button(String(localized: "Undo")) { undoTarget = record }
                                .disabled(store.state.isBusy)
                        }
                    }
                }
            }
        }
        .navigationTitle(String(localized: "Import history"))
        .fileImporter(isPresented: $picking, allowedContentTypes: [.json, .commaSeparatedText, .html, .plainText, .data],
                      allowsMultipleSelection: true) { result in
            if case .success(let urls) = result, !urls.isEmpty { store.analyzeFiles(urls) }
        }
        .alert(String(localized: "Undo import?"), isPresented: Binding(get: { undoTarget != nil }, set: { if !$0 { undoTarget = nil } })) {
            Button(String(localized: "Undo"), role: .destructive) {
                if let target = undoTarget { Task { await store.undo(target) } }
                undoTarget = nil
            }
            Button(String(localized: "Cancel"), role: .cancel) { undoTarget = nil }
        } message: {
            Text(String(localized: "Removes the \((undoTarget?.eventCount ?? 0) + (undoTarget?.skipCount ?? 0)) imported entries from your history."))
        }
        .task { await store.loadImports() }
    }

    private func hint(_ text: String) -> some View {
        Text(text).font(.footnote).foregroundStyle(.secondary)
    }

    private func loadUser() {
        let name = user.trimmingCharacters(in: .whitespaces)
        guard !name.isEmpty, !store.state.isBusy else { return }
        store.analyzeLastFm(user: name)
    }

    @ViewBuilder private var stateSection: some View {
        switch store.state {
        case .idle:
            EmptyView()
        case .running(let phase, let done, let total):
            Section {
                Text(Self.phaseText(phase, done: done, total: total))
                if phase != .reading, total > 0 {
                    ProgressView(value: Double(done), total: Double(total))
                } else {
                    ProgressView()
                }
                Text(String(localized: "Keep Resona open until the preview appears.")).font(.footnote).foregroundStyle(.secondary)
                Button(String(localized: "Cancel"), role: .cancel) { store.cancel() }
            }
        case .importing:
            Section {
                Text(String(localized: "Writing to your history…"))
                ProgressView()
            }
        case .preview(let plan):
            Section(String(localized: "Preview")) {
                let p = plan.preview
                Text(Self.sourceName(plan.source.rawValue) + " · " + plan.label).font(.footnote)
                Text(String(localized: "Entries: \(p.total)"))
                Text(String(localized: "Period: \(Self.date(p.firstMs)) – \(Self.date(p.lastMs))"))
                let percent = "\(p.matchPercent) %"
                Text(String(localized: "Matched: \(percent) (\(p.matched) of \(p.total))"))
                Text(String(localized: "Already in your history: \(p.duplicates)"))
                Text(String(localized: "Will be imported: \(p.toImport)")).font(.headline)
                HStack {
                    Button(String(localized: "Import")) { store.commit() }
                        .buttonStyle(.borderedProminent)
                        .disabled(p.toImport == 0)
                        .accessibilityIdentifier("historyImport.confirm")
                    Button(String(localized: "Discard")) { store.reset() }
                        .buttonStyle(.bordered)
                }
            }
        case .done(let events, let skips):
            Section {
                Text(String(localized: "\(events + skips) entries imported."))
                Button(String(localized: "OK")) { store.reset() }
            }
        case .failed(let reason):
            Section {
                Text(Self.failureText(reason)).foregroundStyle(.red)
                Button(String(localized: "OK")) { store.reset() }
            }
        }
    }

    static func phaseText(_ phase: HistoryImportStore.Phase, done: Int, total: Int) -> String {
        switch phase {
        case .reading: return String(localized: "Reading files…")
        case .lastfmPages: return String(localized: "Last.fm: page \(done) of \(total)")
        case .matching: return String(localized: "Matching songs: \(done) of \(total)")
        }
    }

    static func failureText(_ reason: HistoryImportStore.Failure) -> String {
        switch reason {
        case .noEntries: return String(localized: "No entries found in the file.")
        case .unknownFormat: return String(localized: "Unknown file. Choose a Last.fm, Spotify or Google Takeout export (unzip ZIP files first).")
        case .lastfmUser: return String(localized: "Last.fm user not found.")
        case .lastfmKey: return String(localized: "Last.fm is not set up in this build. Choose an export file instead.")
        case .network: return String(localized: "No connection. Try again later.")
        case .other: return String(localized: "The import failed.")
        }
    }

    static func sourceName(_ key: String) -> String {
        switch HistoryImport.Source(rawValue: key) {
        case .lastfm: return "Last.fm"
        case .spotify: return "Spotify"
        case .youtube: return "YouTube Music"
        case nil: return key
        }
    }

    private static func date(_ ms: Int64?) -> String {
        guard let ms else { return "–" }
        return Date(timeIntervalSince1970: Double(ms) / 1000).formatted(date: .abbreviated, time: .omitted)
    }
}
