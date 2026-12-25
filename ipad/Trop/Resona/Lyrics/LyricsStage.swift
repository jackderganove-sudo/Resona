//
//  LyricsStage.swift
//  Resona
//
//  Word-synced karaoke lyrics, modelled on reference/lyrics-original.mp4.
//
//  Scrolling: the whole list is ONE view moved by ONE animated offset
//  (spring with a light bounce) per line change, so lines glide together and
//  never cross or re-jitter. Row positions are measured in the list's own
//  coordinate space, i.e. unaffected by that offset (measuring inside the
//  offset fed every scroll back into the next target — the list oscillated
//  and settled near the top).
//
//  Timing: the list scrolls to `scrollIndex`, which the caller computes from
//  the same PlaybackClock as the word highlight but `LyricsTiming.scrollLead`
//  earlier, so the glide finishes as the line is sung; highlighting
//  (`activeIndex`, words) stays exactly on the timestamps.
//
//  Manual drag scrolls freely; 3 s after the last touch the list snaps back.
//  The resume is scheduled on every drag change too, so a drag cancelled by
//  another gesture (no onEnded) can't leave the stage stuck in manual mode.
//

import os
import SwiftUI

/// Central lyric timing constants.
enum LyricsTiming {
    /// The list starts gliding to the next line this long before its
    /// timestamp (user-adjustable by ±0.5 s in the lyrics settings).
    static let scrollLead: TimeInterval = 0.25
    /// Line-change glide: one spring with a light bounce.
    static let scrollAnimation = Animation.spring(response: 0.5, dampingFraction: 0.78)
    /// Back to the current line after manual scrolling.
    static let resumeDelay: Duration = .seconds(3)

    /// Last line whose start time has passed (binary search; lines are sorted).
    static func activeIndex(in lines: [LyricLine], at t: TimeInterval) -> Int {
        // Before the first timed line: intro (no active line yet).
        if let first = lines.lazy.compactMap(\.startTime).first, t < first { return -1 }
        var lo = 0, hi = lines.count - 1, result = 0
        while lo <= hi {
            let mid = (lo + hi) / 2
            if let start = lines[mid].startTime, start <= t {
                result = mid
                lo = mid + 1
            } else if lines[mid].startTime == nil {
                lo = mid + 1
            } else {
                hi = mid - 1
            }
        }
        return result
    }
}

/// Depth look of the lyrics: blur by distance to the active line.
enum LyricsDepth {
    /// Blur grows with the distance to the active line, the same above and
    /// below, constant from 4 lines on — independent of screen height and
    /// orientation. Lines further than 30 away are off screen in any layout
    /// (no blur work for them).
    static func blurRadius(distance: Int) -> CGFloat {
        switch distance {
        case ...0: return 0
        case 1: return 1.4
        case 2: return 2.8
        case 3: return 4.4
        case 4...30: return 6
        default: return 0
        }
    }
}

struct LyricsStage<Accessory: View>: View {
    let lines: [LyricLine]
    /// Line being sung (highlight) — exactly on the timestamps.
    let activeIndex: Int
    /// Line the list is scrolled to — runs slightly ahead of `activeIndex`.
    let scrollIndex: Int
    let romanized: (Int) -> String?
    let fontSize: Double
    let alignment: LyricsAlignment
    let onSeek: (LyricLine) -> Void
    /// Extra view under a line (instrumental gap indicator).
    @ViewBuilder let accessory: (Int) -> Accessory

    /// Natural top of every row inside the list (independent of scrolling).
    @State private var lineTops: [Int: CGFloat] = [:]
    /// The single source of the list offset (own spring, pixel-rounded).
    @State private var scroller = LyricsScroller()
    @State private var stageHeight: CGFloat = 0
    @State private var hasPositioned = false
    @State private var dragStart: CGFloat?
    @Environment(\.displayScale) private var displayScale
    private let debug = LyricsDebugOptions.shared
    @Environment(SettingsStore.self) private var settings
    private var style: LyricsAnimationStyle { settings.lyricsAnimationStyle }
    @State private var isManual = false
    @GestureState private var isTouching = false
    @State private var resumeTask: Task<Void, Never>?

