//
//  DownloadOverview.swift
//  Resona
//
//  Download overview (round 13, like ArchiveTune 16.1's download screen):
//  "Downloaded" and "In progress" tabs, the downloaded songs sortable by
//  date, name or size with their total size, and the queue as one card
//  with overall progress ("12.3 MB of 58.0 MB"), running and waiting songs
//  and a button that cancels them all.
//

import SwiftUI

enum DownloadSortField: String, CaseIterable, Identifiable {
    case date, name, size
    var id: String { rawValue }

    var title: LocalizedStringKey {
        switch self {
        case .date: return "Date added"
        case .name: return "Name"
        case .size: return "Size"
        }
    }
}

enum DownloadOverviewTab: String, CaseIterable, Identifiable {
    case downloaded, inProgress
    var id: String { rawValue }
}

enum DownloadOverview {
    /// Downloaded songs in the chosen order; ties fall back to title and id so
    /// the list never jumps between reloads.
    static func sorted(_ tracks: [DownloadedTrackEntity], sizes: [String: Int64],
                       field: DownloadSortField, ascending: Bool) -> [DownloadedTrackEntity] {
        func byName(_ a: DownloadedTrackEntity, _ b: DownloadedTrackEntity) -> Bool {
            let order = a.title.localizedStandardCompare(b.title)
            if order != .orderedSame { return order == .orderedAscending }
            let artists = a.artist.localizedStandardCompare(b.artist)
            if artists != .orderedSame { return artists == .orderedAscending }
            return a.id < b.id
        }
        let ordered = tracks.sorted { a, b in
            switch field {
            case .name:
                return byName(a, b)
            case .date:
                if a.downloadedAt != b.downloadedAt { return a.downloadedAt < b.downloadedAt }
                return byName(a, b)
            case .size:
                let sa = sizes[a.id] ?? 0, sb = sizes[b.id] ?? 0
                if sa != sb { return sa < sb }
                return byName(a, b)
            }
        }
        return ascending ? ordered : ordered.reversed()
    }

    struct Queue: Equatable {
        var running: Int
        var waiting: Int
        var failed: Int
        /// Mean progress over running and waiting songs (waiting ones count as 0).
        var progress: Double
        var bytesDone: Int64
        /// Known only when every running song reports a total.
        var bytesTotal: Int64?

        var isEmpty: Bool { running + waiting == 0 }
        var percent: Int { Int((progress * 100).rounded()) }
    }

    static func queue(running: [String: Double], waiting: Int, failed: Int,
                      bytes: [String: (done: Int64, total: Int64?)]) -> Queue {
        let count = running.count + max(0, waiting)
        let progress = count > 0
            ? running.values.reduce(0) { $0 + min(1, max(0, $1)) } / Double(count)
            : 0
        var done: Int64 = 0
        var total: Int64? = running.isEmpty ? nil : 0
        for id in running.keys {
            let entry = bytes[id]
            done += max(0, entry?.done ?? 0)
            if let known = entry?.total, known > 0, let sum = total {
                total = sum + known
            } else {
                total = nil
            }
        }
        return Queue(running: running.count, waiting: max(0, waiting), failed: max(0, failed),
                     progress: progress, bytesDone: done, bytesTotal: total)
    }

    static func byteText(_ value: Int64) -> String {
        ByteCountFormatter.string(fromByteCount: value, countStyle: .file)
    }

    /// "12.3 MB of 58.0 MB", or just "12.3 MB" while a total is unknown.
    static func progressText(_ queue: Queue) -> String {
        guard let total = queue.bytesTotal, total > 0 else { return byteText(queue.bytesDone) }
        return String(format: String(localized: "%@ of %@"), byteText(queue.bytesDone), byteText(total))
    }
}

/// Count and size of the downloaded songs with the sort menu.
struct DownloadOverviewBar: View {
    @Environment(\.m3) private var m3
    let trackCount: Int
    let totalBytes: Int64?
    @Binding var field: DownloadSortField
    @Binding var ascending: Bool

    var body: some View {
        HStack(spacing: 12) {
            VStack(alignment: .leading, spacing: 2) {
                Text(L10n.offlineTracks(trackCount))
                    .font(.m3(.titleSmall, weight: .medium))
                    .foregroundStyle(m3.onSurface)
                if let totalBytes {
                    Text(DownloadOverview.byteText(totalBytes))
                        .font(.m3(.bodySmall))
                        .foregroundStyle(m3.onSurfaceVariant)
                        .contentTransition(.numericText())
                }
            }
            Spacer(minLength: 8)
            Menu {
                Picker("Sort by", selection: $field) {
                    ForEach(DownloadSortField.allCases) { option in
                        Text(option.title).tag(option)
                    }
                }
                Picker("Order", selection: $ascending) {
                    Text("Ascending").tag(true)
                    Text("Descending").tag(false)
                }
            } label: {
                Label {
                    Text(field.title)
                } icon: {
                    Image(systemName: ascending ? "arrow.up" : "arrow.down")
                }
                .font(.m3(.labelLarge))
                .padding(.horizontal, 12)
                .padding(.vertical, 8)
                .background { ResonaGlassBackground(shape: Capsule()) }
            }
            .accessibilityIdentifier("downloads.sort")
        }
    }
}

/// Overall progress of the download queue.
struct DownloadQueueCard: View {
    @Environment(\.m3) private var m3
    let queue: DownloadOverview.Queue
    let onCancelAll: () -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 10) {
            HStack(alignment: .firstTextBaseline) {
                Text("\(queue.percent) %")
                    .font(.m3(.headlineSmall, weight: .medium))
                    .foregroundStyle(m3.onSurface)
                    .monospacedDigit()
                    .contentTransition(.numericText())
                Spacer(minLength: 8)
                Text(DownloadOverview.progressText(queue))
                    .font(.m3(.bodyMedium))
                    .foregroundStyle(m3.onSurfaceVariant)
                    .monospacedDigit()
            }
            ProgressView(value: queue.progress)
                .tint(m3.primary)
            HStack {
                Text(String(format: String(localized: "%lld running, %lld waiting"),
                            Int64(queue.running), Int64(queue.waiting)))
                    .font(.m3(.bodySmall))
                    .foregroundStyle(m3.onSurfaceVariant)
                if queue.failed > 0 {
                    Text(String(format: String(localized: "%lld failed"), Int64(queue.failed)))
                        .font(.m3(.bodySmall))
                        .foregroundStyle(m3.error)
                }
                Spacer(minLength: 8)
                Button(role: .destructive, action: onCancelAll) {
                    Text("Cancel all")
                }
                .font(.m3(.labelLarge))
                .accessibilityIdentifier("downloads.cancelAll")
            }
        }
        .padding(16)
        .background(m3.surfaceContainerLow, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
        .animation(M3Motion.defaultSpatial, value: queue)
        .accessibilityIdentifier("downloads.queue")
    }
}
