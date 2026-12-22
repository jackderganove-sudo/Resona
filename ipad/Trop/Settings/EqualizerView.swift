//
//  EqualizerView.swift
//  Trop / Resona
//
//  10-band equalizer in Material 3: a graph whose points are dragged up and
//  down (±12 dB) with a dB axis on the left, the band frequency under every
//  point and a value bubble while dragging; presets as M3 filter chips.
//

import SwiftUI

struct EqualizerView: View {
    @Environment(\.settingsStore) private var settings
    @Environment(\.m3) private var m3
    @State private var dragIndex: Int?

    var body: some View {
        @Bindable var settings = settings

        ScrollView {
            VStack(spacing: 20) {
                SettingsPageTitle(title: "Equalizer")
                    .padding(.horizontal, 16)
                // EQ per output device (round 12).
                OutputEqHeader()
                    .padding(.horizontal, 16)
                // AutoEq headphone profile (round 16).
                AutoEqSection()
                    .padding(.horizontal, 16)
                VStack(spacing: 16) {
                    Toggle(isOn: $settings.equalizerEnabled) {
                        Text(LocalizedStringKey(settings.equalizerEnabled ? "Equalizer On" : "Equalizer Off"))
                            .font(.m3(.titleMedium, weight: .medium))
                            .foregroundStyle(m3.onSurface)
                    }
                    .toggleStyle(.m3)

                    EqualizerGraph(gains: $settings.equalizerGains, activeDrag: $dragIndex)
                        .frame(height: 280)
                        .opacity(settings.equalizerEnabled ? 1 : 0.55)
                }
                .padding(20)
                .background(m3.surfaceContainerLow, in: RoundedRectangle(cornerRadius: M3Shape.extraLarge, style: .continuous))
                .padding(.horizontal, 16)

                presetStrip(settings: settings)
            }
            .padding(.top, 16)
            .padding(.bottom, 24)
            .frame(maxWidth: 720)
            .frame(maxWidth: .infinity)
        }
        .m3ScreenBackground()
        .settingsPageChrome("Equalizer")
        .onChange(of: settings.equalizerEnabled) { _, _ in
            PlayerController.shared.applyPlaybackSettings()
        }
        // Remember every change for the current output (or for all devices).
        .onChange(of: settings.equalizerEnabled) { _, _ in recordIfEdited() }
        .onChange(of: settings.equalizerPresetID) { _, _ in recordIfEdited() }
        .onChange(of: dragIndex) { _, index in if index == nil { recordIfEdited() } }
    }

    /// Changes made by a device switch are not edits (they equal what the device resolves to).
    private func recordIfEdited() {
        let eq = OutputEqualizer.shared
        let now = OutputEqualizer.currentSnapshot()
        guard now != OutputEqRules.resolve(eq.state, key: eq.key) else { return }
        eq.recordEdit()
    }

    /// Presets as chips that wrap onto further lines — a horizontal strip
    /// was cut off hard at the column edge (simulator screenshots).
    private func presetStrip(settings: SettingsStore) -> some View {
        ChipFlowLayout(spacing: 10) {
            ForEach(EqualizerPresets.all, id: \.id) { preset in
                M3Chip(
                    title: String(localized: String.LocalizationValue(preset.name)),
                    isSelected: settings.equalizerPresetID == preset.id
                ) {
                    settings.equalizerGains = preset.gains
                    settings.equalizerPresetID = preset.id
                    PlayerController.shared.applyPlaybackSettings()
                }
            }
        }
        .padding(.horizontal, 16)
        .frame(maxWidth: .infinity, alignment: .leading)
    }
}

/// Left-aligned rows that wrap when the next item doesn't fit.
private struct ChipFlowLayout: Layout {
    var spacing: CGFloat = 8

    func sizeThatFits(proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) -> CGSize {
        let rows = arrange(width: proposal.width ?? .infinity, subviews: subviews)
        let height = rows.map(\.height).reduce(0, +) + spacing * CGFloat(max(0, rows.count - 1))
        let width = rows.map(\.width).max() ?? 0
        return CGSize(width: proposal.width ?? width, height: height)
    }

    func placeSubviews(in bounds: CGRect, proposal: ProposedViewSize, subviews: Subviews, cache: inout ()) {
        var y = bounds.minY
        for row in arrange(width: bounds.width, subviews: subviews) {
            var x = bounds.minX
            for index in row.indices {
                let size = subviews[index].sizeThatFits(.unspecified)
                subviews[index].place(at: CGPoint(x: x, y: y + (row.height - size.height) / 2), proposal: ProposedViewSize(size))
                x += size.width + spacing
            }
            y += row.height + spacing
        }
    }

