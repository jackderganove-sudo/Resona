//
//  LyricsPiP.swift
//  Resona
//
//  Round 16: lyrics in Picture in Picture (iPad), so they stay visible over other apps.
//  An AVSampleBufferDisplayLayer gets one rendered frame per line or word change — no
//  video, no frame loop; between changes the renderer sleeps (LiveLyricsTimeline).
//  Starts from the lyrics menu, or by itself when leaving the app while music plays
//  (setting). Play/pause in the PiP window controls the music.
//

import AVFoundation
import AVKit
import CoreMedia
import SwiftUI
import UIKit

@MainActor
@Observable
final class LyricsPiP: NSObject {
    static let shared = LyricsPiP()

    /// Frame size of the PiP window content (16:9).
    nonisolated static let frameSize = CGSize(width: 960, height: 540)

    private(set) var isActive = false
    private(set) var isPossible = false
    /// Frames rendered since PiP started (battery check: one per change, not per screen frame).
    private(set) var framesRendered = 0

    @ObservationIgnored let displayLayer = AVSampleBufferDisplayLayer()
    @ObservationIgnored private var controller: AVPictureInPictureController?
    @ObservationIgnored private var possibleObservation: NSKeyValueObservation?
    @ObservationIgnored private var loop: Task<Void, Never>?
    @ObservationIgnored private var lines: [LiveLine] = []
    @ObservationIgnored private var linesFor: String?
    @ObservationIgnored private var lastKey: String?

    static var isSupported: Bool { AVPictureInPictureController.isPictureInPictureSupported() }

    /// Called once by the host view when the layer is in the window.
    func prepare() {
        guard controller == nil, Self.isSupported else { return }
        displayLayer.videoGravity = .resizeAspect
        let source = AVPictureInPictureController.ContentSource(sampleBufferDisplayLayer: displayLayer, playbackDelegate: self)
        let pip = AVPictureInPictureController(contentSource: source)
        pip.delegate = self
        pip.requiresLinearPlayback = false
        pip.canStartPictureInPictureAutomaticallyFromInline = SettingsStore.shared.lyricsPiPAuto
        possibleObservation = pip.observe(\.isPictureInPicturePossible, options: [.initial, .new]) { [weak self] pip, _ in
            let possible = pip.isPictureInPicturePossible
            Task { @MainActor in self?.isPossible = possible }
        }
        controller = pip
        // PiP needs content before it can start (also the automatic start).
        render(state: nil, force: true)
    }

    func setAutomatic(_ on: Bool) {
        controller?.canStartPictureInPictureAutomaticallyFromInline = on
    }

    func start() {
        guard let controller else { return }
        render(state: nil, force: true)
        if !controller.isPictureInPictureActive { controller.startPictureInPicture() }
    }

    func stop() {
        controller?.stopPictureInPicture()
    }

    // MARK: Render loop (only while PiP is shown)

    private func startLoop() {
        loop?.cancel()
        framesRendered = 0
        PlaybackClock.shared.retain()
        loop = Task { @MainActor [weak self] in
            defer { PlaybackClock.shared.release() }
            while !Task.isCancelled, let self {
                let np = NowPlaying.shared
                if np.videoId != self.linesFor {
                    self.linesFor = np.videoId
                    self.lines = []
                    if let id = np.videoId {
                        let loaded = await LyricsService.shared.currentLines(videoId: id)
                        guard np.videoId == id else { continue }
                        self.lines = LiveLyricsTimeline.build(loaded)
                    }
                }
                let time = PlaybackClock.shared.now() + SettingsStore.shared.lyricsOffsetSeconds
                let state = self.lines.isEmpty ? nil : LiveLyricsTimeline.state(self.lines, time: time)
                self.render(state: state)
                let wait = np.isPlaying
                    ? LiveLyricsTimeline.sleep(time: time, next: LiveLyricsTimeline.nextChange(self.lines, time: time), rate: 1)
                    : LiveLyricsTimeline.maxSleep
                try? await Task.sleep(for: .seconds(wait))
            }
        }
    }

    private func stopLoop() {
        loop?.cancel()
        loop = nil
    }

    /// Draws a frame when something visible changed (line, word, song, play state).
    private func render(state: LiveLyricsState?, force: Bool = false) {
        let np = NowPlaying.shared
        let key = "\(np.videoId ?? "")|\(state?.lineIndex ?? -2)|\(state?.wordIndex ?? -2)|\(np.isPlaying)"
        guard force || key != lastKey else { return }
        lastKey = key
        let image = LyricsPiPRenderer.image(state: state, title: np.title, artist: np.artist)
        guard let buffer = LyricsPiPRenderer.sampleBuffer(from: image) else { return }
        let renderer = displayLayer.sampleBufferRenderer
        if renderer.status == .failed { renderer.flush() }
        renderer.enqueue(buffer)
        framesRendered += 1
    }
}

