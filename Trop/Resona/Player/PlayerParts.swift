//
//  PlayerParts.swift
//  Resona
//
//  Building blocks of the full player: artwork-driven background, playback
//  button group with expressive press/shape morphing, round toggles, the
//  stream info line and the bottom action row.
//

import AVKit
import SwiftUI

// MARK: - Background

/// Vibrant, slowly flowing mesh gradient from the shared CoverPalette (seed
/// hue + vivid cover tones — the same colour the mini player's glass is
/// tinted with). Control points drift on incommensurate sine waves
/// (17–23 s), colours cross-fade in 0.9 s on song change. Static with Reduce
/// Motion, when the setting is off or when the app is not active; the
/// player only exists while open, so nothing runs otherwise.
///
/// Brightness follows the user setting; if the brightest colour would drop
/// white text below WCAG AA (4.5:1), a uniform dark layer brings it back.
struct PlayerBackground: View {
    @Environment(\.coverPalette) private var palette
    @Environment(\.accessibilityReduceMotion) private var reduceMotion
    @Environment(\.scenePhase) private var scenePhase
    @Environment(SettingsStore.self) private var settings
    var dimmed: Bool = false

    private let np = NowPlaying.shared
    private let canvasColors = CanvasColorSampler.shared
    @State private var from: [RGB] = []
    @State private var to: [RGB] = []
    @State private var changedAt = Date.distantPast
    /// Round 15: no canvas clip for this song (canvas style → animated cover).
    @State private var canvasMissing = false
    @State private var blurredCover: UIImage?

    private static let fadeDuration = 0.9
    /// Brightest pulse of a mesh blob (see `shade`).
    private static let pulse = 1.07

