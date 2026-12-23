//
//  LyricsMenuSheet.swift
//  Trop
//
//  Created by 686udjie on 24/08/2026.
//

import SwiftUI

/// Shown from the lyrics page's ⋮ button.
struct LyricsMenuSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.settingsStore) private var settings
    private let np = NowPlaying.shared

    @State private var showOffsetEditor = false
    @State private var showEditSheet = false
    @State private var showSearchSheet = false
    @State private var showSyncSheet = false
    @State private var showAISync = false
    /// Current lyrics aren't word-synced yet → offer AI sync.
    @State private var canAISync = false
    @State private var isSelfSynced = false
    /// Current lyrics only have line times → words are estimated (round 15).
    @State private var isLineSynced = false
    /// An own version is stored but another version is active (round 15).
    @State private var canUseOwnVersion = false

    var body: some View {
        @Bindable var settings = settings

        SheetChrome {
            Group {
                actionGrid

                MenuCard {
                        if canUseOwnVersion {
                            useOwnVersionRow
                            Divider()
                        }
                        if isLineSynced, settings.lyricsAnimationStyle == .karaoke, settings.lyricsWordStyle != .off {
                            estimatedTimingRow
                            Divider()
                        }
                        if settings.lyricsTranslationMode == .onRequest {
                            translateRow
                            Divider()
                        }
                        if canAISync || AILyricsSync.shared.isRunning {
                            aiSyncRow
                            Divider()
                        }
                        syncRow
                        Divider()
                        offsetRow
                        Divider()
                        tempoRow
                        Divider()
                        if LyricsPiP.isSupported {
                            pipRow
                            Divider()
                        }
                        Toggle(isOn: $settings.showIntervalIndicator) {
                            HStack(spacing: 14) {
                                Image(systemName: "text.quote")
                                    .font(.system(size: 18))
                                    .foregroundStyle(settings.accentColor)
                                    .frame(width: 26)
                                VStack(alignment: .leading, spacing: 2) {
                                    Text("Show Interval Indicator")
                                        .font(.body)
                                        .foregroundStyle(.m3OnSurface)
                                    Text("Shows a progress ring during long instrumental gaps")
                                        .font(.footnote)
                                        .foregroundStyle(.m3OnSurfaceVariant)
                                }
                            }
                        }
                        .tint(settings.accentColor)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 12)

                        Divider()

                        Toggle(isOn: $settings.romanizeCurrentTrack) {
                            HStack(spacing: 14) {
                                Image(systemName: "globe")
                                    .font(.system(size: 18))
                                    .foregroundStyle(settings.accentColor)
                                    .frame(width: 26)
                                Text("Romanize Current Track")
                                    .font(.body)
                                    .foregroundStyle(.m3OnSurface)
                            }
                        }
                        .tint(settings.accentColor)
                        .padding(.horizontal, 16)
                        .padding(.vertical, 12)
                }
            }
            .navigationTitle("Lyrics")
        }
        .sheet(isPresented: $showOffsetEditor) {
            LyricsOffsetSheet().resonaGlassSheet()
        }
        .sheet(isPresented: $showAISync) {
            AISyncSheet(videoId: np.videoId ?? "", duration: np.duration)
        }
        .task(id: np.videoId) {
            guard let id = np.videoId else { return }
            let lines = await LyricsService.shared.currentLines(videoId: id)
            canAISync = !lines.isEmpty && LyricsQuality.of(lines) < .wordSynced
            isLineSynced = !lines.isEmpty && LyricsQuality.of(lines) == .lineSynced
            canUseOwnVersion = LyricsService.ownVersion(id) != nil
                && LyricsState.shared.providerName != LyricsService.ownVersionProvider
        }
        .sheet(isPresented: $showSyncSheet) {
            LyricsSyncSheet(videoId: np.videoId ?? "", songTitle: np.title)
        }
        .task(id: np.videoId) {
            guard let id = np.videoId else { return }
            let provider = await LyricsService.shared.customProvider(videoId: id)
            isSelfSynced = provider == LyricsSyncSheet.providerName || provider == AILyricsSync.providerName
        }
        .sheet(isPresented: $showEditSheet) {
            LyricsEditorSheet(videoId: np.videoId ?? "", songTitle: np.title).resonaGlassSheet()
        }
        .sheet(isPresented: $showSearchSheet) {
            SearchLyricsSheet(
                videoId: np.videoId ?? "",
                defaultTitle: np.title,
                defaultArtist: np.displayArtist,
                duration: np.duration
            )
        }
    }

    // MARK: - Actions (Edit / Refetch / Search / Copy)

    private var actionGrid: some View {
        HStack(spacing: 1) {
            actionButton(icon: "square.and.pencil", label: "Edit") {
                showEditSheet = true
            }
            actionButton(icon: "arrow.triangle.2.circlepath", label: "Refetch") {
                refetchLyrics()
            }
            actionButton(icon: "magnifyingglass", label: "Search") {
                showSearchSheet = true
            }
            actionButton(icon: "doc.on.doc", label: "Copy") {
                copyLyrics()
            }
        }
        .clipShape(RoundedRectangle(cornerRadius: 16, style: .continuous))
    }

    private func actionButton(icon: String, label: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(spacing: 8) {
                Image(systemName: icon)
                    .font(.system(size: 19, weight: .medium))
                    .foregroundStyle(settings.accentColor)
                Text(LocalizedStringKey(label))
                    .font(.caption)
                    .foregroundStyle(.m3OnSurface)
            }
            .frame(maxWidth: .infinity)
            .padding(.vertical, 14)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .background(.m3SurfaceContainerHighest)
    }

    private func refetchLyrics() {
        guard let videoId = np.videoId else { return }
        dismiss()
        Task { await LyricsService.shared.refetch(videoId: videoId) }
    }

    private func copyLyrics() {
        guard let videoId = np.videoId else { return }
        Task {
            if let text = await LyricsService.shared.plainTextForCopy(videoId: videoId) {
                UIPasteboard.general.string = text
            }
        }
    }

    // MARK: - Offset Row

    /// On-request translation into German for this song.
    private var translateRow: some View {
        let state = LyricsTranslationState.shared
        let id = np.videoId ?? ""
        return Toggle(isOn: Binding(
            get: { state.requested.contains(id) },
            set: { on in
                if on { state.requested.insert(id) } else { state.requested.remove(id) }
            }
        )) {
            HStack(spacing: 14) {
                Image(systemName: "character.bubble")
                    .font(.system(size: 18))
                    .foregroundStyle(settings.accentColor)
                    .frame(width: 26)
                VStack(alignment: .leading, spacing: 2) {
                    Text("Translate into German")
                        .font(.body)
                        .foregroundStyle(.m3OnSurface)
                    if state.isTranslating {
                        Text("Translating…")
                            .font(.footnote)
                            .foregroundStyle(.m3OnSurfaceVariant)
                    }
                }
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
    }

    /// "Sync with AI" (WhisperKit) — shows progress while running.
    private var aiSyncRow: some View {
        Button {
            showAISync = true
        } label: {
            HStack(spacing: 14) {
                Image(systemName: "wand.and.stars")
                    .font(.system(size: 18))
                    .foregroundStyle(settings.accentColor)
                    .frame(width: 26)
                VStack(alignment: .leading, spacing: 2) {
                    Text("Sync with AI")
                        .font(.body)
                        .foregroundStyle(.m3OnSurface)
                    if AILyricsSync.shared.isRunning {
                        Text("Running…")
                            .font(.footnote)
                            .foregroundStyle(.m3OnSurfaceVariant)
                    }
                }
                Spacer()
                Image(systemName: "chevron.right")
                    .font(.footnote.weight(.semibold))
                    .foregroundStyle(.m3OnSurfaceVariant)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    /// "Sync yourself" (tap along) — or reset self-synced lyrics.
    private var syncRow: some View {
        HStack(spacing: 14) {
            Image(systemName: "hand.tap")
                .font(.system(size: 18))
                .foregroundStyle(settings.accentColor)
                .frame(width: 26)
            Button {
                showSyncSheet = true
            } label: {
                Text("Sync yourself")
                    .font(.body)
                    .foregroundStyle(.m3OnSurface)
                    .frame(maxWidth: .infinity, alignment: .leading)
                    .contentShape(Rectangle())
            }
            .buttonStyle(.plain)
            if isSelfSynced {
                Button("Reset") {
                    if let id = np.videoId {
                        Task { await LyricsService.shared.removeCustom(videoId: id) }
                        isSelfSynced = false
                    }
                }
                .font(.footnote.weight(.semibold))
                .foregroundStyle(settings.accentColor)
                .buttonStyle(.plain)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
    }

    /// Per-song tempo: scales every timestamp (slowed / sped-up uploads
    /// whose lyrics follow the original). "Auto" = automatic detection.
    private var tempoRow: some View {
        let id = np.videoId
        let adjustments = LyricsSongAdjustments.shared
        let manual = adjustments.tempo(for: id)
        let auto = id.flatMap { LyricsState.shared.autoTempo[$0] } ?? 1
        let current = manual ?? auto
        return VStack(alignment: .leading, spacing: 10) {
            HStack(spacing: 14) {
                Image(systemName: "metronome")
                    .font(.system(size: 18))
                    .foregroundStyle(settings.accentColor)
                    .frame(width: 26)
                Text("Tempo")
                    .font(.body)
                    .foregroundStyle(.m3OnSurface)
                Spacer()
                Text(manual == nil ? String(format: String(localized: "Auto (%@)"), String(format: "%.2f×", auto)) : String(format: "%.2f×", current))
                    .font(.footnote.monospacedDigit())
                    .foregroundStyle(.m3OnSurfaceVariant)
                if manual != nil {
                    Button("Auto") { adjustments.setTempo(nil, for: id) }
                        .font(.footnote.weight(.semibold))
                        .buttonStyle(.plain)
                        .foregroundStyle(settings.accentColor)
                }
            }
            HStack(spacing: 10) {
                tempoStepButton("minus", delta: -0.01, current: current, id: id)
                ExpressiveSlider(
                    value: Binding(
                        get: { current },
                        set: { adjustments.setTempo(($0 * 100).rounded() / 100, for: id) }
                    ),
                    range: 0.6...1.5,
                    trackHeight: 10,
                    handleHeight: 28,
                    activeColor: settings.accentColor,
                    inactiveColor: Color.white.opacity(0.15)
                )
                .frame(height: 30)
                tempoStepButton("plus", delta: 0.01, current: current, id: id)
            }
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
    }

    /// Fine tuning in 0.01 steps (the slider is too coarse for that).
    private func tempoStepButton(_ systemName: String, delta: Double, current: Double, id: String?) -> some View {
        Button {
            let next = min(1.5, max(0.6, ((current + delta) * 100).rounded() / 100))
            LyricsSongAdjustments.shared.setTempo(next, for: id)
        } label: {
            Image(systemName: systemName)
                .font(.system(size: 14, weight: .bold))
                .foregroundStyle(.m3OnSurface)
                .frame(width: 36, height: 36)
                .background(Color.white.opacity(0.12), in: Circle())
        }
        .buttonStyle(.expressive(scale: 0.85))
        .buttonRepeatBehavior(.enabled)
        .accessibilityLabel(Text(delta > 0 ? "Tempo +0.01" : "Tempo −0.01"))
    }

    /// Round 16: lyrics in Picture in Picture (stay visible over other apps).
    private var pipRow: some View {
        Button {
            dismiss()
            LyricsPiP.shared.start()
        } label: {
            HStack(spacing: 14) {
                Image(systemName: "pip.enter")
                    .font(.system(size: 18))
                    .foregroundStyle(settings.accentColor)
                    .frame(width: 26)
                Text("Lyrics in Picture in Picture")
                    .font(.body)
                    .foregroundStyle(.m3OnSurface)
                Spacer()
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
        .accessibilityIdentifier("lyrics.menu.pip")
    }

    private var offsetRow: some View {
        Button {
            showOffsetEditor = true
        } label: {
            HStack(spacing: 14) {
                Image(systemName: "forward")
                    .font(.system(size: 18))
                    .foregroundStyle(settings.accentColor)
                    .frame(width: 26)
                Text("Lyric Offset")
                    .font(.body)
                    .foregroundStyle(.m3OnSurface)
                Spacer()
                offsetValueLabel
                    .font(.footnote)
                    .lineLimit(1)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    /// Signed value like "+1.5s"; the decimal part is accent-colored when
    /// the offset is under a second. Shows "Off" when unset.
    @ViewBuilder
    private var offsetValueLabel: some View {
        let v = settings.lyricsOffsetSeconds
        if v == 0 {
            Text("Off")
                .foregroundStyle(.m3OnSurfaceVariant)
        } else {
            formattedOffset(v)
        }
    }

    private func formattedOffset(_ v: Double) -> Text {
        let magnitude = trimmedDecimalString(abs(v))
        let sign = v < 0 ? "-" : "+"

        if abs(v) < 1, let dotIndex = magnitude.firstIndex(of: ".") {
            var attributed = AttributedString()

            var whole = AttributedString("\(sign)\(magnitude[..<dotIndex])")
            whole.foregroundColor = .secondary
            attributed.append(whole)

            var fraction = AttributedString(String(magnitude[dotIndex...]))
            fraction.foregroundColor = settings.accentColor
            attributed.append(fraction)

            var unit = AttributedString("s")
            unit.foregroundColor = .secondary
            attributed.append(unit)

            return Text(attributed)
        }

        return Text("\(sign)\(magnitude)s")
            .foregroundStyle(.m3OnSurfaceVariant)
    }

    private func trimmedDecimalString(_ v: Double) -> String {
        var s = String(format: "%.2f", v)
        while s.hasSuffix("0") { s.removeLast() }
        if s.hasSuffix(".") { s.removeLast() }
        return s
    }

    /// Round 15: switch back to the stored own version (after a search pick).
    private var useOwnVersionRow: some View {
        Button {
            guard let id = np.videoId else { return }
            Task { await LyricsService.shared.useOwnVersion(videoId: id) }
            canUseOwnVersion = false
            dismiss()
        } label: {
            HStack(spacing: 14) {
                Image(systemName: "arrow.uturn.backward.circle")
                    .font(.system(size: 18))
                    .foregroundStyle(settings.accentColor)
                    .frame(width: 26)
                VStack(alignment: .leading, spacing: 2) {
                    Text("Use own version")
                        .font(.body)
                        .foregroundStyle(.m3OnSurface)
                    Text("Your edited lyrics for this song")
                        .font(.footnote)
                        .foregroundStyle(.m3OnSurfaceVariant)
                }
                Spacer(minLength: 0)
            }
            .padding(.horizontal, 16)
            .padding(.vertical, 12)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }

    /// Round 15: the word animation of line-synced lyrics is estimated.
    private var estimatedTimingRow: some View {
        HStack(spacing: 14) {
            Image(systemName: "waveform.badge.magnifyingglass")
                .font(.system(size: 18))
                .foregroundStyle(settings.accentColor)
                .frame(width: 26)
            VStack(alignment: .leading, spacing: 2) {
                Text("Word timing estimated")
                    .font(.body)
                    .foregroundStyle(.m3OnSurface)
                Text("These lyrics only have line times; real word times are used as soon as a source has them.")
                    .font(.footnote)
                    .foregroundStyle(.m3OnSurfaceVariant)
            }
            Spacer(minLength: 0)
        }
        .padding(.horizontal, 16)
        .padding(.vertical, 12)
        .accessibilityElement(children: .combine)
    }
}

/// Type-a-number offset editor laid out like Metrolist's ShowOffsetDialog:
/// big forward icon, bold title, centered value field with unit suffix and
/// reset button, then a −/+ stepper slider. Changes apply live.
struct LyricsOffsetSheet: View {
    @Environment(\.dismiss) private var dismiss
    @Environment(\.settingsStore) private var settings

    /// Typed values may exceed the slider range, like Metrolist's ±9999ms.
    private let typeLimit: Double = 10
    /// ±5 s per song (as in ArchiveTune 15).
    private let sliderRange: ClosedRange<Double> = -5...5

    @State private var textFieldValue = ""

    var body: some View {
        NavigationStack {
            VStack(spacing: 16) {
                Image(systemName: "forward")
                    .font(.system(size: 40))
                    .foregroundStyle(settings.accentColor)

                Text("Lyric Offset")
                    .font(.title2.bold())

                HStack(spacing: 8) {
                    TextField("0", text: $textFieldValue)
                        .font(.system(size: 34, weight: .bold))
                        .multilineTextAlignment(.center)
                        .keyboardType(.numbersAndPunctuation)
                        .frame(width: 150)
                        .fixedSize(horizontal: false, vertical: true)

                    Text("s")
                        .font(.title3.weight(.medium))
                        .foregroundStyle(.m3OnSurfaceVariant)

                    if settings.lyricsOffsetSeconds != 0 {
                        Button {
                            settings.lyricsOffsetSeconds = 0
                            textFieldValue = "0"
                        } label: {
                            Image(systemName: "arrow.counterclockwise")
                                .foregroundStyle(settings.accentColor)
                                .frame(width: 36, height: 36)
                        }
                        .accessibilityLabel("Reset offset")
                    }
                }

                HStack(spacing: 4) {
                    Button {
                        bump(-0.05)
                    } label: {
                        Image(systemName: "minus")
                            .font(.body.weight(.semibold))
                            .frame(width: 40, height: 40)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)

                    Slider(
                        value: Binding(
                            get: { min(sliderRange.upperBound, max(sliderRange.lowerBound, settings.lyricsOffsetSeconds)) },
                            set: { newValue in
                                apply(newValue)
                            }
                        ),
                        in: sliderRange,
                        step: 0.1
                    )
                    .tint(settings.accentColor)

                    Button {
                        bump(0.05)
                    } label: {
                        Image(systemName: "plus")
                            .font(.body.weight(.semibold))
                            .frame(width: 40, height: 40)
                            .contentShape(Rectangle())
                    }
                    .buttonStyle(.plain)
                }

                HStack {
                    Text("-3s")
                    Spacer()
                    Text("+3s")
                }
                .font(.footnote.weight(.medium))
                .foregroundStyle(.m3OnSurfaceVariant)
                .padding(.horizontal, 48)

                // Round 13 (ArchiveTune 16.1): one offset for all songs or one per song.
                Toggle(isOn: Binding(
                    get: { LyricsSongAdjustments.shared.useGlobalOffset },
                    set: { global in
                        LyricsSongAdjustments.shared.useGlobalOffset = global
                        let value = LyricsSongAdjustments.shared.offset(for: NowPlaying.shared.videoId)
                        settings.lyricsOffsetSeconds = value
                        textFieldValue = trimmedDecimalString(value)
                    }
                )) {
                    VStack(alignment: .leading, spacing: 2) {
                        Text("Same offset for all songs")
                            .font(.body.weight(.medium))
                        Text("Off: each song keeps its own offset.")
                            .font(.footnote)
                            .foregroundStyle(.m3OnSurfaceVariant)
                    }
                }
                .tint(settings.accentColor)
                .padding(.horizontal, 8)
                .padding(.top, 8)
                .accessibilityIdentifier("lyrics.offset.global")
            }
            .padding(24)
            .frame(maxWidth: .infinity, maxHeight: .infinity, alignment: .top)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
        .appSheetChrome([.medium])
        .onAppear {
            textFieldValue = trimmedDecimalString(settings.lyricsOffsetSeconds)
        }
        .onChange(of: textFieldValue) { _, newValue in
            handleTextInput(newValue)
        }
    }

    // MARK: - Input Handling

    private func handleTextInput(_ raw: String) {
        let cleaned = sanitize(raw)
        if cleaned != raw {
            textFieldValue = cleaned
            return
        }
        guard cleaned.isEmpty == false, cleaned != "-", cleaned != "." else {
            settings.lyricsOffsetSeconds = 0
            return
        }
        if let value = Double(cleaned) {
            settings.lyricsOffsetSeconds = min(typeLimit, max(-typeLimit, value))
        }
    }

    /// Digits only, optional leading "-", single decimal point.
    private func sanitize(_ raw: String) -> String {
        var result = ""
        var seenDot = false
        for (index, char) in raw.enumerated() {
            if char.isNumber {
                result.append(char)
            } else if char == ".", !seenDot {
                seenDot = true
                result.append(char)
            } else if char == "-", index == 0 {
                result.append(char)
            }
            if result.count >= 7 { break }
        }
        return result
    }

    private func apply(_ value: Double) {
        settings.lyricsOffsetSeconds = value
        textFieldValue = trimmedDecimalString(value)
    }

    private func bump(_ delta: Double) {
        let current = settings.lyricsOffsetSeconds
        let target = min(sliderRange.upperBound, max(sliderRange.lowerBound, current + delta))
        apply((target * 100).rounded() / 100)
    }

    private func trimmedDecimalString(_ v: Double) -> String {
        var s = String(format: "%.2f", v)
        while s.hasSuffix("0") { s.removeLast() }
        if s.hasSuffix(".") { s.removeLast() }
        return s
    }
}

// MARK: - Edit Lyrics

/// Multiline editor pre-filled with the active lyrics, like Metrolist's
/// TextFieldDialog. Saving stores the text as the song's manual lyrics.
struct EditLyricsSheet: View {
    let videoId: String
    let songTitle: String

    @Environment(\.dismiss) private var dismiss
    @State private var text = ""
    @State private var showSync = false

    /// No [mm:ss] timestamps in the text = plain lyrics.
    private var isUnsynced: Bool {
        !text.isEmpty && text.range(of: #"\[\d{1,3}:\d{2}"#, options: .regularExpression) == nil
    }

    var body: some View {
        NavigationStack {
            VStack(spacing: 0) {
                if isUnsynced {
                    HStack(spacing: 10) {
                        Label("Not synced", systemImage: "text.alignleft")
                            .font(.footnote.weight(.semibold))
                            .foregroundStyle(.m3OnSurfaceVariant)
                        Spacer()
                        Button("Sync yourself") { showSync = true }
                            .font(.footnote.weight(.semibold))
                            .buttonStyle(.m3Tonal)
                    }
                    .padding(.horizontal, 16)
                    .padding(.vertical, 8)
                }
                TextEditor(text: $text)
                    .font(.system(size: 14))
                    .padding(.horizontal, 8)
            }
            .sheet(isPresented: $showSync) {
                LyricsSyncSheet(videoId: videoId, songTitle: songTitle)
            }
                .navigationTitle(songTitle)
                .navigationBarTitleDisplayMode(.inline)
                .toolbar {
                    ToolbarItem(placement: .cancellationAction) {
                        Button("Cancel") { dismiss() }
                    }
                    ToolbarItem(placement: .confirmationAction) {
                        Button("Save") {
                            Task {
                                await LyricsService.shared.saveCustom(videoId: videoId, rawText: text, providerName: nil)
                            }
                            dismiss()
                        }
                        .disabled(text.trimmingCharacters(in: .whitespacesAndNewlines).isEmpty)
                    }
                }
        }
        .appSheetChrome([.large])
        .task {
            text = await LyricsService.shared.editableText(videoId: videoId)
        }
    }
}

// MARK: - Search Lyrics

/// Query editor + provider results list, mirroring Metrolist's search dialog
/// and ListDialog (2-line previews, provider caption, sync badge).
struct SearchLyricsSheet: View {
    let videoId: String
    let defaultTitle: String
    let defaultArtist: String
    let duration: TimeInterval

    @Environment(\.dismiss) private var dismiss
    @Environment(\.openURL) private var openURL

    @State private var titleField = ""
    @State private var results: [LyricsManager.LyricSearchResult] = []
    @State private var isSearching = false
    @State private var hasSearched = false
    @State private var expandedResultID: LyricsManager.LyricSearchResult.ID?

    var body: some View {
        NavigationStack {
            List {
                Section {
                    TextField("Song title — e.g. Adele - Hello", text: $titleField)

                    HStack(spacing: 16) {
                        Button("Cancel") { dismiss() }
                            .foregroundStyle(.m3OnSurfaceVariant)
                        Spacer()
                        Button("Search Online") { searchOnline() }
                        Button("Search") { search() }
                            .fontWeight(.semibold)
                    }
                    .buttonStyle(.borderless)
                }

                if isSearching {
                    Section {
                        HStack {
                            Spacer()
                            ProgressView()
                            Spacer()
                        }
                        .padding(.vertical, 24)
                    }
                } else if hasSearched && !results.isEmpty {
                    Section("Results") {
                        ForEach(results) { result in
                            resultRow(result)
                        }
                    }
                } else if hasSearched {
                    Section {
                        Text("Lyrics not found")
                            .foregroundStyle(.m3OnSurfaceVariant)
                            .frame(maxWidth: .infinity)
                    }
                }
            }
            .navigationTitle("Search")
            .navigationBarTitleDisplayMode(.inline)
        }
        .appSheetChrome([.large])
        .onAppear {
            titleField = defaultTitle
        }
    }

    private func resultRow(_ result: LyricsManager.LyricSearchResult) -> some View {
        let isExpanded = expandedResultID == result.id
        return Button {
            select(result)
        } label: {
            HStack(alignment: .top) {
                VStack(alignment: .leading, spacing: 6) {
                    // Provider · sync type · duration, then title — artist.
                    HStack(spacing: 6) {
                        Text(result.providerName)
                            .font(.caption.weight(.semibold))
                            .foregroundStyle(.m3OnSurface)
                        Text(syncLabel(result.quality))
                            .font(.caption2.weight(.medium))
                            .padding(.horizontal, 6)
                            .padding(.vertical, 2)
                            .background(Color.white.opacity(0.12), in: Capsule())
                            .foregroundStyle(.m3OnSurfaceVariant)
                        if let duration = result.duration, duration > 0 {
                            Text(String(format: "%d:%02d", Int(duration) / 60, Int(duration) % 60))
                                .font(.caption2.monospacedDigit())
                                .foregroundStyle(.m3OnSurfaceVariant)
                        }
                        if result.exactVersion {
                            Label("This version", systemImage: "checkmark.seal")
                                .font(.caption2.weight(.medium))
                                .foregroundStyle(.m3Primary)
                        }
                    }
                    if result.title != nil || result.artist != nil {
                        Text([result.title, result.artist].compactMap { $0 }.joined(separator: " — "))
                            .font(.footnote.weight(.medium))
                            .foregroundStyle(.m3OnSurface)
                            .lineLimit(2)
                    }
                    Text(result.previewText)
                        .font(.callout)
                        .foregroundStyle(.m3OnSurfaceVariant)
                        .lineLimit(isExpanded ? nil : 2)
                }
                Spacer()
                Button {
                    expandedResultID = isExpanded ? nil : result.id
                } label: {
                    Image(systemName: isExpanded ? "chevron.up" : "chevron.down")
                        .font(.caption.weight(.semibold))
                        .foregroundStyle(.m3OnSurfaceVariant)
                        .frame(width: 28, height: 28)
                        .contentShape(Rectangle())
                }
                .buttonStyle(.borderless)
            }
            .padding(.vertical, 4)
        }
    }

    private func syncLabel(_ quality: LyricsQuality) -> LocalizedStringKey {
        switch quality {
        case .syllableSynced: return "Syllable-synced"
        case .wordSynced: return "Word-synced"
        case .lineSynced: return "Line-synced"
        case .plain: return "Text only"
        }
    }

    private func search() {
        // The title usually carries the artist ("Adele - Hello"); split it off
        // when present, otherwise fall back to the track's own artist.
        let raw = titleField.trimmingCharacters(in: .whitespacesAndNewlines)
        var queryTitle = raw
        var queryArtist = defaultArtist
        if let range = raw.range(of: " - ") {
            let left = String(raw[..<range.lowerBound]).trimmingCharacters(in: .whitespaces)
            let right = String(raw[range.upperBound...]).trimmingCharacters(in: .whitespaces)
            if !left.isEmpty, !right.isEmpty {
                queryArtist = left
                queryTitle = right
            }
        }
        guard !queryTitle.isEmpty else { return }

        isSearching = true
        hasSearched = false
        results = []
        Task {
            // Video id: sources keyed by the upload (SimpMusic, Unison) find
            // exactly this version.
            let query = LyricsQuery(
                title: queryTitle,
                artist: queryArtist,
                album: nil,
                duration: duration,
                videoId: videoId.isEmpty ? nil : videoId,
                versionHint: LyricsService.versionHint(raw)
            )
            results = await LyricsManager.shared.searchAll(query: query)
            isSearching = false
            hasSearched = true
        }
    }

    /// Opens a web search for the query, like Metrolist's ACTION_WEB_SEARCH.
    private func searchOnline() {
        let text = "\(titleField) lyrics".trimmingCharacters(in: .whitespaces)
        guard !text.isEmpty else { return }
        var components = URLComponents(string: "https://www.google.com/search")
        components?.queryItems = [URLQueryItem(name: "q", value: text)]
        if let url = components?.url {
            openURL(url)
        }
    }

    /// Saves the pick; a calibration of the previous lyrics no longer fits,
    /// and "Calibrate with AI" is offered for synced picks.
    private func select(_ result: LyricsManager.LyricSearchResult) {
        let raw = LyricsParsing.serializeLines(result.lines)
        LyricsCalibrationStore.shared.set(nil, for: videoId)
        if result.isSynced { LyricsState.shared.calibrationOffer.insert(videoId) }
        Task {
            await LyricsService.shared.saveCustom(videoId: videoId, rawText: raw, providerName: result.providerName)
        }
        dismiss()
    }
}