    private struct Row { var indices: [Int] = []; var width: CGFloat = 0; var height: CGFloat = 0 }

    private func arrange(width: CGFloat, subviews: Subviews) -> [Row] {
        var rows: [Row] = [Row()]
        for index in subviews.indices {
            let size = subviews[index].sizeThatFits(.unspecified)
            let needed = rows[rows.count - 1].indices.isEmpty ? size.width : rows[rows.count - 1].width + spacing + size.width
            if needed > width, !rows[rows.count - 1].indices.isEmpty {
                rows.append(Row())
            }
            var row = rows[rows.count - 1]
            row.width = row.indices.isEmpty ? size.width : row.width + spacing + size.width
            row.height = max(row.height, size.height)
            row.indices.append(index)
            rows[rows.count - 1] = row
        }
        return rows.filter { !$0.indices.isEmpty }
    }
}

/// Interactive band graph: fixed x per band, y from the gain.
struct EqualizerGraph: View {
    @Environment(\.m3) private var m3
    @Binding var gains: [Double]
    @Binding var activeDrag: Int?

    /// Room on the left for the dB axis, at the bottom for frequencies.
    private let axisWidth: CGFloat = 46
    private let freqHeight: CGFloat = 24
    private let inset: CGFloat = 14
    private let axisValues: [Double] = [12, 6, 0, -6, -12]

    var body: some View {
        GeometryReader { geo in
            let plot = CGRect(
                x: axisWidth + inset,
                y: inset,
                width: max(1, geo.size.width - axisWidth - inset * 2),
                height: max(1, geo.size.height - freqHeight - inset * 2)
            )
            let points = gains.enumerated().map { point(index: $0.offset, gain: $0.element, in: plot) }

            ZStack(alignment: .topLeading) {
                // Grid + dB axis (vertical, left).
                ForEach(axisValues, id: \.self) { db in
                    let y = yFor(gain: db, in: plot)
                    Path { p in
                        p.move(to: CGPoint(x: plot.minX, y: y))
                        p.addLine(to: CGPoint(x: plot.maxX, y: y))
                    }
                    .stroke(m3.outlineVariant.opacity(db == 0 ? 0.9 : 0.45), style: StrokeStyle(lineWidth: 1, dash: db == 0 ? [] : [4, 4]))
                    Text(db > 0 ? "+\(Int(db)) dB" : "\(Int(db)) dB")
                        .font(.m3(.labelSmall))
                        .foregroundStyle(m3.onSurfaceVariant)
                        .frame(width: axisWidth, alignment: .trailing)
                        .position(x: axisWidth / 2, y: y)
                }

                if points.count >= 2 {
                    fillPath(points, plot: plot)
                        .fill(LinearGradient(colors: [m3.primary.opacity(0.28), m3.primary.opacity(0)], startPoint: .top, endPoint: .bottom))
                    linePath(points)
                        .stroke(m3.primary, style: StrokeStyle(lineWidth: 3, lineCap: .round, lineJoin: .round))
                }

                ForEach(Array(points.enumerated()), id: \.offset) { index, p in
                    let active = activeDrag == index
                    Circle()
                        .fill(m3.primary)
                        .frame(width: active ? 22 : 14, height: active ? 22 : 14)
                        .overlay(Circle().stroke(m3.onPrimary, lineWidth: 2))
                        .position(p)
                        .animation(M3Motion.fastSpatial, value: active)

                    // Frequency under every point.
                    Text(Self.label(for: equalizerFrequencies[safe: index] ?? 0))
                        .font(.m3(.labelSmall))
                        .foregroundStyle(active ? m3.primary : m3.onSurfaceVariant)
                        .fixedSize()
                        .position(x: p.x, y: geo.size.height - freqHeight / 2)

                    // Value bubble while dragging.
                    if active {
                        let gain = gains[index]
                        Text(gain > 0 ? "+\(Int(gain)) dB" : "\(Int(gain)) dB")
                            .font(.m3(.labelLarge, weight: .medium))
                            .foregroundStyle(m3.onPrimaryContainer)
                            .padding(.horizontal, 10)
                            .frame(height: 28)
                            .background(m3.primaryContainer, in: Capsule())
                            .fixedSize()
                            .position(x: p.x, y: max(14, p.y - 30))
                            .transition(.scale(scale: 0.6, anchor: .bottom).combined(with: .opacity))
                    }
                }
            }
            .frame(width: geo.size.width, height: geo.size.height, alignment: .topLeading)
            .contentShape(Rectangle())
            .gesture(
                DragGesture(minimumDistance: 0)
                    .onChanged { value in
                        let index = activeDrag ?? bandIndex(for: value.location.x, in: plot)
                        if activeDrag == nil { withAnimation(M3Motion.fastSpatial) { activeDrag = index } }
                        setGain(gain(for: value.location.y, in: plot), at: index)
                    }
                    .onEnded { _ in
                        withAnimation(M3Motion.fastSpatial) { activeDrag = nil }
                    }
            )
            .sensoryFeedback(.selection, trigger: activeDrag.map { gains[$0] })
        }
    }