    var body: some View {
        let style = settings.playerBackgroundStyle.effective
        // Moves only while music plays (round 11); static style never moves;
        // round 15: also still in Low Power Mode.
        let motionAllowed = np.isPlaying && !reduceMotion && scenePhase == .active
            && !ProcessInfo.processInfo.isLowPowerModeEnabled
        // Resona Vice: the sunset replaces the cover gradient (which then stays still).
        let vice = ThemeStore.shared.vice
        let animate = !vice && style != .staticGradient && motionAllowed
        let wantsCover = style == .animatedCover || (style == .canvasGradient && canvasMissing)
        let coverShown = wantsCover && blurredCover != nil
        let pulsing = settings.playerBassPulse && animate
        ZStack {
            if animate && !coverShown {
                TimelineView(.animation(minimumInterval: pulsing ? 1 / 60 : 1 / 30)) { context in
                    let date = context.date
                    mesh(colors: blended(at: date), time: date.timeIntervalSinceReferenceDate)
                        // Round 15: bass pulse swells the gradient slightly (like Android's blobs).
                        .scaleEffect(1 + 0.05 * bassPulse(pulsing))
                        #if DEBUG
                        // Pulse video test: flips every 0.25 s of media time (maps video → song position).
                        .overlay(alignment: .topLeading) {
                            if TestMode.crossfadeCase == "pulse" {
                                Rectangle()
                                    .fill(Int(PlaybackClock.shared.now() * 4) % 2 == 0 ? Color.black : Color.white)
                                    .frame(width: 60, height: 60)
                                    .ignoresSafeArea()
                            }
                        }
                        #endif
                }
            } else {
                mesh(colors: target, time: 0)
                    .animation(.easeInOut(duration: Self.fadeDuration), value: target)
            }

            // Round 15: the slowly turning, blurred cover.
            if coverShown, let blurredCover {
                AnimatedCoverLayer(image: blurredCover, animate: animate, pulseKey: pulsing ? np.videoId : nil)
                    .transition(.opacity)
            }

            if vice {
                ViceSunsetBackground(animate: motionAllowed && !dimmed)
                    .transition(.opacity)
            }

            // WCAG AA guard for white text (uniform, only when needed).
            Color.black.opacity(vice ? 0 : contrastDimming)
                .animation(.easeInOut(duration: Self.fadeDuration), value: contrastDimming)

            // Slightly darker behind title, times and controls (lower part).
            LinearGradient(colors: [.black.opacity(0.08), .clear, .black.opacity(0.3)], startPoint: .top, endPoint: .bottom)

            if dimmed {
                Color.black.opacity(0.35)
            }
        }
        .animation(.easeInOut(duration: Self.fadeDuration), value: coverShown)
        .ignoresSafeArea()
        .onAppear {
            to = target
            from = target
            canvasColors.setActive(np.isPlaying && scenePhase == .active)
        }
        .onDisappear { canvasColors.setActive(false) }
        .onChange(of: np.isPlaying) { _, playing in canvasColors.setActive(playing && scenePhase == .active) }
        .onChange(of: scenePhase) { _, phase in canvasColors.setActive(np.isPlaying && phase == .active) }
        // Canvas colours: the clip of this song, sampled invisibly.
        .task(id: "\(np.videoId ?? "")|\(style.rawValue)|\(settings.canvasEnabled)") {
            guard style == .canvasGradient, settings.canvasEnabled, let videoId = np.videoId else {
                canvasColors.stop()
                canvasMissing = true
                return
            }
            // canvasMissing keeps its value while loading (no cover → gradient → cover flicker).
            let clip = await CanvasRepository.shared.canvasFor(
                videoId: videoId, title: np.title, artist: np.artist, album: np.albumTitle.isEmpty ? nil : np.albumTitle
            )
            guard !Task.isCancelled, np.videoId == videoId else { return }
            if let clip {
                canvasMissing = false
                canvasColors.start(url: clip.url)
                canvasColors.setActive(np.isPlaying && scenePhase == .active)
            } else {
                canvasColors.stop()
                canvasMissing = true
            }
        }
        // Round 15: blurred cover, made once per artwork (only when shown).
        .task(id: "\(np.thumbnailVersion)|\(wantsCover)") {
            guard wantsCover, let image = np.thumbnailUIImage else { return }
            let blurred = await Task.detached(priority: .utility) { BlurredCover.make(from: image) }.value
            guard !Task.isCancelled else { return }
            blurredCover = blurred
        }
        // Round 15: bass pulse — decode the song once more, silently, for its bass timeline.
        .task(id: "\(np.videoId ?? "")|\(pulsing)") {
            guard pulsing, let videoId = np.videoId else { return }
            Log.player.info("PULSE wanted for \(videoId)")
            PlaybackClock.shared.retain()
            defer {
                PlaybackClock.shared.release()
                BassPulse.shared.cancel(key: videoId)
            }
            var attempts = 0
            while !Task.isCancelled, BassPulse.shared.timeline(for: videoId) == nil, attempts < 20 {
                let player = PlayerController.shared
                if player.currentVideoId == videoId, let source = player.currentSource?.path {
                    BassPulse.shared.prepare(key: videoId, source: source)
                    break
                }
                attempts += 1
                try? await Task.sleep(for: .seconds(1))
            }
            while !Task.isCancelled {
                try? await Task.sleep(for: .seconds(3600))
            }
        }
        .onChange(of: target) { _, new in
            let now = Date()
            from = blended(at: now)
            to = new
            changedAt = now
        }
    }

    /// Current bass pulse 0…1 of the playing song (0 without a timeline).
    private func bassPulse(_ pulsing: Bool) -> Double {
        guard pulsing, let videoId = np.videoId else { return 0 }
        return Double(BassPulse.shared.level(for: videoId, at: PlaybackClock.shared.now()))
    }

    /// Palette (canvas colours when available) with the user's brightness applied.
    private var target: [RGB] {
        let factor = settings.playerBackgroundBrightness
        let source: [RGB]
        if settings.playerBackgroundStyle.effective == .canvasGradient, let sampled = canvasColors.colors, sampled.count == 4 {
            source = sampled
        } else {
            source = palette.colors
        }
        return source.map { rgb in
            let hsv = rgb.hsv
            return RGB(h: hsv.h, s: hsv.s, v: min(0.95, hsv.v * factor))
        }
    }

    /// Black overlay needed so white text keeps ≥ 4.5:1 on the brightest
    /// colour: L(white)=1 → background luminance must stay ≤ 0.1833.
    private var contrastDimming: Double {
        let brightest = target.map { rgb -> Double in
            let hsv = rgb.hsv
            return RGB(h: hsv.h, s: hsv.s, v: min(1, hsv.v * Self.pulse)).relativeLuminance
        }.max() ?? 0
        let limit = 1.05 / 4.5 - 0.05
        guard brightest > limit else { return 0 }
        return min(0.6, 1 - limit / brightest)
    }

