//
//  CoverMorph.swift
//  Resona
//
//  Mini player cover → player cover morph (round 13, like ArchiveTune 16.1's
//  PlayerArtworkMorph). While the player sheet is dragged up or animates open
//  or closed, one flying cover moves and grows from the mini player's round
//  artwork to the player's cover; the two real covers are hidden meanwhile.
//  Both report their frames in the root coordinate space. When the current
//  player layout has no main cover (lyrics, video, immersive), nothing is
//  reported and there is no morph.
//

import SwiftUI

@MainActor
@Observable
final class CoverMorph {
    static let shared = CoverMorph()
    static let space = "resona.root"

    /// Mini player artwork, round.
    var miniFrame: CGRect = .zero
    /// Player cover as laid out (moves with the sheet while dragging).
    var playerFrame: CGRect = .zero
    var playerCornerRadius: CGFloat = M3Shape.large
    /// The flying cover is on screen; the real covers stay hidden.
    var isShowing = false

    var hasFrames: Bool { miniFrame.width > 0 && playerFrame.width > 0 }

    /// Shows the flying cover (not with "Reduce motion").
    func begin() {
        guard hasFrames, !isShowing, !UIAccessibility.isReduceMotionEnabled else { return }
        isShowing = true
    }

    func end() { isShowing = false }

    static func lerp(_ a: CGFloat, _ b: CGFloat, _ t: CGFloat) -> CGFloat { a + (b - a) * t }

    /// Where the cover is at `expansion` (0 = mini player, 1 = player).
    /// `sheetOffset` is the sheet's current offset, removed from the player frame
    /// so the target is the cover's place in the open player.
    static func frame(mini: CGRect, player: CGRect, sheetOffset: CGFloat, expansion: CGFloat) -> CGRect {
        let target = player.offsetBy(dx: 0, dy: -sheetOffset)
        let t = min(1, max(0, expansion))
        return CGRect(
            x: lerp(mini.minX, target.minX, t),
            y: lerp(mini.minY, target.minY, t),
            width: lerp(mini.width, target.width, t),
            height: lerp(mini.height, target.height, t)
        )
    }
}

/// The flying cover, drawn by ContentView above the player sheet.
struct CoverMorphOverlay: View {
    let expansion: CGFloat
    let sheetOffset: CGFloat
    @Bindable private var np = NowPlaying.shared
    private let morph = CoverMorph.shared

    var body: some View {
        let rect = CoverMorph.frame(mini: morph.miniFrame, player: morph.playerFrame, sheetOffset: sheetOffset, expansion: expansion)
        let radius = CoverMorph.lerp(morph.miniFrame.width / 2, morph.playerCornerRadius, min(1, max(0, expansion)))
        Group {
            if let image = np.thumbnailUIImage {
                Image(uiImage: image).resizable().scaledToFill()
            } else {
                Color.white.opacity(0.14)
            }
        }
        .frame(width: rect.width, height: rect.height)
        .clipShape(RoundedRectangle(cornerRadius: radius, style: .continuous))
        .shadow(color: .black.opacity(0.28 * expansion), radius: 18 * expansion, y: 8 * expansion)
        .position(x: rect.midX, y: rect.midY)
        .allowsHitTesting(false)
        .accessibilityHidden(true)
    }
}

extension View {
    /// Reports this view's frame in the root space to the cover morph.
    func coverMorphFrame(_ keyPath: ReferenceWritableKeyPath<CoverMorph, CGRect>) -> some View {
        onGeometryChange(for: CGRect.self) { proxy in
            proxy.frame(in: .named(CoverMorph.space))
        } action: { frame in
            CoverMorph.shared[keyPath: keyPath] = frame
        }
        .onDisappear { CoverMorph.shared[keyPath: keyPath] = .zero }
    }
}
