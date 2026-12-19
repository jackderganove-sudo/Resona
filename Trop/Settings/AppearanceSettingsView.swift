//
//  AppearanceSettingsView.swift
//  Trop
//
//  Created by 686udjie on 20/08/2026.
//

import SwiftUI

struct AppearanceSettingsView: View {
    @Environment(SettingsStore.self) private var settings
    @Environment(\.m3) private var m3

    private let columns = Array(repeating: GridItem(.flexible(), spacing: 14), count: 6)

    var body: some View {
        @Bindable var settings = settings

        M3Form(title: "Appearance") {
            M3Section {
                SettingsPickerRow("Theme Mode", icon: "sun.max", selection: $settings.themeMode)
                SettingsNavigationRow("App icon", icon: "app.badge") {
                    AppIconPickerView()
                }
            } header: {
                Text("Theme")
            } footer: {
                Text("Choose how the app follows your device appearance.")
            }

            M3Section {
                Toggle(isOn: Binding(
                    get: { ThemeStore.shared.vice },
                    set: { ThemeStore.shared.vice = $0 }
                )) {
                    Label("Vice", systemImage: "sun.horizon")
                }
            } header: {
                Text("Vice")
            } footer: {
                Text("Sunset colors in pink, orange and purple for the whole app, neon glow on the player buttons. Always dark. Also switched on by the Vice app icon.")
            }

            M3Section {
                Toggle(isOn: Binding(
                    get: { ThemeStore.shared.dynamicColor },
                    set: { ThemeStore.shared.dynamicColor = $0 }
                )) {
                    Label("Colors from artwork", systemImage: "paintpalette")
                }
                Toggle(isOn: Binding(
                    get: { ThemeStore.shared.pureBlack },
                    set: { ThemeStore.shared.pureBlack = $0 }
                )) {
                    Label("Pure black", systemImage: "circle.lefthalf.filled")
                }
                M3SliderRow(
                    value: $settings.glassStrength,
                    range: 0.5...1.5,
                    step: 0.05,
                    format: { "\(Int(($0 * 100).rounded())) %" }
                ) {
                    Label("Blur strength", systemImage: "drop.halffull")
                }
                SettingsPickerRow("Glass style", icon: "sparkles.rectangle.stack", selection: $settings.glassStyle)
            } header: {
                Text("Dynamic color")
            } footer: {
                if settings.glassStyle == .liquid, settings.glassStyle.effective != .liquid {
                    Text("The whole app takes its colors from the current album cover. Liquid Glass needs iPadOS 26, frosted glass is used here.")
                } else if (settings.glassStyle == .liquid) != ResonaLiquidGlassLaunch.active {
                    Text("The whole app takes its colors from the current album cover. The new glass style takes effect after the next app start (close Resona in the app switcher and open it again).")
                } else {
                    Text("The whole app takes its colors from the current album cover.")
                }
            }

            M3Section {
                SettingsPickerRow("Player Style", icon: "rectangle.portrait.on.rectangle.portrait", selection: $settings.playerLayoutStyle)
                if settings.playerLayoutStyle == .editorial || settings.playerLayoutStyle == .immersive {
                    SettingsToggleRow("Rotate the cover while playing", icon: "arrow.trianglehead.2.clockwise.rotate.90", isOn: $settings.rotateArtwork)
                }
                SettingsPickerRow("Player Background", icon: "photo", selection: $settings.playerBackgroundStyle)
                if settings.playerBackgroundStyle.effective != .staticGradient {
                    SettingsToggleRow("Bass pulse", icon: "waveform", isOn: $settings.playerBassPulse)
                }
                SettingsToggleRow("Show audio details", icon: "waveform.badge.magnifyingglass", isOn: $settings.showAudioDetails)
                M3SliderRow(
                    value: $settings.playerBackgroundBrightness,
                    range: 0.7...1.3,
                    step: 0.05,
                    format: { "\(Int(($0 * 100).rounded())) %" }
                ) {
                    Label("Background brightness", systemImage: "sun.max")
                }
            } header: {
                Text("Player")
            } footer: {
                Text("Canvas: the background follows the colours of the song's animated canvas (the video itself stays hidden); songs without a canvas get the slowly turning, blurred cover. Cover gradient: the cover colours flow slowly. Animated cover: the blurred cover turns for every song. Bass pulse: the background swells slightly with the kicks of the song (taken from the song's own audio, never the microphone; a streamed song is loaded once more in the background for this). Pauses with the music, in the background and in Low Power Mode, and stays still when Reduce Motion is on. Text contrast is kept readable automatically.")
            }

            M3Section {
                SettingsPickerRow("Lyrics Alignment", icon: settings.lyricsAlignment.iconName, selection: $settings.lyricsAlignment)
                M3SliderRow(
                    value: $settings.lyricsFontSize,
                    range: 16...44,
                    step: 1,
                    format: { "\(Int($0)) pt" }
                ) {
                    Label("Lyrics Font Size", systemImage: "textformat.size")
                } preview: {
                    // Live preview in the karaoke style of the player.
                    Text("Sing it loud")
                        .font(.system(size: settings.lyricsFontSize, weight: .bold))
                        .foregroundStyle(m3.onSurface)
                        .lineLimit(1)
                        .minimumScaleFactor(0.5)
                        .frame(maxWidth: .infinity, alignment: settings.lyricsAlignment.textAlignment)
                        .padding(.vertical, 14)
                        .padding(.horizontal, 16)
                        .background(m3.surfaceContainerHighest, in: RoundedRectangle(cornerRadius: M3Shape.large, style: .continuous))
                        .animation(M3Motion.fastSpatial, value: settings.lyricsFontSize)
                }
            } header: {
                Text("Lyrics")
            }

            M3Section {
                M3DropdownRow(
                    selection: $settings.defaultTab,
                    options: ResonaTab.ordered.map { (value: $0.rawValue, title: $0.plainTitle) }
                ) {
                    Label("Default Tab", systemImage: "square.grid.2x2")
                }
            } header: {
                Text("General")
            }
        }
        .m3ScreenBackground()
        .miniPlayerTracksScroll()
    }
}
