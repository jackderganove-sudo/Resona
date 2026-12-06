//
//  TempoPitch.swift
//  Resona
//
//  Tempo and pitch (round 13, from ArchiveTune 16.1's TempoPitchBottomSheet):
//  presets (Original, Slowed, Daycore, Practice, Sped up, Nightcore, Chipmunk,
//  Deep), tempo 0.5–2× and pitch −12…+12 semitones. Tempo is mpv's speed
//  (pitch kept), pitch an extra lavfi step in the audio chain that changes
//  pitch but not tempo. Kept across songs and launches until reset.
//

import SwiftUI

@MainActor
@Observable
final class TempoPitch {
    static let shared = TempoPitch()

    static let tempoRange: ClosedRange<Double> = 0.5...2
    static let semitoneRange: ClosedRange<Double> = -12...12

    private(set) var tempo: Double
    /// Pitch as a multiplier (1 = unchanged).
    private(set) var pitch: Double

    var semitones: Double { Self.semitones(forPitch: pitch) }
    var isOriginal: Bool { abs(tempo - 1) < 0.005 && abs(pitch - 1) < 0.005 }

    private enum Keys {
        static let tempo = "resona.tempo"
        static let pitch = "resona.pitch"
    }

    private init() {
        let d = UserDefaults.standard
        tempo = (d.object(forKey: Keys.tempo) as? Double).map(Self.clampTempo) ?? 1
        pitch = (d.object(forKey: Keys.pitch) as? Double).map(Self.clampPitch) ?? 1
    }

    func set(tempo: Double? = nil, pitch: Double? = nil) {
        if let tempo { self.tempo = Self.clampTempo(tempo) }
        if let pitch { self.pitch = Self.clampPitch(pitch) }
        UserDefaults.standard.set(self.tempo, forKey: Keys.tempo)
        UserDefaults.standard.set(self.pitch, forKey: Keys.pitch)
        PlayerController.shared.applyPlaybackSettings()
    }

    func reset() { set(tempo: 1, pitch: 1) }

    nonisolated static func pitch(forSemitones semitones: Double) -> Double { pow(2, semitones / 12) }
    nonisolated static func semitones(forPitch pitch: Double) -> Double { 12 * log2(max(0.0001, pitch)) }

    nonisolated static func clampTempo(_ value: Double) -> Double {
        min(tempoRange.upperBound, max(tempoRange.lowerBound, value.isFinite ? value : 1))
    }

    nonisolated static func clampPitch(_ value: Double) -> Double {
        let low = pitch(forSemitones: semitoneRange.lowerBound), high = pitch(forSemitones: semitoneRange.upperBound)
        return min(high, max(low, value.isFinite ? value : 1))
    }

    /// lavfi step that changes pitch by `pitch` without changing tempo (nil when 1).
    /// Resampled to 48 kHz first so asetrate works from a known rate.
    nonisolated static func pitchFilter(_ pitch: Double) -> String? {
        guard abs(pitch - 1) >= 0.005 else { return nil }
        let rate = 48_000
        let shifted = Int((Double(rate) * pitch).rounded())
        let tempo = String(format: "%.5f", 1 / pitch)
        return "lavfi=[aresample=\(rate),asetrate=\(shifted),aresample=\(rate),atempo=\(tempo)]"
    }
}

enum TempoPitchPreset: String, CaseIterable, Identifiable {
    case original, slowed, daycore, practice, spedUp, nightcore, chipmunk, deep

    var id: String { rawValue }

    var title: String {
        switch self {
        case .original: return String(localized: "Original")
        case .slowed: return String(localized: "Slowed")
        case .daycore: return String(localized: "Daycore")
        case .practice: return String(localized: "Practice")
        case .spedUp: return String(localized: "Sped up")
        case .nightcore: return String(localized: "Nightcore")
        case .chipmunk: return String(localized: "Chipmunk")
        case .deep: return String(localized: "Deep")
        }
    }

    var icon: String {
        switch self {
        case .original: return "music.note"
        case .slowed: return "tortoise"
        case .daycore: return "water.waves"
        case .practice: return "metronome"
        case .spedUp: return "hare"
        case .nightcore: return "bolt"
        case .chipmunk: return "mic"
        case .deep: return "waveform"
        }
    }

    /// Tempo and pitch multipliers (same values as ArchiveTune 16.1).
    var values: (tempo: Double, pitch: Double) {
        switch self {
        case .original: return (1, 1)
        case .slowed: return (0.85, 0.85)
        case .daycore: return (0.75, 0.75)
        case .practice: return (0.75, 1)
        case .spedUp: return (1.2, 1)
        case .nightcore: return (1.25, 1.25)
        case .chipmunk: return (1, TempoPitch.pitch(forSemitones: 7))
        case .deep: return (1, TempoPitch.pitch(forSemitones: -5))
        }
    }