    /// Active line sits at this fraction of the stage height (reference ≈ 22 %).
    private let anchorFraction: CGFloat = 0.22

    var body: some View {
        GeometryReader { geo in
            VStack(alignment: horizontalAlignment, spacing: 0) {
                if let intro = introGap {
                    InterludeDots(gap: intro, alignment: alignment)
                        .padding(.horizontal, 28)
                        .padding(.vertical, fontSize * 0.36)
                        .frame(maxWidth: .infinity, alignment: Alignment(horizontal: horizontalAlignment, vertical: .center))
                        .modifier(RowMeasure(index: -1, lineTops: $lineTops))
                }
                ForEach(Array(lines.enumerated()), id: \.element.id) { index, line in
                    row(index: index, line: line)
                        .modifier(RowMeasure(index: index, lineTops: $lineTops))
                }
                Color.clear.frame(height: geo.size.height)
            }
            // Measured BEFORE the offset: positions stay natural.
            .coordinateSpace(.named(Self.space))
            .frame(width: geo.size.width, alignment: Alignment(horizontal: horizontalAlignment, vertical: .top))
            .modifier(LyricsScrollerOffset(scroller: scroller))
            .frame(width: geo.size.width, height: geo.size.height, alignment: .top)
            .contentShape(Rectangle())
            .gesture(dragGesture)
            .overlay(alignment: .bottom) {
                if isManual {
                    Button {
                        resume()
                    } label: {
                        Label("Re-sync", systemImage: "arrow.triangle.2.circlepath")
                            .font(.poppins(14, weight: .medium))
                            .foregroundStyle(.white)
                            .padding(.horizontal, 18)
                            .frame(height: 40)
                            .background(.white.opacity(0.18), in: Capsule())
                    }
                    .buttonStyle(.expressive)
                    .padding(.bottom, 12)
                    .transition(.move(edge: .bottom).combined(with: .opacity))
                }
            }
            .overlay(alignment: .topTrailing) {
                if debug.overlay { debugOverlay }
            }
            .onAppear {
                scroller.displayScale = displayScale
                stageHeight = geo.size.height
            }
            .onChange(of: geo.size.height) { _, h in
                // Ignore sub-point jitter of the container height.
                if abs(h - stageHeight) > 1 { stageHeight = h }
            }
        }
        .clipped()
        .mask(edgeFade)
        .animation(M3Motion.fastSpatial, value: isManual)
        .onChange(of: scrollIndex) { _, _ in updateScrollTarget(.lineChange) }
        .onChange(of: lineTops) { _, _ in updateScrollTarget(.lineTops) }
        .onChange(of: stageHeight) { _, _ in updateScrollTarget(.height) }
        .onChange(of: lines.map(\.id)) { _, _ in hasPositioned = false }
        .onDisappear { resumeTask?.cancel() }
    }

    /// Row the list centres on: the scroll index, or the intro dots/first
    /// line before the first timestamp.
    private var targetKey: Int {
        if scrollIndex >= 0, lineTops[scrollIndex] != nil { return scrollIndex }
        return introGap != nil ? -1 : 0
    }

    /// Target for the current scroll line; only real changes reach the
    /// scroller (it ignores retargets within 0.5 pt). The first placement —
    /// opening the lyrics mid-song — is instant.
    private var autoTarget: CGFloat? {
        guard let top = lineTops[targetKey], stageHeight > 0 else { return nil }
        let raw = max(0, top - stageHeight * anchorFraction)
        let scale = max(1, displayScale)
        return (raw * scale).rounded() / scale
    }

    private func updateScrollTarget(_ reason: LyricsScroller.Reason) {
        guard !isManual, let target = autoTarget else { return }
        if !hasPositioned {
            scroller.jump(to: target, reason: .initial)
            hasPositioned = true
        } else if debug.scrollAnimationOff || style == .still {
            if abs(target - scroller.target) > 0.5 { scroller.jump(to: target, reason: reason) }
        } else {
            scroller.animate(to: target, reason: reason)
        }
    }