    /// Cross-fade between the previous and the new palette.
    private func blended(at date: Date) -> [RGB] {
        guard from.count == to.count, !to.isEmpty else { return to.isEmpty ? target : to }
        let raw = min(1, max(0, date.timeIntervalSince(changedAt) / Self.fadeDuration))
        let f = raw * raw * (3 - 2 * raw)
        guard f < 1 else { return to }
        return zip(from, to).map { $0.mix($1, f) }
    }

    private func mesh(colors palette: [RGB], time t: Double) -> some View {
        let c = palette.count == 4 ? palette : CoverPalette.fallback.colors
        func w(_ period: Double, _ phase: Double) -> Float {
            Float(sin(t * 2 * .pi / period + phase))
        }
        func shade(_ rgb: RGB, _ factor: Double, _ period: Double, _ phase: Double) -> Color {
            // Blobs breathe slightly in brightness as they move.
            let hsv = rgb.hsv
            let breathe = 1 + (Self.pulse - 1) * Double(w(period, phase))
            return RGB(h: hsv.h, s: hsv.s, v: min(0.95, hsv.v * factor * breathe)).color
        }
        let points: [SIMD2<Float>] = [
            [0, 0], [0.5 + 0.2 * w(19, 0), 0], [1, 0],
            [0, 0.45 + 0.2 * w(23, 1.1)], [0.5 + 0.22 * w(17, 2.3), 0.5 + 0.2 * w(21, 0.4)], [1, 0.5 + 0.2 * w(18, 3.0)],
            [0, 1], [0.5 + 0.2 * w(22, 4.2), 1], [1, 1]
        ]
        let meshColors: [Color] = [
            shade(c[1], 0.85, 20, 0), shade(c[0], 1, 17, 1), shade(c[2], 0.9, 23, 2),
            shade(c[2], 1, 19, 3), shade(c[0], 1, 21, 4), shade(c[1], 1, 18, 5),
            shade(c[3], 0.9, 22, 6), shade(c[0], 0.8, 16, 7), shade(c[3], 0.8, 24, 8)
        ]
        return MeshGradient(width: 3, height: 3, points: points, colors: meshColors, smoothsColors: true)
    }
}

// MARK: - Playback button group

/// Previous / play-pause / next inside a translucent container. The pressed
/// button widens while its neighbours compress; play-pause morphs between a
/// rounded square (playing) and a pill (paused).
struct PlaybackButtonGroup: View {
    @Environment(\.m3) private var m3
    @Environment(\.playerAccent) private var playerAccent
    let isPlaying: Bool
    let hasPrevious: Bool
    let hasNext: Bool
    let onPrevious: () -> Void
    let onPlayPause: () -> Void
    let onNext: () -> Void

    private enum Slot { case previous, play, next }
    @State private var pressed: Slot?
    /// Round 15: holding next plays at double speed while held.
    @State private var holdTask: Task<Void, Never>?
    @State private var holding = false

    var body: some View {
        GeometryReader { geo in
            let spacing: CGFloat = 8
            let total = geo.size.width - spacing * 2
            let weights = weights()
            let sum = weights.reduce(0, +)
            HStack(spacing: spacing) {
                sideButton(.previous, icon: "backward.fill", enabled: hasPrevious, width: total * weights[0] / sum, height: geo.size.height - 32, action: onPrevious)
                playButton(width: total * weights[1] / sum, height: geo.size.height - 8)
                sideButton(.next, icon: "forward.fill", enabled: hasNext, width: total * weights[2] / sum, height: geo.size.height - 32, action: onNext)
            }
            .frame(width: geo.size.width, height: geo.size.height)
        }
        .padding(6)
        .background(.white.opacity(0.1), in: RoundedRectangle(cornerRadius: 32, style: .continuous))
        .animation(M3Motion.fastSpatial, value: pressed)
        .sensoryFeedback(.impact(weight: .medium), trigger: holding) { _, now in now }
    }

    private func weights() -> [CGFloat] {
        let base: [CGFloat] = [1.45, 1, 1.45]
        guard let pressed else { return base }
        switch pressed {
        case .previous: return [1.75, 0.9, 1.2]
        case .play: return [1.3, 1.25, 1.3]
        case .next: return [1.2, 0.9, 1.75]
        }
    }

