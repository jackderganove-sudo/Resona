//
//  ViceTheme.swift
//  Resona
//
//  "Vice" theme: a home-made Miami-sunset look (pink / orange / purple, palms,
//  neon). All artwork is drawn in code; no third-party game art, logos or fonts.
//  Twin of Resona-Android's resona/ViceTheme.kt; colours match the Vice app icon.
//  Headline font: Righteous (SIL Open Font License, Resona/Fonts/OFL-Righteous.txt).
//

import SwiftUI
import UIKit

enum ViceTheme {
    /// Alternate icon name of the Vice app icon; choosing it turns the theme on.
    static let iconName = "AppIcon-ThemeVice"
    static let headlineFontName = "Righteous-Regular"

    static let deepNight = RGB(hex: 0x14062A)
    static let night = RGB(hex: 0x2B0F4F)
    static let magenta = RGB(hex: 0xC2187A)
    static let pink = RGB(hex: 0xFF4FA0)
    static let orange = RGB(hex: 0xFF6A3D)
    static let gold = RGB(hex: 0xFFC15E)
    static let sunTop = RGB(hex: 0xFFE7A0)

    /// Read by `Font.m3` (non-isolated, so it reads the stored flag directly).
    static let defaultsKey = "resona.theme.vice"
    static var isOn: Bool { UserDefaults.standard.bool(forKey: defaultsKey) }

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

    static func usesHeadlineFont(_ style: M3TypeStyle) -> Bool {
        switch style {
        case .displayLarge, .displayMedium, .displaySmall,
             .headlineLarge, .headlineMedium, .headlineSmall, .titleLarge: true
        default: false
        }
    }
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

// MARK: - Player background

/// Sunset sky, striped sun on the horizon, dark sea with neon reflections and
/// palm silhouettes. The lower half stays dark so the white controls keep their
/// contrast. The reflections drift while music plays and stand still otherwise.
struct ViceSunsetBackground: View {
    var animate: Bool

    var body: some View {
        Group {
            if animate {
                TimelineView(.animation(minimumInterval: 1 / 30)) { context in
                    let t = context.date.timeIntervalSinceReferenceDate
                    canvas(phase: CGFloat(t.truncatingRemainder(dividingBy: 6) / 6))
                }
            } else {
                canvas(phase: 0)
            }
        }
        .ignoresSafeArea()
    }

    private func canvas(phase: CGFloat) -> some View {
        Canvas { ctx, size in
            Self.draw(in: &ctx, size: size, phase: phase)
        }
    }