    private var debugOverlay: some View {
        VStack(alignment: .trailing, spacing: 2) {
            Text(verbatim: String(format: "scrollY %.1f", scroller.y))
            Text(verbatim: String(format: "target %.1f", scroller.target))
            Text(verbatim: "retargets/s \(scroller.retargetsPerSecond)")
            Text(verbatim: "line \(activeIndex) scroll \(scrollIndex) \(isManual ? "manual" : "auto")")
        }
        .font(.system(size: 11, weight: .medium, design: .monospaced))
        .foregroundStyle(.white)
        .padding(8)
        .background(.black.opacity(0.55), in: RoundedRectangle(cornerRadius: 8))
        .padding(8)
        .allowsHitTesting(false)
    }

    // MARK: Interludes

    /// Intro before the first line (≥ 3 s of music without words).
    private var introGap: InterludeGap? {
        guard let first = lines.lazy.compactMap(\.startTime).first, first >= 3 else { return nil }
        return InterludeGap(start: 0, end: first)
    }

    /// Pause after a line: from its estimated end to the next line, ≥ 3 s.
    private func gap(after index: Int) -> InterludeGap? {
        guard let next = nextStart(after: index) else { return nil }
        let words = KaraokeTiming.words(for: lines[index], nextStart: next)
        guard let end = words.last?.end, next - end >= 3 else { return nil }
        return InterludeGap(start: end, end: next)
    }

    private static var space: String { "lyricsStage" }

    /// Romanization/translation that only repeats the line (Latin script) is
    /// not shown — it appeared as a small duplicate under the line.
    static func sameText(_ a: String, _ b: String) -> Bool {
        func norm(_ s: String) -> String {
            s.folding(options: [.caseInsensitive, .diacriticInsensitive, .widthInsensitive], locale: nil)
                .filter { $0.isLetter || $0.isNumber }
        }
        return norm(a) == norm(b)
    }

    private var horizontalAlignment: HorizontalAlignment { Self.horizontal(alignment) }

    static func horizontal(_ alignment: LyricsAlignment) -> HorizontalAlignment {
        switch alignment {
        case .left: .leading
        case .center: .center
        case .right: .trailing
        }
    }

    // MARK: Singer lanes (round 13, ArchiveTune 16.1)

    /// Singers in order of appearance (TTML ttm:agent).
    private var laneAgents: [String] { LyricsLanes.agents(lines) }

    private func laneAlignment(for line: LyricLine) -> LyricsAlignment {
        LyricsLanes.alignment(for: line, agents: laneAgents, base: alignment)
    }

    /// The singer's name on the first line after a change of singer (only with names and 2+ singers).
    private func singerChangeName(at index: Int) -> String? {
        guard laneAgents.count >= 2, lines.indices.contains(index), let name = lines[index].agentName else { return nil }
        if index > 0, lines[index - 1].agent == lines[index].agent { return nil }
        return name
    }

    // MARK: Row