    func matches(tempo: Double, pitch: Double) -> Bool {
        abs(values.tempo - tempo) < 0.005 && abs(values.pitch - pitch) < 0.005
    }
}

struct TempoPitchSheet: View {
    @Environment(\.m3) private var m3
    @Environment(\.dismiss) private var dismiss
    @State private var store = TempoPitch.shared

    var body: some View {
        NavigationStack {
            ScrollView {
                VStack(alignment: .leading, spacing: 24) {
                    header
                    presets
                    control(
                        title: "Tempo",
                        value: String(format: "%.2f×", store.tempo),
                        binding: Binding(get: { store.tempo }, set: { store.set(tempo: ($0 * 100).rounded() / 100) }),
                        range: TempoPitch.tempoRange,
                        step: 0.05,
                        identifier: "tempo"
                    )
                    control(
                        title: "Pitch",
                        value: semitoneLabel,
                        binding: Binding(get: { store.semitones }, set: { store.set(pitch: TempoPitch.pitch(forSemitones: $0.rounded())) }),
                        range: TempoPitch.semitoneRange,
                        step: 1,
                        identifier: "pitch"
                    )
                }
                .padding(20)
            }
            .navigationTitle(Text("Tempo and pitch"))
            .navigationBarTitleDisplayMode(.inline)
            .toolbar {
                ToolbarItem(placement: .cancellationAction) {
                    Button("Reset") { store.reset() }
                        .disabled(store.isOriginal)
                }
                ToolbarItem(placement: .confirmationAction) {
                    Button("Done") { dismiss() }
                }
            }
        }
    }

    private var semitoneLabel: String {
        let value = Int(store.semitones.rounded())
        return value == 0 ? "0" : String(format: "%+d", value)
    }

    private var header: some View {
        Text(store.isOriginal ? "Plays as recorded." : "Applies to every song until you reset it.")
            .font(.m3(.bodyMedium))
            .foregroundStyle(m3.onSurfaceVariant)
    }

    private var presets: some View {
        LazyVGrid(columns: [GridItem(.adaptive(minimum: 104), spacing: 10)], spacing: 10) {
            ForEach(TempoPitchPreset.allCases) { preset in
                let selected = preset.matches(tempo: store.tempo, pitch: store.pitch)
                Button {
                    store.set(tempo: preset.values.tempo, pitch: preset.values.pitch)
                } label: {
                    VStack(spacing: 6) {
                        Image(systemName: preset.icon).font(.title3)
                        Text(preset.title).font(.m3(.labelLarge)).lineLimit(1).minimumScaleFactor(0.8)
                    }
                    .frame(maxWidth: .infinity, minHeight: 72)
                    .foregroundStyle(selected ? m3.onPrimaryContainer : m3.onSurface)
                    .background(selected ? m3.primaryContainer : m3.surfaceContainerHigh,
                                in: RoundedRectangle(cornerRadius: 16, style: .continuous))
                }
                .buttonStyle(.plain)
                .accessibilityAddTraits(selected ? .isSelected : [])
                .accessibilityIdentifier("tempoPreset.\(preset.rawValue)")
            }
        }
    }

    private func control(title: LocalizedStringKey, value: String, binding: Binding<Double>,
                         range: ClosedRange<Double>, step: Double, identifier: String) -> some View {
        VStack(alignment: .leading, spacing: 8) {
            HStack {
                Text(title).font(.m3(.titleMedium)).foregroundStyle(m3.onSurface)
                Spacer()
                Text(value)
                    .font(.m3(.titleMedium).monospacedDigit())
                    .foregroundStyle(m3.primary)
                    .contentTransition(.numericText())
            }
            HStack(spacing: 8) {
                Button { binding.wrappedValue = max(range.lowerBound, binding.wrappedValue - step) } label: {
                    Image(systemName: "minus").frame(width: 40, height: 40)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("Lower"))
                Slider(value: binding, in: range, step: step)
                    .tint(m3.primary)
                    .accessibilityIdentifier("tempoPitch.\(identifier)")
                Button { binding.wrappedValue = min(range.upperBound, binding.wrappedValue + step) } label: {
                    Image(systemName: "plus").frame(width: 40, height: 40)
                }
                .buttonStyle(.plain)
                .accessibilityLabel(Text("Higher"))
            }
        }
        .padding(16)
        .background(m3.surfaceContainer, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
    }
}