    private func sideButton(_ slot: Slot, icon: String, enabled: Bool, width: CGFloat, height: CGFloat, action: @escaping () -> Void) -> some View {
        Image(systemName: icon)
            .font(.system(size: 26, weight: .bold))
            .foregroundStyle(playerAccent.on.opacity(enabled ? 1 : 0.4))
            .frame(width: max(0, width), height: max(0, height))
            .background(playerAccent.container, in: RoundedRectangle(cornerRadius: pressed == slot ? 14 : 24, style: .continuous))
            .viceGlow(radius: slot == .play ? 12 : 6)
            .contentShape(RoundedRectangle(cornerRadius: 24, style: .continuous))
            .gesture(pressGesture(slot, enabled: enabled, action: action))
            .accessibilityElement()
            .accessibilityLabel(Text(slot == .previous ? "Previous" : "Next"))
            .accessibilityAddTraits(.isButton)
            .accessibilityAction { if enabled { action() } }
    }

    private func playButton(width: CGFloat, height: CGFloat) -> some View {
        let radius: CGFloat = pressed == .play ? 18 : (isPlaying ? 28 : height / 2)
        return Image(systemName: isPlaying ? "pause.fill" : "play.fill")
            .font(.system(size: 34, weight: .bold))
            .contentTransition(.symbolEffect(.replace.downUp))
            .foregroundStyle(.black)
            .frame(width: max(0, width), height: max(0, height))
            .background(.white, in: RoundedRectangle(cornerRadius: radius, style: .continuous))
            .contentShape(RoundedRectangle(cornerRadius: radius, style: .continuous))
            .animation(M3Motion.defaultSpatial, value: isPlaying)
            .gesture(pressGesture(.play, enabled: true, action: onPlayPause))
            .sensoryFeedback(.impact(weight: .medium), trigger: isPlaying)
            .accessibilityElement()
            .accessibilityLabel(Text(isPlaying ? "Pause" : "Play"))
            .accessibilityAddTraits(.isButton)
            .accessibilityAction { onPlayPause() }
    }

    private func pressGesture(_ slot: Slot, enabled: Bool, action: @escaping () -> Void) -> some Gesture {
        DragGesture(minimumDistance: 0)
            .onChanged { _ in
                if pressed != slot, enabled {
                    pressed = slot
                    if slot == .next, SettingsStore.shared.holdNextFastForward, holdTask == nil {
                        holdTask = Task { @MainActor in
                            try? await Task.sleep(for: .milliseconds(500))
                            guard !Task.isCancelled, pressed == .next else { return }
                            holding = true
                            PlayerController.shared.setHoldSpeed(true)
                        }
                    }
                }
            }
            .onEnded { value in
                defer { pressed = nil }
                holdTask?.cancel()
                holdTask = nil
                if holding {
                    // Held: back to normal speed, no skip.
                    holding = false
                    PlayerController.shared.setHoldSpeed(false)
                    return
                }
                guard enabled, abs(value.translation.width) < 40, abs(value.translation.height) < 40 else { return }
                action()
            }
    }
}

// MARK: - Round toggle (shuffle / repeat)

struct PlayerRoundToggle: View {
    @Environment(\.m3) private var m3
    @Environment(\.playerAccent) private var playerAccent
    let systemName: String
    let isOn: Bool
    var label: LocalizedStringKey
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: systemName)
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(isOn ? playerAccent.on : .white.opacity(0.6))
                .frame(width: 44, height: 44)
                .background(isOn ? playerAccent.container : .white.opacity(0.1), in: Circle())
        }
        .buttonStyle(.expressive(scale: 0.86))
        .animation(M3Motion.defaultEffects, value: isOn)
        .accessibilityLabel(Text(label))
        .accessibilityIdentifier("player.toggle.\(systemName)")
        .accessibilityAddTraits(isOn ? .isSelected : [])
    }
}

/// "Jump to the drop": tap jumps, long press opens a small menu that also
/// switches the most-replayed curve behind the progress bar.
/// Plain system menu with plain buttons on purpose: a buttonStyle/menuStyle
/// on the Menu is inherited by its items, and a Toggle takes the app's
/// toggle style (empty rows with checkmarks, greyed-out entries).
struct PlayerDropButton: View {
    @Binding var showCurve: Bool
    let jump: () -> Void

