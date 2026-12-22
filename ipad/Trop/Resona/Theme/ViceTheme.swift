//
//  ViceTheme.swift
//  Resona
//
//  "Vice" theme: fixed sunset colours (pink / orange / purple) for the whole app.
//  Emil, 13.12.2026: app icon, app colours and a neon glow on the player buttons.
//  Twin of Resona-Android's resona/ViceTheme.kt; colours match the Vice app icon.
//

import SwiftUI

enum ViceTheme {
    /// Alternate icon name of the Vice app icon; choosing it turns the theme on.
    static let iconName = "AppIcon-ThemeVice"

    static let deepNight = RGB(hex: 0x14062A)
    static let night = RGB(hex: 0x2B0F4F)
    static let magenta = RGB(hex: 0xC2187A)
    static let pink = RGB(hex: 0xFF4FA0)
    static let orange = RGB(hex: 0xFF6A3D)
    static let gold = RGB(hex: 0xFFC15E)
    static let sunTop = RGB(hex: 0xFFE7A0)

    static let defaultsKey = "resona.theme.vice"

    /// Night-purple scheme with pink/orange accents (always dark).
    static func scheme(pureBlack: Bool) -> M3Scheme {
        var s = M3Scheme.generate(seed: pink, dark: true, pureBlack: pureBlack)
        s.primary = pink.color
        s.onPrimary = RGB(hex: 0x2A0018).color
        s.secondary = orange.color
        s.onSecondary = RGB(hex: 0x2A0A00).color
        s.onBackground = RGB(hex: 0xFFEAF4).color
        s.onSurface = RGB(hex: 0xFFEAF4).color
        s.onSurfaceVariant = RGB(hex: 0xE3C6E0).color
        s.outline = RGB(hex: 0x9C6FA8).color
        s.outlineVariant = RGB(hex: 0x4E2D6E).color
        guard !pureBlack else { return s }
        s.background = RGB(hex: 0x170A2C).color
        s.surface = RGB(hex: 0x170A2C).color
        s.surfaceDim = RGB(hex: 0x12071F).color
        s.surfaceBright = RGB(hex: 0x3A1F5E).color
        s.surfaceContainerLowest = RGB(hex: 0x12071F).color
        s.surfaceContainerLow = RGB(hex: 0x1E0F38).color
        s.surfaceContainer = RGB(hex: 0x241243).color
        s.surfaceContainerHigh = RGB(hex: 0x2D1752).color
        s.surfaceContainerHighest = RGB(hex: 0x371D61).color
        s.surfaceVariant = RGB(hex: 0x371D61).color
        return s
    }

    /// Accent for the player controls: neon pink with white glyphs.
    static var playerAccent: PlayerAccent { PlayerAccent(container: pink.color, on: .white) }
}

// MARK: - Neon glow

private struct ViceGlow: ViewModifier {
    let radius: CGFloat
    func body(content: Content) -> some View {
        if ThemeStore.shared.vice {
            content
                .shadow(color: ViceTheme.pink.color.opacity(0.85), radius: radius)
                .shadow(color: ViceTheme.pink.color.opacity(0.45), radius: radius * 2)
        } else {
            content
        }
    }
}

extension View {
    /// Pink neon glow behind a control, only while the Vice theme is on.
    func viceGlow(radius: CGFloat = 10) -> some View {
        modifier(ViceGlow(radius: radius))
    }
}
