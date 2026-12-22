//
//  AutoEqSection.swift
//  Resona
//
//  Round 16: AutoEq card in the EQ screen (same as Android's AutoEqCard) and the
//  app-wide question "Use the AutoEq profile for <model>?" when a headphone connects.
//

import SwiftUI

struct AutoEqSection: View {
    @Environment(\.settingsStore) private var settings
    @Environment(\.m3) private var m3
    @State private var query = ""
    @State private var results: [AutoEqProfile] = []
    @State private var online: [AutoEqLibrary.OnlineEntry]?
    @State private var loadingOnline = false
    @State private var strength: Double = 100

    private var profile: AutoEqProfile? { AutoEqProfile.parse(line: settings.autoEqProfile) }

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            Text("AutoEq headphone profile")
                .font(.m3(.titleSmall, weight: .semibold))
                .foregroundStyle(m3.onSurface)
            Text("Corrects the sound of your headphone model (measurements from AutoEq)")
                .font(.m3(.bodySmall))
                .foregroundStyle(m3.onSurfaceVariant)
            if let profile {
                Text(String(format: String(localized: "%1$@ · measured by %2$@"), profile.name, profile.source))
                    .font(.m3(.bodyLarge, weight: .medium))
                    .foregroundStyle(m3.onSurface)
                    .accessibilityIdentifier("autoeq.current")
                AutoEqCurve(profile: profile, strength: strength / 100)
                    .stroke(m3.primary, lineWidth: 2)
                    .frame(height: 72)
                    .background(alignment: .center) { Rectangle().fill(m3.outlineVariant).frame(height: 1) }
                Text(String(format: String(localized: "Strength %d %%"), Int(strength.rounded())))
                    .font(.m3(.bodyMedium))
                    .foregroundStyle(m3.onSurface)
                Slider(value: $strength, in: 0...100, step: 5, onEditingChanged: { editing in
                    if !editing { OutputEqualizer.shared.setAutoEq(profile, strength: Int(strength.rounded())) }
                })
                .tint(m3.primary)
                Text(String(format: String(localized: "Preamp %@ dB against clipping"),
                            String(format: "%.1f", AutoEqMath.preamp(profile, strength: strength / 100))))
                    .font(.m3(.bodySmall))
                    .foregroundStyle(m3.onSurfaceVariant)
                Button("Remove profile") { OutputEqualizer.shared.setAutoEq(nil, strength: 100) }
                    .font(.m3(.labelLarge, weight: .semibold))
                    .foregroundStyle(m3.primary)
            } else {
                Text("No profile")
                    .font(.m3(.bodyLarge))
                    .foregroundStyle(m3.onSurface)
            }
            TextField(String(localized: "Search model"), text: $query)
                .textFieldStyle(.roundedBorder)
                .autocorrectionDisabled()
                .textInputAutocapitalization(.never)
                .accessibilityIdentifier("autoeq.search")
            ForEach(results) { p in
                resultRow(p.name, p.source) { choose(p) }
            }
            if !query.isEmpty {
                if loadingOnline {
                    ProgressView().padding(8)
                } else if let online {
                    if online.isEmpty {
                        Text("Nothing found online")
                            .font(.m3(.bodySmall))
                            .foregroundStyle(m3.onSurfaceVariant)
                    }
                    ForEach(online) { entry in
                        resultRow(entry.name, entry.source) {
                            loadingOnline = true
                            Task {
                                if let p = await AutoEqLibrary.shared.fetch(entry) { choose(p) }
                                loadingOnline = false
                            }
                        }
                    }
                } else {
                    Button("Search online in all AutoEq sources") {
                        loadingOnline = true
                        Task {
                            online = await AutoEqLibrary.shared.searchOnline(query)
                            loadingOnline = false
                        }
                    }
                    .font(.m3(.labelLarge, weight: .semibold))
                    .foregroundStyle(m3.primary)
                }
            }
            Text("Profiles: AutoEq by Jaakko Pasanen (MIT)")
                .font(.m3(.labelSmall))
                .foregroundStyle(m3.onSurfaceVariant)
        }
        .padding(20)
        .frame(maxWidth: .infinity, alignment: .leading)
        .background(m3.surfaceContainerLow, in: RoundedRectangle(cornerRadius: M3Shape.extraLarge, style: .continuous))
        .onAppear { strength = Double(settings.autoEqStrength) }
        .onChange(of: settings.autoEqStrength) { _, value in strength = Double(value) }
        .task(id: query) {
            online = nil
            guard !query.isEmpty else { results = []; return }
            try? await Task.sleep(for: .milliseconds(150))
            guard !Task.isCancelled else { return }
            results = await AutoEqLibrary.shared.search(query)
        }
    }

    private func choose(_ p: AutoEqProfile) {
        OutputEqualizer.shared.setAutoEq(p, strength: 100)
        strength = 100
        query = ""
    }

    private func resultRow(_ name: String, _ source: String, action: @escaping () -> Void) -> some View {
        Button(action: action) {
            VStack(alignment: .leading, spacing: 2) {
                Text(name).font(.m3(.bodyLarge)).foregroundStyle(m3.onSurface).lineLimit(1)
                Text(source).font(.m3(.bodySmall)).foregroundStyle(m3.onSurfaceVariant)
            }
            .frame(maxWidth: .infinity, alignment: .leading)
            .padding(.vertical, 6)
            .contentShape(Rectangle())
        }
        .buttonStyle(.plain)
    }
}

/// Combined response 20 Hz – 20 kHz (±12 dB or the curve's own range).
struct AutoEqCurve: Shape {
    var profile: AutoEqProfile
    var strength: Double

    func path(in rect: CGRect) -> Path {
        let points = AutoEqMath.frequencyGrid(perOctave: 6).map { AutoEqMath.response(profile, strength: strength, at: $0) }
        let range = max(12, points.map(abs).max() ?? 12)
        var path = Path()
        for (i, db) in points.enumerated() {
            let x = rect.minX + rect.width * CGFloat(i) / CGFloat(max(1, points.count - 1))
            let y = rect.midY - CGFloat(db / range) * rect.height / 2 * 0.9
            if i == 0 { path.move(to: CGPoint(x: x, y: y)) } else { path.addLine(to: CGPoint(x: x, y: y)) }
        }
        return path
    }
}

/// App-wide alert: "Use the AutoEq profile for <model>?".
struct AutoEqSuggestionModifier: ViewModifier {
    private let eq = OutputEqualizer.shared

    func body(content: Content) -> some View {
        content.alert(
            Text("AutoEq profile"),
            isPresented: Binding(get: { eq.autoEqSuggestion != nil }, set: { if !$0 { eq.answerAutoEqSuggestion(use: false) } }),
            presenting: eq.autoEqSuggestion
        ) { _ in
            Button("Use") { eq.answerAutoEqSuggestion(use: true) }
            Button("Never for this device") { eq.answerAutoEqSuggestion(use: false, never: true) }
            Button("Not now", role: .cancel) { eq.answerAutoEqSuggestion(use: false) }
        } message: { suggestion in
            Text(String(format: String(localized: "Use the AutoEq profile for %1$@? It is saved as the EQ for %2$@."),
                        suggestion.profile.name, suggestion.deviceName))
        }
    }
}