    var body: some View {
        Menu {
            // Plain buttons only: a Toggle inside this Menu picked up the
            // app's custom toggle style (greyed-out header + an empty row
            // with two checkmarks on the iPad).
            Button {
                showCurve.toggle()
            } label: {
                Label(showCurve ? "Hide most-replayed curve" : "Show most-replayed curve", systemImage: "waveform.path")
            }
            .accessibilityIdentifier("drop.menu.curve")
            Button(action: jump) {
                Label("Jump to the drop", systemImage: "bolt.fill")
            }
            .accessibilityIdentifier("drop.menu.jump")
        } label: {
            Image(systemName: "bolt.fill")
                .font(.system(size: 17, weight: .semibold))
                .foregroundStyle(.white.opacity(0.6))
                .frame(width: 44, height: 44)
                .background(.white.opacity(0.1), in: Circle())
                .contentShape(Circle())
        } primaryAction: {
            jump()
        }
        .menuOrder(.fixed)
        // Own label: with "Jump to the drop" the button had the same name as its menu
        // entry, so VoiceOver and UI tests could not tell them apart (a tap meant for
        // the open menu hit the button behind it and only closed the menu).
        .accessibilityLabel(Text("Drop"))
        .accessibilityHint(Text("Tap to jump to the drop, touch and hold for more options"))
        .accessibilityIdentifier("player.toggle.bolt.fill")
    }
}

// MARK: - Title row action

struct PlayerActionButton: View {
    let systemName: String
    var shape: AnyShape = AnyShape(RoundedRectangle(cornerRadius: 14, style: .continuous))
    var tint: Color = .white
    var fill: Color = .white.opacity(0.15)
    var label: LocalizedStringKey
    let action: () -> Void

    var body: some View {
        Button(action: action) {
            Image(systemName: systemName)
                .font(.system(size: 19, weight: .semibold))
                .foregroundStyle(tint)
                .contentTransition(.symbolEffect(.replace))
                .frame(width: 44, height: 44)
                .background(fill, in: shape)
                .contentShape(shape)
        }
        .buttonStyle(.expressive(scale: 0.86))
        .accessibilityLabel(Text(label))
        .accessibilityIdentifier("player.action.\(systemName)")
    }
}

// MARK: - Bottom pill (queue / sleep / lyrics)

struct PlayerBottomPill: View {
    let systemName: String
    var title: LocalizedStringKey?
    var highlighted = false
    let action: () -> Void

    @Environment(\.m3) private var m3
    @Environment(\.playerAccent) private var playerAccent

    var body: some View {
        Button(action: action) {
            HStack(spacing: 8) {
                Image(systemName: systemName)
                    .font(.system(size: 19, weight: .medium))
                if let title {
                    // Never truncate the label ("Warteschlange"): shrink a
                    // little before it would be cut.
                    Text(title)
                        .font(.poppins(16, weight: .regular))
                        .lineLimit(1)
                        .minimumScaleFactor(0.75)
                        .layoutPriority(1)
                }
            }
            .foregroundStyle(highlighted ? playerAccent.on : .white.opacity(0.92))
            .padding(.horizontal, title == nil ? 0 : 14)
            .frame(maxWidth: title == nil ? 48 : .infinity)
            .frame(width: title == nil ? 48 : nil, height: 48)
            .background(highlighted ? playerAccent.container : .white.opacity(0.12), in: Capsule())
            .contentShape(Capsule())
        }
        .buttonStyle(.expressive)
        .accessibilityIdentifier("player.pill.\(systemName)")
    }
}

// MARK: - Stream info ("WEBM • 134 kbps • 3.5 MB")

struct StreamInfoLine: View {
    let videoId: String?
    @State private var text: String = ""

    var body: some View {
        Text(text.isEmpty ? " " : text)
            // Same type as the rest of the player (Poppins, small, dimmed).
            .font(.poppins(12))
            .foregroundStyle(.white.opacity(0.55))
            .lineLimit(1)
            .task(id: videoId) { await load() }
    }

    private func load() async {
        text = ""
        guard let videoId else { return }
        // Give the resolver a moment so a freshly started song has its stream.
        for attempt in 0..<6 {
            let stream = await StreamCache.shared.get(videoId: videoId)
            let format = try? await DatabaseService.shared.fetchOne(FormatEntity.self, key: videoId)
            let bitrate = (stream?.bitrate).flatMap { $0 > 0 ? $0 : nil } ?? format?.bitrate ?? 0
            let line = Self.describe(mime: stream?.mimeType ?? format?.mimeType, codecs: format?.codecs,
                                     bitrate: bitrate, sampleRate: format?.sampleRate ?? 0,
                                     contentLength: format?.contentLength ?? 0)
            if !line.isEmpty {
                text = line
                return
            }
            if attempt < 5 { try? await Task.sleep(nanoseconds: 1_500_000_000) }
            if Task.isCancelled { return }
        }
    }

