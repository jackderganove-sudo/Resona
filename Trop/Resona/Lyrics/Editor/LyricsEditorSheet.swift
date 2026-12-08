// Resona – lyrics editor (round 15): fix text, split/merge/delete lines, set
// line and word times by tapping in rhythm or ±10 ms, preview with the
// running song, import/export LRC and TTML. Saving makes the song's "own
// version" (LyricsService.saveOwnVersion), which ranks above every provider
// until it is reset to the original. All edits go through LyricsEditModel;
// the Android twin is resona/editor/LyricsEditorScreen.kt.

import SwiftUI
import UniformTypeIdentifiers

struct LyricsTextDocument: FileDocument {
    static let lrcType = UTType(filenameExtension: "lrc", conformingTo: .plainText) ?? .plainText
    static let ttmlType = UTType(filenameExtension: "ttml", conformingTo: .xml) ?? .xml
    static var readableContentTypes: [UTType] { [.plainText, .xml, lrcType, ttmlType] }

    var text: String

    init(text: String) { self.text = text }

    init(configuration: ReadConfiguration) throws {
        text = configuration.file.regularFileContents.flatMap { String(data: $0, encoding: .utf8) } ?? ""
    }

    func fileWrapper(configuration: WriteConfiguration) throws -> FileWrapper {
        FileWrapper(regularFileWithContents: Data(text.utf8))
    }
}

struct LyricsEditorSheet: View {
    let videoId: String
    let songTitle: String

    @Environment(\.dismiss) private var dismiss
    @Environment(\.m3) private var m3
    @State private var lines: [EditLine] = []
    @State private var undo: [[EditLine]] = []
    @State private var dirty = false
    @State private var loaded = false
    @State private var selected = 0
    @State private var selectedWord = 0
    @State private var wordMode = false
    /// Target of ±10 ms: the last tapped line/word (word -1 = line), else the selection.
    @State private var lastStamped: (line: Int, word: Int)?
    @State private var hasOwnVersion = false
    @State private var splitPicker = false
    @State private var confirmDiscard = false
    @State private var confirmReset = false
    @State private var exportDoc: LyricsTextDocument?
    @State private var exportType: UTType = LyricsTextDocument.lrcType
    @State private var exportName = ""
    @State private var showExporter = false
    @State private var showImporter = false
    @State private var importFailed = false

    private let player = PlayerController.shared
    private let np = NowPlaying.shared

