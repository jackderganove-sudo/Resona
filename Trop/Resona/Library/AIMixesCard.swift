//
//  AIMixesCard.swift
//  Resona
//
//  Library row for the AI mixes (round 13): create or refresh them, see the
//  result or a clear message. The mixes themselves appear as playlists.
//

import SwiftUI

struct AIMixesCard: View {
    @Environment(\.m3) private var m3
    @State private var store = AIMixStore.shared
    var onCreated: () async -> Void

    var body: some View {
        VStack(alignment: .leading, spacing: 12) {
            HStack(spacing: 14) {
                Image(systemName: "sparkles")
                    .font(.title2)
                    .foregroundStyle(m3.onPrimaryContainer)
                    .frame(width: 48, height: 48)
                    .background(m3.primaryContainer, in: RoundedRectangle(cornerRadius: 14, style: .continuous))
                VStack(alignment: .leading, spacing: 2) {
                    Text("AI mixes")
                        .font(.m3(.titleMedium))
                        .foregroundStyle(m3.onSurface)
                    Text("Up to five mixes from your recent listening, with similar songs added.")
                        .font(.m3(.bodySmall))
                        .foregroundStyle(m3.onSurfaceVariant)
                        .fixedSize(horizontal: false, vertical: true)
                }
                Spacer(minLength: 8)
                Button {
                    Task {
                        await store.generate()
                        await onCreated()
                    }
                } label: {
                    if store.isRunning {
                        ProgressView()
                            .frame(minWidth: 44, minHeight: 44)
                    } else {
                        Label("Create", systemImage: "arrow.triangle.2.circlepath")
                            .labelStyle(.titleAndIcon)
                            .font(.m3(.labelLarge))
                            .padding(.horizontal, 16)
                            .frame(minHeight: 44)
                            .background(m3.primary, in: Capsule())
                            .foregroundStyle(m3.onPrimary)
                    }
                }
                .buttonStyle(.plain)
                .disabled(store.isRunning)
                .accessibilityIdentifier("aiMixesCreate")
            }
            if let message = store.message {
                Text(message)
                    .font(.m3(.bodySmall))
                    .foregroundStyle(m3.onSurfaceVariant)
                    .fixedSize(horizontal: false, vertical: true)
                    .accessibilityIdentifier("aiMixesMessage")
            }
        }
        .padding(16)
        .background(m3.surfaceContainer, in: RoundedRectangle(cornerRadius: 20, style: .continuous))
        .padding(.horizontal, 12)
        .padding(.bottom, 20)
    }
}