    private func row(index: Int, line: LyricLine) -> some View {
        let rel = index - activeIndex
        let isActive = rel == 0
        let distance = abs(rel)

        let rowAlignment = laneAlignment(for: line)
        return VStack(alignment: Self.horizontal(rowAlignment), spacing: 4) {
            // Round 13: singer name where the singer changes (singer lanes).
            if let singer = singerChangeName(at: index) {
                Text(singer)
                    .font(.system(size: max(11, fontSize * 0.42), weight: .bold))
                    .foregroundStyle(.white.opacity(isActive ? 0.9 : 0.6))
                    .padding(.horizontal, 10)
                    .padding(.vertical, 3)
                    .background(.white.opacity(0.14), in: Capsule())
                    .accessibilityLabel(Text(singer))
            }
            // Same view and layout for every row; becoming active only
            // switches the renderer on (no identity or height change).
            KaraokeLine(
                line: line,
                nextStart: nextStart(after: index),
                // "Line only" / "Static": no word-by-word highlight.
                isActive: isActive && style == .karaoke,
                fontSize: fontSize,
                alignment: rowAlignment
            )
            if let roman = romanized(index), !roman.isEmpty, !Self.sameText(roman, line.text) {
                Text(roman)
                    .font(.system(size: max(12, fontSize * 0.55), weight: .semibold))
                    .foregroundStyle(.white.opacity(isActive ? 0.8 : 0.6))
                    .multilineTextAlignment(rowAlignment.multilineTextAlignment)
                    // Full height, never "…": wraps completely (fixed per
                    // song, so rows don't change height later).
                    .lineLimit(nil)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if settings.lyricsTranslationMode != .off, let translation = line.translation, !translation.isEmpty,
               !Self.sameText(translation, line.text) {
                Text(translation)
                    .font(.system(size: max(13, fontSize * 0.55), weight: .medium))
                    .foregroundStyle(.white.opacity(isActive ? 0.75 : 0.55))
                    .multilineTextAlignment(rowAlignment.multilineTextAlignment)
                    // Full height, never "…": wraps completely (fixed per
                    // song, so rows don't change height later).
                    .lineLimit(nil)
                    .fixedSize(horizontal: false, vertical: true)
            }
            if let background = line.backgroundText, !background.isEmpty {
                // Background vocals (TTML x-bg): small, softer, italic.
                Text(background)
                    .font(.system(size: max(13, fontSize * 0.6), weight: .semibold))
                    .italic()
                    .foregroundStyle(.white.opacity(isActive ? 0.7 : 0.5))
                    .multilineTextAlignment(rowAlignment.multilineTextAlignment)
                    // Full height, never "…": wraps completely (fixed per
                    // song, so rows don't change height later).
                    .lineLimit(nil)
                    .fixedSize(horizontal: false, vertical: true)
            }
            accessory(index)
            if let pause = gap(after: index) {
                // Space is always reserved so rows never shift when the
                // dots appear; they only draw during the pause.
                InterludeDots(gap: pause, alignment: rowAlignment)
                    .padding(.top, fontSize * 0.5)
            }
        }
        .frame(maxWidth: .infinity, alignment: Alignment(horizontal: Self.horizontal(rowAlignment), vertical: .center))
        .padding(.horizontal, 28)
        .padding(.vertical, fontSize * 0.36)
        // Scoped: only opacity/blur animate here. Positions are moved
        // exclusively by the stage's single offset spring.
        .animation(.easeOut(duration: isActive ? 0.18 : 0.42)) { content in
            content
                .opacity(isActive ? 1 : opacity(distance: distance))
                // Only the distance to the active line counts (round 11): the
                // old "> 10 lines → sharp" cut-off made the lower quarter sharp
                // again in iPad portrait, where more lines fit.
                .blur(radius: isActive || isManual || debug.blurOff || style == .still ? 0 : LyricsDepth.blurRadius(distance: distance))
        }
        .contentShape(Rectangle())
        .onTapGesture { onSeek(line); resume() }
        .accessibilityAddTraits(.isButton)
    }

    /// Reference: just-finished and upcoming lines ≈ 35 %, fading further out.
    private func opacity(distance: Int) -> Double {
        if isManual { return 0.5 }
        switch distance {
        case 1: return 0.36
        case 2: return 0.3
        case 3: return 0.24
        default: return 0.18
        }
    }

    private func nextStart(after index: Int) -> TimeInterval? {
        lines[(index + 1)...].lazy.compactMap(\.startTime).first
    }

    // MARK: Manual scrolling

    /// Furthest the list may be dragged (last line at the anchor).
    private var maxScroll: CGFloat {
        max(0, (lineTops[lines.count - 1] ?? 0) - stageHeight * anchorFraction)
    }

    private var dragGesture: some Gesture {
        DragGesture(minimumDistance: 6)
            .updating($isTouching) { _, touching, _ in touching = true }
            .onChanged { value in
                if dragStart == nil {
                    dragStart = scroller.y
                    isManual = true
                }
                // Manual mode: the finger is the only input; auto is blocked
                // (updateScrollTarget returns while isManual).
                scroller.drag(to: (dragStart ?? 0) - value.translation.height)
                // Also scheduled here: if another gesture cancels this one,
                // onEnded never runs — the stage must still snap back.
                scheduleResume()
            }
            .onEnded { value in
                let base = dragStart ?? scroller.y
                dragStart = nil
                let projected = base - value.predictedEndTranslation.height
                scroller.animate(to: min(max(projected, 0), maxScroll), reason: .fling, response: 0.6, dampingFraction: 1)
                scheduleResume()
            }
    }

    private func scheduleResume() {
        resumeTask?.cancel()
        resumeTask = Task { @MainActor in
            try? await Task.sleep(for: LyricsTiming.resumeDelay)
            guard !Task.isCancelled else { return }
            if isTouching {
                scheduleResume()   // finger still down: wait for release
            } else {
                resume()
            }
        }
    }

    /// Manual → auto: one glide from wherever the list is to the current line.
    private func resume() {
        resumeTask?.cancel()
        dragStart = nil
        guard isManual else { return }
        isManual = false
        guard let target = autoTarget else { return }
        if debug.scrollAnimationOff {
            scroller.jump(to: target, reason: .resume)
        } else {
            scroller.animate(to: target, reason: .resume)
        }
    }

    private var edgeFade: some View {
        LinearGradient(
            stops: [
                .init(color: .clear, location: 0),
                .init(color: .black, location: 0.06),
                .init(color: .black, location: 0.86),
                .init(color: .clear, location: 1)
            ],
            startPoint: .top,
            endPoint: .bottom
        )
    }
}

// MARK: - Row measuring

/// Records a row's natural top inside the list (the list's own coordinate
/// space, which moves with the scroll offset — so values never feed back).
private struct RowMeasure: ViewModifier {
    let index: Int
    @Binding var lineTops: [Int: CGFloat]