    static func label(for hz: Double) -> String {
        hz >= 1000 ? (hz.truncatingRemainder(dividingBy: 1000) == 0 ? "\(Int(hz / 1000))k" : String(format: "%.1fk", hz / 1000)) : "\(Int(hz))"
    }

    private func yFor(gain: Double, in plot: CGRect) -> CGFloat {
        let normalized = (gain - equalizerMinGain) / (equalizerMaxGain - equalizerMinGain)
        return plot.minY + plot.height * CGFloat(1 - normalized)
    }

    private func point(index: Int, gain: Double, in plot: CGRect) -> CGPoint {
        let x = plot.minX + plot.width * CGFloat(index) / CGFloat(max(1, gains.count - 1))
        return CGPoint(x: x, y: yFor(gain: gain, in: plot))
    }

    /// Smooth response curve through the band points (round 13, like ArchiveTune
    /// 16.1's equalizer): Catmull-Rom segments, kept inside the plot.
    private func linePath(_ points: [CGPoint]) -> Path {
        var path = Path()
        path.move(to: points[0])
        for (from, to, control1, control2) in Self.curveSegments(points) {
            _ = from
            path.addCurve(to: to, control1: control1, control2: control2)
        }
        return path
    }

    /// Bezier segments (start, end, control 1, control 2) of a Catmull-Rom spline
    /// through `points`; the controls' y stays between the two neighbours so the
    /// curve never overshoots past a band's value.
    static func curveSegments(_ points: [CGPoint]) -> [(CGPoint, CGPoint, CGPoint, CGPoint)] {
        guard points.count >= 2 else { return [] }
        var segments: [(CGPoint, CGPoint, CGPoint, CGPoint)] = []
        for i in 0..<(points.count - 1) {
            let p0 = points[max(0, i - 1)], p1 = points[i], p2 = points[i + 1], p3 = points[min(points.count - 1, i + 2)]
            let low = min(p1.y, p2.y), high = max(p1.y, p2.y)
            let c1 = CGPoint(x: p1.x + (p2.x - p0.x) / 6, y: min(high, max(low, p1.y + (p2.y - p0.y) / 6)))
            let c2 = CGPoint(x: p2.x - (p3.x - p1.x) / 6, y: min(high, max(low, p2.y - (p3.y - p1.y) / 6)))
            segments.append((p1, p2, c1, c2))
        }
        return segments
    }

    private func fillPath(_ points: [CGPoint], plot: CGRect) -> Path {
        var path = linePath(points)
        path.addLine(to: CGPoint(x: points[points.count - 1].x, y: plot.maxY))
        path.addLine(to: CGPoint(x: points[0].x, y: plot.maxY))
        path.closeSubpath()
        return path
    }

    private func bandIndex(for x: CGFloat, in plot: CGRect) -> Int {
        let f = max(0, min(1, (x - plot.minX) / plot.width))
        return min(max(0, Int((f * CGFloat(gains.count - 1)).rounded())), gains.count - 1)
    }

    private func gain(for y: CGFloat, in plot: CGRect) -> Double {
        let f = max(0, min(1, (y - plot.minY) / plot.height))
        let gain = equalizerMinGain + (1 - Double(f)) * (equalizerMaxGain - equalizerMinGain)
        return min(equalizerMaxGain, max(equalizerMinGain, gain.rounded()))
    }

    private func setGain(_ gain: Double, at index: Int) {
        guard gains.indices.contains(index), gains[index] != gain else { return }
        gains[index] = gain
        SettingsStore.shared.equalizerPresetID = "custom"
        PlayerController.shared.applyPlaybackSettings()
    }
}