    /// "Opus · WEBM • 132 kbps • 48 kHz • 3.4 MB" (round 10: codec and
    /// sample rate as in ArchiveTune's codec display).
    static func describe(mime: String?, codecs: String?, bitrate: Int, sampleRate: Int, contentLength: Int64) -> String {
        var parts: [String] = []
        if let mime {
            let container = container(from: mime)
            if let codec = codecName(codecs: codecs, mime: mime), codec.uppercased() != container {
                parts.append("\(codec) · \(container)")
            } else {
                parts.append(container)
            }
        }
        if bitrate > 0 { parts.append("\(bitrate / 1000) kbps") }
        if sampleRate > 0 {
            let khz = Double(sampleRate) / 1000
            parts.append(khz == khz.rounded() ? "\(Int(khz)) kHz" : String(format: "%.1f kHz", khz))
        }
        if contentLength > 0 {
            parts.append(String(format: "%.1f MB", Double(contentLength) / 1_048_576))
        }
        return parts.joined(separator: " • ")
    }

    /// "opus" → "Opus", "mp4a.40.2" → "AAC"; from `codecs` or the mime's
    /// codecs="…" parameter.
    static func codecName(codecs: String?, mime: String) -> String? {
        var raw = codecs?.trimmingCharacters(in: .whitespaces) ?? ""
        if raw.isEmpty, let range = mime.range(of: #"codecs="?([^";]+)"?"#, options: .regularExpression) {
            raw = String(mime[range]).replacingOccurrences(of: "codecs=", with: "").trimmingCharacters(in: CharacterSet(charactersIn: "\" "))
        }
        let first = raw.split(separator: ",").first.map { $0.trimmingCharacters(in: .whitespaces).lowercased() } ?? ""
        guard !first.isEmpty else { return nil }
        if first.hasPrefix("opus") { return "Opus" }
        if first.hasPrefix("mp4a.40.5") || first.hasPrefix("mp4a.40.29") { return "HE-AAC" }
        if first.hasPrefix("mp4a") { return "AAC" }
        if first.hasPrefix("vorbis") { return "Vorbis" }
        if first.hasPrefix("flac") { return "FLAC" }
        if first.hasPrefix("ec-3") { return "E-AC-3" }
        if first.hasPrefix("ac-3") { return "AC-3" }
        return first.uppercased()
    }

    /// "audio/webm; codecs=\"opus\"" → "WEBM"
    static func container(from mime: String) -> String {
        let main = mime.split(separator: ";").first.map(String.init) ?? mime
        let sub = main.split(separator: "/").last.map(String.init) ?? main
        return sub.uppercased()
    }
}

// MARK: - Player accent

/// Tonal accent for player controls. Comes from the SAME dynamic scheme as
/// the rest of the app (dark primaryContainer / onPrimaryContainer of the
/// current cover's seed), injected by `M3ThemeProvider` — so previous/next,
/// toggles and pills can never fall back to a stale or unrelated colour.
struct PlayerAccent: Equatable {
    let container: Color
    let on: Color
}

extension M3Scheme {
    var playerAccent: PlayerAccent {
        PlayerAccent(container: primaryContainer, on: onPrimaryContainer)
    }
}

// MARK: - AirPlay

/// AirPlay / output picker (AVRoutePickerView) in the round player style;
/// the glyph lights up in the cover accent while a route is active.
struct PlayerAirPlayButton: View {
    @Environment(\.playerAccent) private var playerAccent

    var body: some View {
        RoutePicker(activeTint: UIColor(playerAccent.on))
            .frame(width: 48, height: 48)
            .background(.white.opacity(0.1), in: Circle())
            .accessibilityLabel(Text("AirPlay"))
    }

    private struct RoutePicker: UIViewRepresentable {
        let activeTint: UIColor

        func makeUIView(context: Context) -> AVRoutePickerView {
            let view = AVRoutePickerView()
            view.tintColor = UIColor.white.withAlphaComponent(0.85)
            view.activeTintColor = activeTint
            view.prioritizesVideoDevices = false
            view.backgroundColor = .clear
            return view
        }

        func updateUIView(_ view: AVRoutePickerView, context: Context) {
            view.activeTintColor = activeTint
        }
    }
}