    func body(content: Content) -> some View {
        content.onGeometryChange(for: CGFloat.self) { proxy in
            proxy.frame(in: .named("lyricsStage")).minY
        } action: { top in
            // Sub-point measurement noise must not retarget the scroll.
            if let old = lineTops[index], abs(old - top) <= 1 { return }
            lineTops[index] = top
        }
    }
}

// MARK: - Interlude dots

struct InterludeGap: Equatable {
    let start: TimeInterval
    let end: TimeInterval
}

/// Three dots shown while no words are sung (intro, pauses ≥ 3 s). They
/// fill one after another with the remaining time, breathe gently and
/// shrink away just before the next line starts.
private struct InterludeDots: View {
    let gap: InterludeGap
    let alignment: LyricsAlignment

    private let np = NowPlaying.shared
    @Environment(SettingsStore.self) private var settings

    var body: some View {
        TimelineView(.animation(paused: !np.isPlaying)) { _ in
            let t = PlaybackClock.shared.now() + settings.lyricsOffsetSeconds
            let visible = t >= gap.start - 0.1 && t < gap.end
            let duration = max(0.5, gap.end - gap.start)
            let p = min(max((t - gap.start) / duration, 0), 1)
            // Fade/shrink in over the first 0.3 s, out over the last 0.45 s.
            let enter = min(1, max(0, (t - gap.start) / 0.3))
            let exit = min(1, max(0, (gap.end - t) / 0.45))
            let presence = visible ? min(enter, exit) : 0

            HStack(spacing: 10) {
                ForEach(0..<3, id: \.self) { i in
                    let fill = min(1, max(0, p * 3 - Double(i)))
                    let breathe = 1 + 0.12 * sin(t * 2 * .pi / 1.6 + Double(i) * 0.6)
                    Circle()
                        .fill(.white)
                        .frame(width: 11, height: 11)
                        .opacity(0.28 + 0.72 * fill)
                        .scaleEffect((0.85 + 0.25 * fill) * breathe)
                        .shadow(color: .white.opacity(0.5 * fill), radius: 6 * fill)
                }
            }
            .scaleEffect(0.6 + 0.4 * presence)
            .opacity(presence)
            .frame(height: 22)
        }
        .accessibilityHidden(true)
    }
}

// MARK: - Line text

/// Shared typography for every lyric line (SF Pro Display Bold, tight).
struct LyricsLineText: View {
    let text: String
    let fontSize: Double
    let alignment: LyricsAlignment

