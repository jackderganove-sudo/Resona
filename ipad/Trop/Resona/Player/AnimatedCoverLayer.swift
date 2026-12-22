//
//  AnimatedCoverLayer.swift
//  Resona
//
//  Round 15: "Animated cover" player background — the cover, small (96 px)
//  and blurred once with Core Image, drawn in three large copies that turn
//  slowly at different speeds (one revolution in 60 / 80 / 100 s). No
//  per-frame blur: each frame is only scaled, rotated bitmaps. Optional bass
//  pulse: the copies swell up to 7 % and the dimming lifts a little.
//

import CoreImage
import SwiftUI
import UIKit

enum BlurredCover {
    static let side: CGFloat = 96
    static let sigma: Double = 7
    private static let context = CIContext(options: [.cacheIntermediates: false])

    static func make(from image: UIImage) -> UIImage? {
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        let rect = CGRect(x: 0, y: 0, width: side, height: side)
        let small = UIGraphicsImageRenderer(size: rect.size, format: format).image { _ in
            image.draw(in: rect)
        }
        guard let input = CIImage(image: small) else { return nil }
        let blurred = input.clampedToExtent().applyingGaussianBlur(sigma: sigma).cropped(to: input.extent)
        guard let cg = context.createCGImage(blurred, from: input.extent) else { return nil }
        return UIImage(cgImage: cg)
    }
}

/// Rotation phase that only advances while the layer animates, so pausing
/// keeps the cover where it is (no jump back to the start).
final class CoverPhaseClock {
    private(set) var phase: Double = 0
    private var last: Date?

    func advance(to date: Date) -> Double {
        if let last { phase += min(0.1, max(0, date.timeIntervalSince(last))) }
        last = date
        return phase
    }

    func hold() -> Double {
        last = nil
        return phase
    }
}

struct AnimatedCoverLayer: View {
    let image: UIImage
    let animate: Bool
    /// Song whose bass timeline drives the pulse; nil = no pulse.
    let pulseKey: String?
    @State private var clock = CoverPhaseClock()

    var body: some View {
        if animate {
            TimelineView(.animation(minimumInterval: pulseKey == nil ? 1 / 30 : 1 / 60)) { context in
                cover(time: clock.advance(to: context.date), pulse: currentPulse)
            }
        } else {
            cover(time: clock.hold(), pulse: 0)
        }
    }

    private var currentPulse: Double {
        guard let pulseKey else { return 0 }
        return Double(BassPulse.shared.level(for: pulseKey, at: PlaybackClock.shared.now()))
    }

    private func cover(time t: Double, pulse: Double) -> some View {
        Canvas { context, size in
            let resolved = context.resolve(Image(uiImage: image).interpolation(.medium))
            let base = max(size.width, size.height) * 1.5
            let swell = 1 + 0.07 * pulse
            func wave(_ period: Double, _ offset: Double) -> Double { sin(t * 2 * .pi / period + offset) }
            func layer(_ center: CGPoint, degrees: Double, scale: Double, alpha: Double) {
                var layerContext = context
                layerContext.opacity = alpha
                layerContext.translateBy(x: center.x, y: center.y)
                layerContext.rotate(by: .degrees(degrees))
                layerContext.scaleBy(x: swell, y: swell)
                let side = base * scale
                layerContext.draw(resolved, in: CGRect(x: -side / 2, y: -side / 2, width: side, height: side))
            }
            let w = size.width
            let h = size.height
            layer(CGPoint(x: w * 0.5, y: h * 0.45), degrees: t * 6, scale: 1, alpha: 1)
            layer(CGPoint(x: w * (0.3 + 0.1 * wave(23, 0.7)), y: h * (0.3 + 0.05 * wave(19, 2))), degrees: 40 - t * 4.5, scale: 0.8, alpha: 0.55)
            layer(CGPoint(x: w * (0.7 + 0.08 * wave(21, 1.3)), y: h * (0.72 + 0.05 * wave(17, 0.2))), degrees: 120 + t * 3.6, scale: 0.75, alpha: 0.45)
            context.fill(Path(CGRect(origin: .zero, size: size)), with: .color(.black.opacity(0.34 - 0.1 * pulse)))
        }
    }
}