extension LyricsPiP: AVPictureInPictureControllerDelegate {
    nonisolated func pictureInPictureControllerDidStartPictureInPicture(_ pictureInPictureController: AVPictureInPictureController) {
        MainActor.assumeIsolated {
            isActive = true
            startLoop()
            Log.player.info("Lyrics PiP started")
        }
    }

    nonisolated func pictureInPictureControllerDidStopPictureInPicture(_ pictureInPictureController: AVPictureInPictureController) {
        MainActor.assumeIsolated {
            isActive = false
            stopLoop()
            Log.player.info("Lyrics PiP stopped after \(self.framesRendered) frames")
        }
    }

    nonisolated func pictureInPictureController(_ pictureInPictureController: AVPictureInPictureController,
                                                failedToStartPictureInPictureWithError error: Error) {
        MainActor.assumeIsolated {
            Log.player.error("Lyrics PiP failed: \(error.localizedDescription)")
        }
    }
}

extension LyricsPiP: AVPictureInPictureSampleBufferPlaybackDelegate {
    nonisolated func pictureInPictureController(_ pictureInPictureController: AVPictureInPictureController, setPlaying playing: Bool) {
        MainActor.assumeIsolated {
            PlayerController.shared.setPaused(!playing)
            lastKey = nil
        }
    }

    /// "Live" content: no scrubber, just play/pause.
    nonisolated func pictureInPictureControllerTimeRangeForPlayback(_ pictureInPictureController: AVPictureInPictureController) -> CMTimeRange {
        CMTimeRange(start: .negativeInfinity, duration: .positiveInfinity)
    }

    nonisolated func pictureInPictureControllerIsPlaybackPaused(_ pictureInPictureController: AVPictureInPictureController) -> Bool {
        MainActor.assumeIsolated { !NowPlaying.shared.isPlaying }
    }

    nonisolated func pictureInPictureController(_ pictureInPictureController: AVPictureInPictureController,
                                                didTransitionToRenderSize newRenderSize: CMVideoDimensions) {}

    nonisolated func pictureInPictureController(_ pictureInPictureController: AVPictureInPictureController,
                                                skipByInterval skipInterval: CMTime, completion completionHandler: @escaping () -> Void) {
        completionHandler()
    }
}

/// Draws one PiP frame and wraps it in a sample buffer (pure, no state).
enum LyricsPiPRenderer {
    static func image(state: LiveLyricsState?, title: String, artist: String) -> UIImage {
        let size = LyricsPiP.frameSize
        let format = UIGraphicsImageRendererFormat()
        format.scale = 1
        format.opaque = true
        return UIGraphicsImageRenderer(size: size, format: format).image { ctx in
            UIColor(red: 0.063, green: 0.078, blue: 0.094, alpha: 1).setFill()
            ctx.fill(CGRect(origin: .zero, size: size))
            let inset: CGFloat = 48
            let width = size.width - 2 * inset
            let paragraph = NSMutableParagraphStyle()
            paragraph.lineBreakMode = .byWordWrapping
            // Song, small at the top.
            let head = NSAttributedString(string: [title, artist].filter { !$0.isEmpty }.joined(separator: " · "), attributes: [
                .font: UIFont.systemFont(ofSize: 26, weight: .semibold),
                .foregroundColor: UIColor.white.withAlphaComponent(0.5),
            ])
            head.draw(with: CGRect(x: inset, y: 32, width: width, height: 40), options: [.usesLineFragmentOrigin, .truncatesLastVisibleLine], context: nil)

            guard let state, let line = state.line else {
                let note = NSAttributedString(string: state == nil ? "♪" : "…", attributes: [
                    .font: UIFont.systemFont(ofSize: 64, weight: .bold), .foregroundColor: UIColor.white.withAlphaComponent(0.6),
                ])
                note.draw(at: CGPoint(x: inset, y: size.height / 2 - 40))
                return
            }
            // Current line: sung words white, the rest dim; shrink until it fits 3 lines.
            var fontSize: CGFloat = 60
            var text = NSMutableAttributedString()
            var height: CGFloat = 0
            repeat {
                text = NSMutableAttributedString()
                let font = UIFont.systemFont(ofSize: fontSize, weight: .bold)
                if line.words.isEmpty {
                    text.append(NSAttributedString(string: line.text, attributes: [.font: font, .foregroundColor: UIColor.white, .paragraphStyle: paragraph]))
                } else {
                    for (i, word) in line.words.enumerated() {
                        let color = i <= state.wordIndex ? UIColor.white : UIColor.white.withAlphaComponent(0.38)
                        text.append(NSAttributedString(string: word.text, attributes: [.font: font, .foregroundColor: color, .paragraphStyle: paragraph]))
                    }
                }
                height = text.boundingRect(with: CGSize(width: width, height: .greatestFiniteMagnitude), options: [.usesLineFragmentOrigin], context: nil).height
                fontSize -= 4
            } while height > 230 && fontSize > 28
            let top = max(96, (size.height - height) / 2 - 30)
            text.draw(with: CGRect(x: inset, y: top, width: width, height: height + 4), options: [.usesLineFragmentOrigin], context: nil)
            if let next = state.next {
                let nextText = NSAttributedString(string: next.text, attributes: [
                    .font: UIFont.systemFont(ofSize: 32, weight: .semibold),
                    .foregroundColor: UIColor.white.withAlphaComponent(0.45),
                ])
                nextText.draw(with: CGRect(x: inset, y: min(size.height - 70, top + height + 24), width: width, height: 44),
                              options: [.usesLineFragmentOrigin, .truncatesLastVisibleLine], context: nil)
            }
        }
    }