    var body: some View {
        Text(text.isEmpty ? "\u{266A}" : text)
            .font(.system(size: fontSize, weight: .bold))
            .tracking(-0.4)
            .lineSpacing(fontSize * 0.06)
            .multilineTextAlignment(alignment.multilineTextAlignment)
            .fixedSize(horizontal: false, vertical: true)
    }
}

// MARK: - Active line (word by word)

private struct WordIndexAttribute: TextAttribute {
    let index: Int
}

private struct KaraokeLine: View {
    let line: LyricLine
    let nextStart: TimeInterval?
    let isActive: Bool
    let fontSize: Double
    let alignment: LyricsAlignment

    private let np = NowPlaying.shared
    @Environment(SettingsStore.self) private var settings

    var body: some View {
        let words = KaraokeTiming.words(for: line, nextStart: nextStart)
        let text = words.enumerated().reduce(Text(verbatim: "")) { partial, item in
            partial + Text(verbatim: item.element.text).customAttribute(WordIndexAttribute(index: item.offset))
        }
        // Inactive rows: paused timeline, renderer without words = plain.
        TimelineView(.animation(paused: !isActive || !np.isPlaying)) { _ in
            text
                .font(.system(size: fontSize, weight: .bold))
                .tracking(-0.4)
                .lineSpacing(fontSize * 0.06)
                .multilineTextAlignment(alignment.multilineTextAlignment)
                .fixedSize(horizontal: false, vertical: true)
                .foregroundStyle(.white)
                .textRenderer(KaraokeRenderer(
                    time: isActive ? PlaybackClock.shared.now() + settings.lyricsOffsetSeconds : 0,
                    words: isActive ? words : [],
                    alignment: alignment,
                    style: settings.lyricsWordStyle,
                    glowEnabled: !LyricsDebugOptions.shared.glowOff,
                    growthEnabled: !LyricsDebugOptions.shared.growthOff
                ))
        }
    }
}

/// Word-by-word karaoke (round 15: selectable `LyricsWordStyle`, same curves
/// as Android's `ResonaWordStyles`):
/// • unsung words at 40 %, sung words full white
/// • the word being sung fills left→right with a ~1-character soft edge
/// • Fill: only that edge. Glow: a short flash (80 ms rise, 220 ms decay,
///   0 at the word's end – no afterglow). Bounce: one hop of 420 ms.
///   Wave: a crest 140 ms behind the word start. Off: the line lights at once.
/// The glow is generated from an already-masked layer, so it radiates freely
/// instead of being cut off at the word's box, and the renderer reserves
/// display padding larger than the glow radius. All values are computed in
/// `draw` – nothing in the view tree changes per frame.
private struct KaraokeRenderer: TextRenderer {
    var time: TimeInterval
    var words: [LyricWord]
    var alignment: LyricsAlignment = .left
    var style: LyricsWordStyle = .fill
    var dimOpacity: Double = 0.4
    /// Developer switches (Songtext settings → Developer).
    var glowEnabled = true
    var growthEnabled = true

    /// Room for the glow. Sideways only for left-aligned lines: SwiftUI aligns
    /// the text inside the padded width, so 40 pt per side pushed right-aligned
    /// lines (second singer) 80 pt and centred ones 40 pt to the right, out of
    /// the stage. Their glow ends at the text's sides instead.
    var displayPadding: EdgeInsets {
        let side: CGFloat = alignment == .left ? 40 : 0
        return EdgeInsets(top: 40, leading: side, bottom: 40, trailing: side)
    }

