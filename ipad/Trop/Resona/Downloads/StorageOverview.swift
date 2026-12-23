//
//  StorageOverview.swift
//  Resona
//
//  Storage overview (round 13, like ArchiveTune 16.1's storage screen):
//  what Resona uses in total, a stacked bar by category (downloads, images,
//  lyrics), a legend with size and share, and the device's free space.
//

import SwiftUI

struct StorageBreakdown: Equatable {
    struct Part: Equatable, Identifiable {
        enum Kind: String { case downloads, images, lyrics }
        let kind: Kind
        let bytes: Int64
        var id: String { kind.rawValue }
    }

    let parts: [Part]
    var total: Int64 { parts.reduce(0) { $0 + max(0, $1.bytes) } }

    init(downloads: Int64, images: Int64?, lyrics: Int64?) {
        parts = [
            Part(kind: .downloads, bytes: max(0, downloads)),
            Part(kind: .images, bytes: max(0, images ?? 0)),
            Part(kind: .lyrics, bytes: max(0, lyrics ?? 0))
        ]
    }

    /// Share of the total (0…1); 0 for an empty total.
    func fraction(of part: Part) -> Double {
        total > 0 ? Double(part.bytes) / Double(total) : 0
    }

    struct Segment: Identifiable, Equatable {
        let part: Part
        let fraction: Double
        var id: String { part.id }
    }

    /// Bar segments that are visible (at least 1 %, so tiny caches still show as a sliver).
    var visibleSegments: [Segment] {
        guard total > 0 else { return [] }
        let raw = parts.filter { $0.bytes > 0 }.map { Segment(part: $0, fraction: max(0.01, fraction(of: $0))) }
        let sum = raw.reduce(0) { $0 + $1.fraction }
        return raw.map { Segment(part: $0.part, fraction: $0.fraction / sum) }
    }
}

struct StorageOverviewCard: View {
    @Environment(\.m3) private var m3
    let breakdown: StorageBreakdown
    let trackCount: Int
    @State private var deviceFree: Int64?
    @State private var deviceTotal: Int64?

    var body: some View {
        VStack(alignment: .leading, spacing: 14) {
            HStack(alignment: .firstTextBaseline) {
                VStack(alignment: .leading, spacing: 2) {
                    Text("Resona is using")
                        .font(.m3(.labelLarge))
                        .foregroundStyle(m3.onSurfaceVariant)
                    Text(bytes(breakdown.total))
                        .font(.m3(.headlineMedium, weight: .medium))
                        .foregroundStyle(m3.onSurface)
                        .contentTransition(.numericText())
                }
                Spacer(minLength: 8)
                Text(L10n.offlineTracks(trackCount))
                    .font(.m3(.bodyMedium))
                    .foregroundStyle(m3.onSurfaceVariant)
            }

            bar

            VStack(spacing: 8) {
                ForEach(breakdown.parts) { part in
                    HStack(spacing: 10) {
                        Circle().fill(color(part.kind)).frame(width: 10, height: 10)
                        Text(title(part.kind))
                            .font(.m3(.bodyMedium))
                            .foregroundStyle(m3.onSurface)
                        Spacer()
                        Text("\(bytes(part.bytes)) · \(Int((breakdown.fraction(of: part) * 100).rounded())) %")
                            .font(.m3(.bodyMedium).monospacedDigit())
                            .foregroundStyle(m3.onSurfaceVariant)
                    }
                    .accessibilityElement(children: .combine)
                }
            }

            if let deviceFree, let deviceTotal {
                Text(String(format: String(localized: "%@ free of %@ on this device"),
                            bytes(deviceFree), bytes(deviceTotal)))
                    .font(.m3(.bodySmall))
                    .foregroundStyle(m3.onSurfaceVariant)
            }
        }
        .padding(.vertical, 8)
        .task { loadDeviceSpace() }
        .accessibilityIdentifier("storage.overview")
    }

    private var bar: some View {
        GeometryReader { geo in
            HStack(spacing: 3) {
                if breakdown.visibleSegments.isEmpty {
                    Capsule().fill(m3.surfaceContainerHighest)
                } else {
                    ForEach(breakdown.visibleSegments) { segment in
                        RoundedRectangle(cornerRadius: 6, style: .continuous)
                            .fill(color(segment.part.kind))
                            .frame(width: max(4, (geo.size.width - 6) * segment.fraction))
                    }
                }
            }
        }
        .frame(height: 14)
        .clipShape(Capsule())
        .animation(M3Motion.defaultSpatial, value: breakdown)
        .accessibilityHidden(true)
    }

    private func color(_ kind: StorageBreakdown.Part.Kind) -> Color {
        switch kind {
        case .downloads: return m3.primary
        case .images: return m3.tertiary
        case .lyrics: return m3.secondary
        }
    }

    private func title(_ kind: StorageBreakdown.Part.Kind) -> LocalizedStringKey {
        switch kind {
        case .downloads: return "Downloads"
        case .images: return "Images"
        case .lyrics: return "Lyrics"
        }
    }

    private func bytes(_ value: Int64) -> String {
        ByteCountFormatter.string(fromByteCount: value, countStyle: .file)
    }

    private func loadDeviceSpace() {
        let url = URL(fileURLWithPath: NSHomeDirectory())
        let values = try? url.resourceValues(forKeys: [.volumeAvailableCapacityForImportantUsageKey, .volumeTotalCapacityKey])
        deviceFree = values?.volumeAvailableCapacityForImportantUsage
        deviceTotal = (values?.volumeTotalCapacity).map(Int64.init)
    }
}