    private static func draw(in ctx: inout GraphicsContext, size: CGSize, phase: CGFloat) {
        let w = size.width, h = size.height
        let horizon = h * 0.52
        let v = ViceTheme.self

        // Sky
        ctx.fill(
            Path(CGRect(x: 0, y: 0, width: w, height: horizon)),
            with: .linearGradient(
                Gradient(stops: [
                    .init(color: v.deepNight.color, location: 0),
                    .init(color: v.night.color, location: 0.35),
                    .init(color: v.magenta.color, location: 0.70),
                    .init(color: v.orange.color, location: 0.90),
                    .init(color: v.gold.color, location: 1),
                ]),
                startPoint: .zero, endPoint: CGPoint(x: 0, y: horizon)
            )
        )

        // Stars
        let stars: [(CGFloat, CGFloat)] = [(0.12, 0.08), (0.31, 0.15), (0.47, 0.05), (0.66, 0.12),
                                           (0.83, 0.07), (0.91, 0.19), (0.22, 0.22), (0.58, 0.24)]
        for (x, y) in stars {
            ctx.fill(Path(ellipseIn: CGRect(x: w * x - 1.6, y: h * y - 1.6, width: 3.2, height: 3.2)),
                     with: .color(.white.opacity(0.55)))
        }

        // Sun: glow, gradient disc, horizontal cut-outs in its lower half
        let r = min(w, h) * 0.30
        let c = CGPoint(x: w / 2, y: horizon - r * 0.35)
        ctx.fill(
            Path(ellipseIn: CGRect(x: c.x - r * 1.9, y: c.y - r * 1.9, width: r * 3.8, height: r * 3.8)),
            with: .radialGradient(Gradient(colors: [v.pink.color.opacity(0.55), .clear]),
                                  center: c, startRadius: 0, endRadius: r * 1.9)
        )
        ctx.fill(
            Path(ellipseIn: CGRect(x: c.x - r, y: c.y - r, width: r * 2, height: r * 2)),
            with: .linearGradient(Gradient(colors: [v.sunTop.color, v.pink.color]),
                                  startPoint: CGPoint(x: c.x, y: c.y - r), endPoint: CGPoint(x: c.x, y: c.y + r))
        )
        for i in 0..<6 {
            let t = CGFloat(i) / 6
            let y = c.y + r * (0.05 + t * 0.95)
            ctx.fill(Path(CGRect(x: c.x - r, y: y, width: r * 2, height: r * (0.025 + t * 0.06))),
                     with: .color(v.orange.color))
        }

        // Sea
        ctx.fill(
            Path(CGRect(x: 0, y: horizon, width: w, height: h - horizon)),
            with: .linearGradient(
                Gradient(stops: [
                    .init(color: v.magenta.color.opacity(0.9), location: 0),
                    .init(color: v.night.color, location: 0.12),
                    .init(color: v.deepNight.color, location: 1),
                ]),
                startPoint: CGPoint(x: 0, y: horizon), endPoint: CGPoint(x: 0, y: h)
            )
        )
        for i in 0..<9 {
            let t = CGFloat(i) / 9
            let y = horizon + (h - horizon) * (0.03 + t * t * 0.55)
            let half = r * (0.9 - t * 0.55) * (0.85 + 0.15 * sin((phase * 2 + t) * 2 * .pi))
            let alpha = max(0.08, 0.75 - t * 0.65)
            var line = Path()
            line.move(to: CGPoint(x: c.x - half, y: y))
            line.addLine(to: CGPoint(x: c.x + half, y: y))
            ctx.stroke(line, with: .color((i % 2 == 0 ? v.pink : v.gold).color.opacity(alpha)),
                       style: StrokeStyle(lineWidth: 2 + 3 * (1 - t), lineCap: .round))
        }
        var horizonLine = Path()
        horizonLine.move(to: CGPoint(x: 0, y: horizon))
        horizonLine.addLine(to: CGPoint(x: w, y: horizon))
        ctx.stroke(horizonLine, with: .color(v.pink.color.opacity(0.9)), lineWidth: 1.5)

        // Palms
        let unit = min(w, h * 0.6)
        let palm = Color(red: 11 / 255, green: 4 / 255, blue: 24 / 255)
        drawPalm(in: &ctx, base: CGPoint(x: w * 0.10, y: horizon + unit * 0.22), height: unit * 0.78, lean: -0.10, color: palm, sway: phase)
        drawPalm(in: &ctx, base: CGPoint(x: w * 0.24, y: horizon + unit * 0.28), height: unit * 0.52, lean: 0.06, color: palm, sway: phase + 0.3)
        drawPalm(in: &ctx, base: CGPoint(x: w * 0.90, y: horizon + unit * 0.24), height: unit * 0.70, lean: 0.12, color: palm, sway: phase + 0.6)

        // Darker behind title, times and controls
        ctx.fill(
            Path(CGRect(x: 0, y: h * 0.6, width: w, height: h * 0.4)),
            with: .linearGradient(Gradient(colors: [.clear, .black.opacity(0.55)]),
                                  startPoint: CGPoint(x: 0, y: h * 0.6), endPoint: CGPoint(x: 0, y: h))
        )
    }

    private static func drawPalm(in ctx: inout GraphicsContext, base: CGPoint, height: CGFloat,
                                 lean: CGFloat, color: Color, sway: CGFloat) {
        let top = CGPoint(x: base.x + height * lean, y: base.y - height)
        var trunk = Path()
        trunk.move(to: base)
        trunk.addQuadCurve(to: top, control: CGPoint(x: base.x + height * lean * 0.2, y: base.y - height * 0.55))
        ctx.stroke(trunk, with: .color(color), style: StrokeStyle(lineWidth: height * 0.03, lineCap: .round))

        var crown = ctx
        let swayAngle = Angle.degrees(2.5 * sin(Double(sway) * 2 * .pi))
        crown.translateBy(x: top.x, y: top.y)
        crown.rotate(by: swayAngle)
        let len = height * 0.42
        for deg in [-170.0, -140, -110, -75, -45, -15, 10] {
            let rad = deg * .pi / 180
            let dx = CGFloat(cos(rad)), dy = CGFloat(sin(rad))
            let tip = CGPoint(x: dx * len, y: dy * len * 0.55 + len * 0.35)
            let mid = CGPoint(x: dx * len * 0.55, y: dy * len * 0.55 - len * 0.08)
            let n = CGPoint(x: -dy * len * 0.09, y: dx * len * 0.09)
            var leaf = Path()
            leaf.move(to: .zero)
            leaf.addQuadCurve(to: tip, control: CGPoint(x: mid.x + n.x, y: mid.y + n.y))
            leaf.addQuadCurve(to: .zero, control: CGPoint(x: mid.x - n.x, y: mid.y - n.y))
            crown.fill(leaf, with: .color(color))
        }
        let knot = height * 0.035
        crown.fill(Path(ellipseIn: CGRect(x: -knot, y: -knot, width: knot * 2, height: knot * 2)), with: .color(color))
    }
}