    func draw(layout: Text.Layout, in ctx: inout GraphicsContext) {
        for line in layout {
            for run in line {
                guard let index = run[WordIndexAttribute.self]?.index, words.indices.contains(index) else {
                    ctx.draw(run)
                    continue
                }
                let word = words[index]
                let duration = max(0.05, word.end - word.start)
                let p = min(max((time - word.start) / duration, 0), 1)
                let rect = run.typographicBounds.rect

                if style == .off {
                    // Line only: the active line is simply bright.
                    ctx.draw(run)
                    continue
                }

                // Style curves (shared with Android, see LyricsWordCurves).
                let elapsed = time - word.start
                let emphasis = style == .glow ? LyricsWordCurves.glow(time: time, start: word.start, end: word.end) : 0
                // "Word growth off" (developer) also stops Bounce/Wave movement.
                let lift = growthEnabled ? LyricsWordCurves.lift(style, elapsed: elapsed) * rect.height : 0

                var c = ctx
                if lift > 0.001 {
                    c.translateBy(x: 0, y: -lift)
                }

                if p >= 1 && emphasis <= 0.001 && lift <= 0.001 {
                    // Sung and settled: bright, no glow.
                    c.draw(run)
                    continue
                }

                // Unsung part (or whole word before it starts): dimmed.
                if p < 1 {
                    var base = c
                    base.opacity = dimOpacity
                    base.draw(run)
                }
                guard p > 0 else { continue }

                // Bright part: masked inside its own layer…
                let feather = max(8, min(rect.width * 0.3, rect.height * 0.55))
                let edge = rect.minX - feather + (rect.width + feather) * p
                let litLayer: (inout GraphicsContext) -> Void = { layer in
                    if p < 1 {
                        layer.clipToLayer { mask in
                            let area = rect.insetBy(dx: -6, dy: -rect.height)
                            mask.fill(
                                Path(area),
                                with: .linearGradient(
                                    Gradient(stops: [
                                        .init(color: .white, location: 0),
                                        .init(color: .clear, location: 1)
                                    ]),
                                    startPoint: CGPoint(x: edge, y: rect.midY),
                                    endPoint: CGPoint(x: edge + feather, y: rect.midY)
                                )
                            )
                        }
                    }
                    layer.draw(run)
                }
                // …then the glow is derived from that layer (unclipped):
                // three stacked shadows for a tight core and a wide halo.
                if glowEnabled, emphasis > 0.01 {
                    for (radius, alpha) in [(4.0, 0.8), (12.0, 0.45), (24.0, 0.25)] {
                        var glow = c
                        // .shadowOnly: the default shadow filter draws the
                        // content as well — the lit text was stacked 4× on
                        // itself and its edges looked doubled/pulsing.
                        glow.addFilter(.shadow(color: .white.opacity(alpha * emphasis), radius: radius, options: .shadowOnly))
                        glow.drawLayer(content: litLayer)
                    }
                }
                c.drawLayer(content: litLayer)
            }
        }
    }
}

/// Simulator benchmark (round 15): renders one active karaoke line offscreen
/// for `frames` frames across its singing time and returns the average cost
/// per frame in ms. Offscreen CPU rendering is slower than the GPU path on a
/// device, so the numbers compare styles rather than predict device frames.
@MainActor
enum KaraokeRenderBench {
    static func averageFrameMs(style: LyricsWordStyle, frames: Int = 90, fontSize: Double = 40) -> Double {
        let words = WordTimingEstimator.estimate(
            text: "lantern light over the quiet river, follow the paper glow",
            start: 0, nextStart: 4
        ).map { LyricWord(text: $0.text, start: $0.start, end: $0.end) }
        let text = words.enumerated().reduce(Text(verbatim: "")) { partial, item in
            partial + Text(verbatim: item.element.text).customAttribute(WordIndexAttribute(index: item.offset))
        }
        let begin = Date()
        for frame in 0..<frames {
            let time = 4.0 * Double(frame) / Double(frames)
            let view = text
                .font(.system(size: fontSize, weight: .bold))
                .foregroundStyle(.white)
                .frame(width: 900, alignment: .leading)
                .fixedSize(horizontal: false, vertical: true)
                .textRenderer(KaraokeRenderer(time: time, words: words, style: style))
                .padding(40)
                .background(Color.black)
            let renderer = ImageRenderer(content: view)
            renderer.scale = 2
            _ = renderer.cgImage
        }
        return Date().timeIntervalSince(begin) * 1000 / Double(frames)
    }
}

/// Word style curves (seconds). Same constants as Android's
/// `ResonaWordStyles` (third_party/accompanist-lyrics-ui/…/ResonaWordStyle.kt).
enum LyricsWordCurves {
    static let glowAttack = 0.080
    static let glowDecay = 0.220
    static let glowTail = 0.060
    static let bounceDuration = 0.420
    static let bounceHeight = 0.10
    static let wavePeak = 0.140
    static let waveWidth = 0.190
    static let waveHeight = 0.08
    static let motionWindow = 0.700