    private var nowMs: Int { Int((PlaybackClock.shared.now() * 1000).rounded()) }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                playerBar
                Text(wordMode
                     ? LocalizedStringKey("Tap when each word starts; the next line follows on its own. Tap a word to continue from there.")
                     : LocalizedStringKey("Play the song and tap when each line starts. ±10 ms moves the line you tapped last."))
                    .font(.footnote)
                    .foregroundStyle(m3.onSurfaceVariant)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .padding(.horizontal, 16)
                    .padding(.bottom, 6)
                Divider()
                lineList
                Divider()
                lineTools
                timingBar
            }
            .navigationTitle("Edit lyrics")
            .navigationBarTitleDisplayMode(.inline)
            .toolbar { toolbar }
        }
        .appSheetChrome([.large])
        .interactiveDismissDisabled(dirty)
        .task {
            guard !loaded else { return }
            loaded = true
            let raw = await LyricsService.shared.editableText(videoId: videoId)
            lines = LyricsEditModel.fromLyrics(raw)
            wordMode = lines.contains { $0.words != nil }
            hasOwnVersion = LyricsService.ownVersion(videoId) != nil
        }
        .onAppear { PlaybackClock.shared.retain() }
        .onDisappear { PlaybackClock.shared.release() }
        .confirmationDialog("Split before which word?", isPresented: $splitPicker, titleVisibility: .visible) {
            if lines.indices.contains(selected) {
                let words = LyricsEditModel.wordsOf(lines[selected])
                ForEach(Array(words.enumerated()).dropFirst(), id: \.offset) { k, w in
                    Button("| " + w.text.trimmingCharacters(in: .whitespaces)) {
                        edit(LyricsEditModel.split(lines, selected, beforeWord: k))
                    }
                }
            }
        }
        .alert("Discard changes?", isPresented: $confirmDiscard) {
            Button("Discard", role: .destructive) { dismiss() }
            Button("Cancel", role: .cancel) {}
        }
        .alert("Reset to original", isPresented: $confirmReset) {
            Button("Reset", role: .destructive) {
                Task { await LyricsService.shared.resetToOriginal(videoId: videoId) }
                dismiss()
            }
            Button("Cancel", role: .cancel) {}
        } message: {
            Text("Your own version is deleted and the lyrics are loaded from the sources again.")
        }
        .alert("No lyrics found in this file", isPresented: $importFailed) {
            Button("OK", role: .cancel) {}
        }
        .fileExporter(isPresented: $showExporter, document: exportDoc, contentType: exportType, defaultFilename: exportName) { _ in }
        .fileImporter(isPresented: $showImporter, allowedContentTypes: LyricsTextDocument.readableContentTypes + [.data]) { result in
            guard case .success(let url) = result else { return }
            let access = url.startAccessingSecurityScopedResource()
            defer { if access { url.stopAccessingSecurityScopedResource() } }
            let text = (try? String(contentsOf: url, encoding: .utf8)) ?? ""
            let imported = LyricsEditModel.fromLyrics(text)
            if imported.isEmpty {
                importFailed = true
            } else {
                edit(imported)
                selected = 0
                selectedWord = 0
            }
        }
    }

    // MARK: Toolbar

    @ToolbarContentBuilder
    private var toolbar: some ToolbarContent {
        ToolbarItem(placement: .cancellationAction) {
            Button("Cancel") { if dirty { confirmDiscard = true } else { dismiss() } }
        }
        ToolbarItemGroup(placement: .primaryAction) {
            Button("Undo") {
                if let last = undo.popLast() { lines = last; dirty = true }
            }
            .disabled(undo.isEmpty)
            Menu {
                Button("Import LRC/TTML…") { showImporter = true }
                Button("Export as LRC…") { export(LyricsEditModel.toLRC(lines), type: LyricsTextDocument.lrcType, ext: "lrc") }
                Button("Export as TTML…") {
                    let duration = np.duration > 0 ? Int(np.duration * 1000) : nil
                    export(LyricsEditModel.toTTML(lines, durationMs: duration), type: LyricsTextDocument.ttmlType, ext: "ttml")
                }
                if hasOwnVersion {
                    Button("Reset to original", role: .destructive) { confirmReset = true }
                }
            } label: {
                Image(systemName: "ellipsis.circle")
            }
            Button("Save") {
                let lrc = LyricsEditModel.toLRC(lines)
                Task { await LyricsService.shared.saveOwnVersion(videoId: videoId, lrc: lrc) }
                dirty = false
                dismiss()
            }
            .disabled(lines.isEmpty)
        }
    }

    private func export(_ text: String, type: UTType, ext: String) {
        exportDoc = LyricsTextDocument(text: text)
        exportType = type
        exportName = "\(songTitle).\(ext)"
        showExporter = true
    }

    // MARK: Player

    private var playerBar: some View {
        HStack(spacing: 14) {
            Button { player.seek(to: max(0, PlaybackClock.shared.now() - 5)) } label: {
                Image(systemName: "gobackward.5")
            }
            .accessibilityLabel(Text("5 seconds back"))
            Button { player.togglePlayPause() } label: {
                Image(systemName: np.isPlaying ? "pause.fill" : "play.fill")
            }
            Button { player.seek(to: PlaybackClock.shared.now() + 5) } label: {
                Image(systemName: "goforward.5")
            }
            .accessibilityLabel(Text("5 seconds forward"))
            TimelineView(.periodic(from: .now, by: 0.05)) { _ in
                Text(Self.format(nowMs))
                    .font(.body.monospacedDigit())
                    .foregroundStyle(m3.onSurfaceVariant)
            }
            Spacer()
            Picker("", selection: Binding(get: { wordMode }, set: { wordMode = $0; selectedWord = 0; lastStamped = nil })) {
                Text("Lines").tag(false)
                Text("Words").tag(true)
            }
            .pickerStyle(.segmented)
            .frame(maxWidth: 220)
        }
        .font(.title3)
        .padding(.horizontal, 16)
        .padding(.vertical, 8)
    }

    // MARK: Lines

    private var lineList: some View {
        ScrollViewReader { proxy in
            TimelineView(.periodic(from: .now, by: 0.1)) { _ in
                let now = nowMs
                let active = LyricsEditModel.activeLine(lines, now)
                let outOfOrder = LyricsEditModel.outOfOrder(lines)
                List {
                    ForEach(Array(lines.enumerated()), id: \.element.id) { index, line in
                        row(index: index, line: line, active: active, now: now, outOfOrder: outOfOrder.contains(index))
                            .id(line.id)
                            .listRowBackground(index == selected ? m3.secondaryContainer : (index == active ? m3.primaryContainer.opacity(0.45) : Color.clear))
                    }
                }
                .listStyle(.plain)
            }
            .onChange(of: selected) { _, new in
                guard lines.indices.contains(new) else { return }
                withAnimation { proxy.scrollTo(lines[new].id, anchor: .center) }
            }
        }
    }

    @ViewBuilder
    private func row(index: Int, line: EditLine, active: Int, now: Int, outOfOrder: Bool) -> some View {
        VStack(alignment: .leading, spacing: 6) {
            HStack(alignment: .firstTextBaseline, spacing: 10) {
                Button {
                    // Play from just before this line.
                    guard let start = line.startMs else { return }
                    player.seek(to: max(0, Double(start - 1500) / 1000))
                    player.setPaused(false)
                } label: {
                    Text(Self.format(line.startMs))
                        .font(.caption.monospacedDigit().weight(.semibold))
                        .foregroundStyle(outOfOrder ? m3.error : m3.primary)
                }
                .buttonStyle(.borderless)
                if index == selected {
                    TextField("", text: Binding(
                        get: { lines.indices.contains(index) ? lines[index].text : "" },
                        set: { lines = LyricsEditModel.setText(lines, index, $0); dirty = true }
                    ))
                    .textFieldStyle(.roundedBorder)
                } else {
                    Text(line.text.isEmpty ? "…" : line.text)
                        .font(.body.weight(index == active ? .semibold : .regular))
                        .frame(maxWidth: .infinity, alignment: .leading)
                }
            }
            if wordMode && index == selected {
                wordChips(line: line, activeWord: index == active ? LyricsEditModel.activeWord(line, now) : -1)
            }
        }
        .contentShape(Rectangle())
        .onTapGesture {
            selected = index
            selectedWord = 0
            lastStamped = nil
        }
    }

    private func wordChips(line: EditLine, activeWord: Int) -> some View {
        let words = LyricsEditModel.wordsOf(line)
        return ScrollView(.horizontal, showsIndicators: false) {
            HStack(spacing: 6) {
                ForEach(Array(words.enumerated()), id: \.offset) { k, w in
                    let isSel = k == selectedWord
                    VStack(spacing: 2) {
                        Text(w.text.trimmingCharacters(in: .whitespaces)).font(.callout)
                        Text(Self.format(w.startMs)).font(.caption2.monospacedDigit())
                    }
                    .padding(.horizontal, 8)
                    .padding(.vertical, 4)
                    .foregroundStyle(isSel ? m3.onPrimary : m3.onSurfaceVariant)
                    .background(isSel ? m3.primary : (k == activeWord ? m3.tertiaryContainer : m3.surfaceVariant),
                                in: RoundedRectangle(cornerRadius: 8))
                    .onTapGesture { selectedWord = k; lastStamped = nil }
                }
            }
        }
    }

    // MARK: Tools

    private var lineTools: some View {
        HStack {
            Button("Split") {
                if wordMode && selectedWord > 0 {
                    edit(LyricsEditModel.split(lines, selected, beforeWord: selectedWord))
                } else {
                    splitPicker = true
                }
            }
            .disabled(lines.isEmpty)
            Spacer()
            Button("Join next") { edit(LyricsEditModel.merge(lines, selected)) }
                .disabled(selected >= lines.count - 1)
            Spacer()
            Button("New line") {
                edit(LyricsEditModel.insertAfter(lines, selected))
                selected = min(selected + 1, lines.count - 1)
            }
            Spacer()
            Button("Delete", role: .destructive) { edit(LyricsEditModel.delete(lines, selected)) }
                .disabled(lines.isEmpty)
        }
        .buttonStyle(.borderless)
        .padding(.horizontal, 20)
        .padding(.vertical, 8)
    }

    private var timingBar: some View {
        HStack(spacing: 12) {
            Button("−10 ms") { nudge(-LyricsEditModel.nudgeMs) }
                .buttonStyle(.m3Tonal)
                .disabled(lines.isEmpty)
            Button(action: tap) {
                Text(wordMode ? LocalizedStringKey("Tap: word starts") : LocalizedStringKey("Tap: line starts"))
                    .font(.headline)
                    .frame(maxWidth: .infinity, minHeight: 52)
            }
            .buttonStyle(.m3Filled)
            .disabled(lines.isEmpty)
            Button("+10 ms") { nudge(LyricsEditModel.nudgeMs) }
                .buttonStyle(.m3Tonal)
                .disabled(lines.isEmpty)
        }
        .padding(.horizontal, 16)
        .padding(.bottom, 12)
    }

    // MARK: Actions

    private func edit(_ next: [EditLine]) {
        guard next != lines else { return }
        undo.append(lines)
        if undo.count > 100 { undo.removeFirst() }
        lines = next
        dirty = true
        selected = min(max(selected, 0), max(lines.count - 1, 0))
    }

    private func tap() {
        guard !lines.isEmpty, lines.indices.contains(selected) else { return }
        let now = nowMs
        if !wordMode {
            edit(LyricsEditModel.stampLine(lines, selected, now))
            lastStamped = (line: selected, word: -1)
            if selected < lines.count - 1 { selected += 1 }
        } else {
            let words = LyricsEditModel.wordsOf(lines[selected])
            let w = min(max(selectedWord, 0), max(words.count - 1, 0))
            edit(LyricsEditModel.stampWord(lines, selected, w, now))
            lastStamped = (line: selected, word: w)
            if w + 1 < words.count {
                selectedWord = w + 1
            } else if selected < lines.count - 1 {
                selected += 1
                selectedWord = 0
            }
        }
    }

    private func nudge(_ delta: Int) {
        let target: (line: Int, word: Int) = lastStamped ?? (line: selected, word: wordMode ? selectedWord : -1)
        if target.word < 0 {
            edit(LyricsEditModel.nudgeLine(lines, target.line, delta))
        } else {
            edit(LyricsEditModel.nudgeWord(lines, target.line, target.word, delta))
        }
        lastStamped = target
    }

    static func format(_ ms: Int?) -> String {
        guard let ms else { return "--:--.--" }
        let centis = (max(0, ms) + 5) / 10
        return String(format: "%02d:%02d.%02d", centis / 6000, centis / 100 % 60, centis % 100)
    }
}
