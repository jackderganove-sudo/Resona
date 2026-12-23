//
//  PlayerSettingsView.swift
//  Trop
//
//  Created by 686udjie on 20/08/2026.
//

import SwiftUI

struct PlayerSettingsView: View {
    @Environment(\.settingsStore) private var settings

    var body: some View {
        @Bindable var settings = settings

        M3Form(title: "Playback") {
            M3Section {
                SettingsNavigationRow("Equalizer", icon: "slider.vertical.3") {
                    EqualizerView()
                }
            } header: {
                Text("Equalizer")
            } footer: {
                Text("Adjust the sound with presets or a custom curve.")
            }

            M3Section {
                SettingsPickerRow("Audio Quality", icon: "waveform", selection: $settings.audioQuality)
                SettingsToggleRow("Audio Normalization", icon: "speaker.wave.2", isOn: $settings.audioNormalization)
                SettingsToggleRow("Gapless Playback", icon: "arrow.right.arrow.left", isOn: $settings.gaplessPlayback)
                SettingsToggleRow("Preload the next song", icon: "forward.circle", isOn: $settings.preloadNextSong)
                SettingsToggleRow("Prevent audio interruptions", icon: "speaker.wave.2.bubble", isOn: $settings.mixWithOtherAudio)
                M3SliderRow(
                    value: $settings.crossfadeSeconds,
                    range: 0...12,
                    step: 1,
                    format: { $0 < 1 ? String(localized: "Off") : "\(Int($0)) s" }
                ) {
                    Label("Crossfade (experimental)", systemImage: "waveform.path")
                }
                if settings.crossfadeSeconds >= 1 {
                    M3DropdownRow(
                        selection: $settings.crossfadeStyle,
                        options: CrossfadeStyle.allCases.map { ($0, $0.title) }
                    ) {
                        Label("Transition style", systemImage: "dial.medium")
                    }
                    .accessibilityIdentifier("settings.crossfadeStyle")
                }
                M3DropdownRow(
                    selection: $settings.sleepFadeSeconds,
                    options: [(0.0, String(localized: "Off")), (10.0, "10 s"), (30.0, "30 s"), (60.0, "60 s")]
                ) {
                    Label("Sleep timer fade-out", systemImage: "moon.zzz")
                }
            } header: {
                Text("Audio")
            } footer: {
                Text("Preloading resolves the next song's stream ahead of time for faster song changes. “Prevent audio interruptions” plays alongside other apps, so their sounds no longer pause Resona — the lock-screen controls may then be missing. Crossfade blends the end of a song into the next one: Smooth fades evenly, Rise closes the old song with a low-pass sweep, Filter thins out the bass of both, Tape slows the old song down like a stopping tape deck. It is skipped when you skip manually, with repeat one, with the sleep timer set to the end of the song, and between songs of the same album while gapless playback is on.")
            }

            M3Section {
                M3SliderRow(
                    value: Binding(
                        get: { settings.volumeBoostDb },
                        set: { settings.volumeBoostDb = VolumeBoost.clamp($0) }
                    ),
                    range: 0...VolumeBoost.maxDb,
                    step: 1,
                    format: VolumeBoost.label
                ) {
                    Label("Volume booster", systemImage: "speaker.wave.3.fill")
                }
                .accessibilityIdentifier("settings.volumeBoost")
            } header: {
                Text("Volume booster")
            } footer: {
                Text("Makes Resona louder than the maximum system volume. At high levels loud songs can distort, so turn it up step by step. Also in the player menu.")
            }

            // Round 13 (ArchiveTune 16.1's configurable media actions, as far as iOS allows).
            M3Section {
                SettingsPickerRow("Lock screen buttons", icon: "lock.iphone", selection: $settings.lockScreenButtons)
                SettingsToggleRow("Like button on the lock screen", icon: "heart", isOn: $settings.lockScreenLike)
            } header: {
                Text("Lock screen")
            } footer: {
                Text("Lock screen, Control Center and headphones. With 15-second jumps the song buttons are replaced; the like button is in the long-press menu.")
            }
            .onChange(of: settings.lockScreenButtons) { _, _ in PlayerController.shared.setupRemoteCommands() }
            .onChange(of: settings.lockScreenLike) { _, _ in PlayerController.shared.setupRemoteCommands() }

            M3Section {
                SettingsToggleRow("Autoplay Similar", icon: "infinity", isOn: $settings.autoplaySimilar)
                SettingsToggleRow("Persist Queue", icon: "clock.arrow.circlepath", isOn: $settings.persistQueue)
                SettingsToggleRow("Radio without repeats", icon: "dot.radiowaves.left.and.right", isOn: $settings.radioNoRepeat)
                if settings.radioNoRepeat {
                    SettingsStepperRow("Skip songs played in the last", value: Binding(
                        get: { Double(settings.radioNoRepeatHours) }, set: { settings.radioNoRepeatHours = Int($0.rounded()) }
                    ), in: 0...48, step: 1, format: { String(format: String(localized: "%d h"), Int($0)) })
                    SettingsStepperRow("Skip the last songs played", value: Binding(
                        get: { Double(settings.radioNoRepeatSongs) }, set: { settings.radioNoRepeatSongs = Int($0.rounded()) }
                    ), in: 0...300, step: 10, format: { String(Int($0)) })
                }
            } header: {
                Text("Queue")
            } footer: {
                Text("Persist Queue restores your queue, shuffle, and repeat state when the app relaunches. Radio without repeats leaves out songs you heard recently and loads new ones instead of repeating; several seeds take turns.")
            }

            M3Section {
                SettingsToggleRow("Show most-replayed curve", icon: "waveform.path.ecg", isOn: $settings.showMostReplayedCurve)
                SettingsToggleRow("Swipe in the player to skip", icon: "hand.draw", isOn: $settings.playerSwipeAnywhere)
                SettingsToggleRow("Hold next for 2× speed", icon: "forward.fill", isOn: $settings.holdNextFastForward)
                SettingsStepperRow("Soft pause and resume", icon: "speaker.wave.2", value: Binding(
                    get: { Double(settings.playPauseFadeMs) }, set: { settings.playPauseFadeMs = Int($0.rounded()) }
                ), in: 0...1000, step: 50, format: { $0 == 0 ? String(localized: "Off") : String(format: String(localized: "%d ms"), Int($0)) })
            } header: {
                Text("Player")
            } footer: {
                Text("A soft wave behind the progress bar shows which parts of the song are replayed most. Long-press the lightning button in the player for the same switch. Swipe left anywhere in the player for the next song, right for the previous one. While you hold the next button the song plays at double speed; a short tap still skips. Pause and resume fade the sound in and out softly.")
            }

            M3Section {
                SettingsToggleRow("Swipe Artwork to Skip", icon: "hand.draw", isOn: $settings.artworkSwipeNavigation)
            } header: {
                Text("Gestures")
            } footer: {
                Text("Swipe left or right on the artwork in the full player to play the next or previous song.")
            }
        }
        .m3ScreenBackground()
        .miniPlayerTracksScroll()
        .onChange(of: settings.mixWithOtherAudio) { _, _ in
            PlayerController.shared.applyMixWithOtherAudio()
        }
    }
}
