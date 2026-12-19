//
//  TropApp.swift
//  Trop
//
//  Created by 686udjie on 28/06/2026.
//

import Nuke
import SwiftUI

@main
struct TropApp: App {
    @State private var settings = SettingsStore.shared

    init() {
        // Before any window exists: Liquid Glass vs. frosted for this run.
        ResonaLiquidGlassLaunch.apply()
        M3Font.registerFonts()
        ResonaAppearance.configure()
        configureNuke()
        ensureDirectories()
        Log.wireSwiftyTube()
        PlayerController.registerRemoteControlSupport()
        Task { @MainActor in CrossfadeEngine.shared.start() }
        observePlaybackSettings()
        Task { await InnerTubeClient.tropShared.syncTropLocale() }
        // AMLL TTML DB index (round 15): loaded / revalidated in the background.
        Task.detached(priority: .utility) { await AMLLIndexStore.shared.warmUp() }
        Task { @MainActor in DiscordIntegration.shared.start() }
        Task { @MainActor in LastFMIntegration.shared.start() }
        #if DEBUG
        Task { @MainActor in CrossfadeTestHarness.runIfRequested() }
        Task { @MainActor in TestMode.applyPlayerStyleIfRequested() }
        Task { @MainActor in
            try? await Task.sleep(for: .seconds(2))
            TestMode.seedLongQueueIfRequested()
        }
        #endif
    }

    /// Re-applies mpv playback settings whenever the user changes the
    /// equalizer or the audio filters from any screen.
    private func observePlaybackSettings() {
        func register() {
            withObservationTracking {
                let settings = SettingsStore.shared
                _ = settings.equalizerEnabled
                _ = settings.equalizerGains
                _ = settings.audioNormalization
                _ = settings.gaplessPlayback
                _ = settings.volumeBoostDb
            } onChange: {
                Task { @MainActor in
                    PlayerController.shared.applyPlaybackSettings()
                }
            }
        }
        register()
    }

    var body: some Scene {
        WindowGroup {
            ContentView()
                .m3Theme()
                .toggleStyle(.m3)
                .preferredColorScheme(ThemeStore.shared.vice ? .dark : settings.preferredColorScheme)
                .environment(settings)
                .environment(\.downloadManager, DownloadManager.shared)
                .modifier(HomeSyncLinkHandler())
        }
        .commands { ResonaCommands() }
    }

    private func configureNuke() {
        let dataCache = try? DataCache(name: "com.trop.nuke")
        dataCache?.sizeLimit = 2 * 1024 * 1024 * 1024

        var config = ImagePipeline.Configuration()
        config.dataCache = dataCache
        config.imageCache = ImageCache(costLimit: 100 * 1024 * 1024)

        ImagePipeline.shared = ImagePipeline(configuration: config)
    }

    private func ensureDirectories() {
        let docs = FileManager.default.urls(for: .documentDirectory, in: .userDomainMask).first ?? FileManager.default.temporaryDirectory
        try? FileManager.default.createDirectory(at: docs.appendingPathComponent("Downloads"), withIntermediateDirectories: true)
        try? FileManager.default.createDirectory(at: docs.appendingPathComponent("Player"), withIntermediateDirectories: true)
    }
}
