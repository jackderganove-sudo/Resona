//
//  SourceBadgeView.swift
//  Resona
//
//  Round 17: small origin badge for content that is not from YouTube Music (the
//  default source gets none). Subtitle size, translucent pill, light/dark readable.
//  Mixcloud: neutral cloud symbol + "Mixcloud" (Mixcloud grants no logo licence to
//  third-party apps). SoundCloud: the official orange Cloudmark (allowed unchanged,
//  linked to soundcloud.com). Same look as SourceBadge.kt on Android.
//

import SwiftUI

struct SourceBadgeView: View {
    let source: SourceID

    init(_ source: SourceID) { self.source = source }
    init(mediaId: String?) { self.source = ResonaSources.source(of: mediaId) }

    var body: some View {
        if source != .youtube {
            HStack(spacing: 3) {
                if source == .soundcloud {
                    Image("SoundCloudMark")
                        .resizable()
                        .scaledToFit()
                        .frame(width: 13, height: 13)
                } else {
                    Image(systemName: "cloud.fill")
                        .font(.system(size: 9, weight: .semibold))
                }
                Text(source.displayName)
                    .font(.caption2.weight(.medium))
                    .lineLimit(1)
            }
            .foregroundStyle(.secondary)
            .padding(.horizontal, 6)
            .padding(.vertical, 1)
            .background(Capsule().fill(Color.primary.opacity(0.08)))
            .accessibilityElement(children: .ignore)
            .accessibilityLabel(Text("via \(source.displayName)"))
        }
    }
}