    /// Glow 0…1: linear rise, exponential decay, 0 from the word's end on.
    static func glow(time: Double, start: Double, end: Double) -> Double {
        let t = time - start
        if t <= 0 || time >= end { return 0 }
        if t < glowAttack { return t / glowAttack }
        let decay = exp(-(t - glowAttack) / glowDecay)
        let tail = min(max((end - time) / glowTail, 0), 1)
        return decay * tail
    }

    /// Upward offset as a share of the text height, `elapsed` s after the word starts.
    static func lift(_ style: LyricsWordStyle, elapsed t: Double) -> Double {
        switch style {
        case .bounce:
            guard t > 0, t < bounceDuration else { return 0 }
            let u = t / bounceDuration
            return bounceHeight * sin(.pi * u) * (1 - 0.35 * u)
        case .wave:
            guard t > 0, t < motionWindow else { return 0 }
            let x = (t - wavePeak) / waveWidth
            return waveHeight * exp(-x * x) * min(t / wavePeak, 1)
        default:
            return 0
        }
    }
}

// MARK: - Word timing

enum KaraokeTiming {
    /// Real word timings when available; otherwise estimated by
    /// `WordTimingEstimator` (syllables, pauses at punctuation).
    static func words(for line: LyricLine, nextStart: TimeInterval?) -> [LyricWord] {
        if let words = line.words, !words.isEmpty { return words }
        let text = line.text.isEmpty ? "\u{266A}" : line.text
        guard let start = line.startTime else {
            return [LyricWord(text: text, start: 0, end: 1)]
        }
        let estimated = WordTimingEstimator.estimate(text: text, start: start, nextStart: nextStart)
        guard !estimated.isEmpty else { return [LyricWord(text: text, start: start, end: start + 1)] }
        return estimated.map { LyricWord(text: $0.text, start: $0.start, end: $0.end) }
    }
}

/// Non-generic access to the "same text" check.
enum LyricsStageText {
    static func same(_ a: String, _ b: String) -> Bool {
        func norm(_ s: String) -> String {
            s.folding(options: [.caseInsensitive, .diacriticInsensitive, .widthInsensitive], locale: nil)
                .filter { $0.isLetter || $0.isNumber }
        }
        return norm(a) == norm(b)
    }
}

/// Singer lanes (round 13, ArchiveTune 16.1): with two or more singers the first
/// keeps the chosen side and the others sing from the opposite side; centred
/// lyrics stay centred.
enum LyricsLanes {
    static func agents(_ lines: [LyricLine]) -> [String] {
        var seen = Set<String>()
        return lines.compactMap(\.agent).filter { seen.insert($0).inserted }
    }

    static func alignment(for line: LyricLine, agents: [String], base: LyricsAlignment) -> LyricsAlignment {
        guard base != .center, agents.count >= 2, let agent = line.agent, agent != agents.first else { return base }
        return base == .left ? .right : .left
    }
}