    static func sampleBuffer(from image: UIImage) -> CMSampleBuffer? {
        guard let cgImage = image.cgImage else { return nil }
        let width = cgImage.width, height = cgImage.height
        var pixelBuffer: CVPixelBuffer?
        let attrs = [kCVPixelBufferIOSurfacePropertiesKey: [:]] as CFDictionary
        guard CVPixelBufferCreate(kCFAllocatorDefault, width, height, kCVPixelFormatType_32BGRA, attrs, &pixelBuffer) == kCVReturnSuccess,
              let pixelBuffer else { return nil }
        CVPixelBufferLockBaseAddress(pixelBuffer, [])
        defer { CVPixelBufferUnlockBaseAddress(pixelBuffer, []) }
        guard let context = CGContext(data: CVPixelBufferGetBaseAddress(pixelBuffer), width: width, height: height, bitsPerComponent: 8,
                                      bytesPerRow: CVPixelBufferGetBytesPerRow(pixelBuffer), space: CGColorSpaceCreateDeviceRGB(),
                                      bitmapInfo: CGImageAlphaInfo.noneSkipFirst.rawValue | CGBitmapInfo.byteOrder32Little.rawValue)
        else { return nil }
        context.draw(cgImage, in: CGRect(x: 0, y: 0, width: width, height: height))

        var format: CMVideoFormatDescription?
        guard CMVideoFormatDescriptionCreateForImageBuffer(allocator: kCFAllocatorDefault, imageBuffer: pixelBuffer,
                                                           formatDescriptionOut: &format) == noErr, let format else { return nil }
        var timing = CMSampleTimingInfo(duration: .invalid, presentationTimeStamp: CMClockGetTime(CMClockGetHostTimeClock()),
                                        decodeTimeStamp: .invalid)
        var sample: CMSampleBuffer?
        guard CMSampleBufferCreateReadyWithImageBuffer(allocator: kCFAllocatorDefault, imageBuffer: pixelBuffer, formatDescription: format,
                                                       sampleTiming: &timing, sampleBufferOut: &sample) == noErr, let sample else { return nil }
        if let attachments = CMSampleBufferGetSampleAttachmentsArray(sample, createIfNecessary: true) as? [NSMutableDictionary] {
            attachments.first?[kCMSampleAttachmentKey_DisplayImmediately] = true
        }
        return sample
    }
}

/// Puts the PiP layer into the window (it must be part of the view tree; nearly invisible).
struct LyricsPiPHost: UIViewRepresentable {
    final class HostView: UIView {
        override func layoutSubviews() {
            super.layoutSubviews()
            LyricsPiP.shared.displayLayer.frame = bounds
        }

        override func didMoveToWindow() {
            super.didMoveToWindow()
            if window != nil { LyricsPiP.shared.prepare() }
        }
    }

    func makeUIView(context: Context) -> HostView {
        let view = HostView()
        view.isUserInteractionEnabled = false
        view.layer.addSublayer(LyricsPiP.shared.displayLayer)
        return view
    }

    func updateUIView(_ uiView: HostView, context: Context) {}
}
