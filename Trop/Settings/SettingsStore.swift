//
//  SettingsStore.swift
//  Trop
//
//  Created by 686udjie on 20/08/2026.
//

import SwiftUI

protocol SettingsOption: CaseIterable, Hashable, Identifiable, RawRepresentable where RawValue == String {
    var displayName: String { get }
}

enum ThemeMode: String, CaseIterable, Identifiable, SettingsOption {
    case system
    case light
    case dark

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .system: return "System"
        case .light: return "Light"
        case .dark: return "Dark"
        }
    }
}

/// Round 11: the player background is only ever a colour gradient (no video).
enum PlayerBackgroundStyle: String, CaseIterable, Identifiable, SettingsOption {
    /// Gradient that follows the colours of the running canvas (cover without one).
    case canvasGradient
    /// Slowly flowing gradient from the cover colours.
    case dynamic
    /// Round 15: the heavily blurred cover, slowly turning (every song).
    case animatedCover
    /// Gradient from the cover colours, not moving.
    case staticGradient
    /// Older values, shown as the cover gradient.
    case blurredCover
    case solid

    static var allCases: [PlayerBackgroundStyle] { [.canvasGradient, .dynamic, .animatedCover, .staticGradient] }

    var id: String { rawValue }

    /// Legacy values behave like the cover gradient.
    var effective: PlayerBackgroundStyle {
        switch self {
        case .blurredCover, .solid: return .dynamic
        default: return self
        }
    }

    var displayName: String {
        switch self {
        case .canvasGradient: return "Animated gradient (canvas)"
        case .dynamic, .blurredCover, .solid: return "Animated gradient (cover)"
        case .animatedCover: return "Animated cover"
        case .staticGradient: return "Static gradient"
        }
    }
}

/// Full player layout in portrait.
/// Look of every glass surface (mini player, bars, sheets, menus, cards).
enum ResonaGlassStyle: String, CaseIterable, Identifiable, SettingsOption {
    /// Flat, matte blur with the cover tint (Resona's own look).
    case frosted
    /// Apple's Liquid Glass (iOS 26+): refraction and a light edge.
    case liquid

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .frosted: return "Frosted"
        case .liquid: return "Liquid Glass"
        }
    }

    /// Liquid Glass needs iOS 26; older systems keep frosted.
    var effective: ResonaGlassStyle {
        if #available(iOS 26.0, *) { return self }
        return .frosted
    }
}

enum PlayerLayoutStyle: String, CaseIterable, Identifiable, SettingsOption {
    case largeCover
    case smallCoverLyrics
    /// Round 10 (after ArchiveTune 15's V10): die-cut cover, serif headline.
    case editorial
    /// Round 10: canvas / turning cover full screen, controls on a scrim.
    case immersive

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .largeCover: return "Large cover"
        case .smallCoverLyrics: return "Small cover + lyrics"
        case .editorial: return "Editorial"
        case .immersive: return "Immersive"
        }
    }
}

/// Word animation of the active line (round 15; same names as Android's
/// `ResonaWordStyle`). Line-synced lyrics get estimated word timing.
enum LyricsWordStyle: String, CaseIterable, Identifiable, SettingsOption {
    /// Soft, feathered fill edge; no glow, no movement (default).
    case fill
    /// Each syllable flashes and settles to calm white; no afterglow.
    case glow
    /// Each syllable hops up once when it starts.
    case bounce
    /// A crest runs along the line with the singing.
    case wave
    /// Whole line only.
    case off

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .fill: return "Fill"
        case .glow: return "Glow"
        case .bounce: return "Bounce"
        case .wave: return "Wave"
        case .off: return "Off (line only)"
        }
    }
}

/// How the current lyric line is animated.
enum LyricsAnimationStyle: String, CaseIterable, Identifiable, SettingsOption {
    case karaoke
    case line
    case still

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .karaoke: return "Karaoke word by word"
        case .line: return "Line only"
        case .still: return "Static"
        }
    }
}

enum LyricsAlignment: String, CaseIterable, Identifiable, SettingsOption {
    case left
    case center
    case right

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .left: return "Left"
        case .center: return "Center"
        case .right: return "Right"
        }
    }

    var iconName: String {
        switch self {
        case .left: return "text.alignleft"
        case .center: return "text.aligncenter"
        case .right: return "text.alignright"
        }
    }

    var textAlignment: Alignment {
        switch self {
        case .left: return .leading
        case .center: return .center
        case .right: return .trailing
        }
    }

    var multilineTextAlignment: TextAlignment {
        switch self {
        case .left: return .leading
        case .center: return .center
        case .right: return .trailing
        }
    }
}

extension AudioQuality: SettingsOption {
    public var displayName: String {
        switch self {
        case .auto: return "Auto"
        case .high: return "High"
        case .medium: return "Medium"
        case .low: return "Low"
        }
    }
}

extension DownloadQuality: SettingsOption {
    public var displayName: String {
        switch self {
        case .auto: return "Auto"
        case .high: return "High (128–192 kbps)"
        case .standard: return "Standard (64–96 kbps)"
        }
    }
}

struct AccentPreset: Identifiable, Hashable {
    let name: String
    let color: Color

    var id: String { name }

    /// The pre-baked alternate app icon matching this accent, or nil when
    /// the accent equals the default.
    var alternateIconName: String? {
        nil
    }

    static let all: [AccentPreset] = [
        AccentPreset(name: "Red", color: Color(red: 0.91, green: 0.22, blue: 0.22)),
        AccentPreset(name: "Blue", color: Color(red: 0, green: 0.48, blue: 1)),
        AccentPreset(name: "Orange", color: Color(red: 0.95, green: 0.45, blue: 0.13)),
        AccentPreset(name: "Amber", color: Color(red: 0.98, green: 0.70, blue: 0.15)),
        AccentPreset(name: "Green", color: Color(red: 0.18, green: 0.72, blue: 0.32)),
        AccentPreset(name: "Teal", color: Color(red: 0.12, green: 0.65, blue: 0.60)),
        AccentPreset(name: "Cyan", color: Color(red: 0.15, green: 0.70, blue: 0.90)),
        AccentPreset(name: "Purple", color: Color(red: 0.60, green: 0.35, blue: 0.90)),
        AccentPreset(name: "Pink", color: Color(red: 0.94, green: 0.35, blue: 0.66)),
        AccentPreset(name: "Indigo", color: Color(red: 0.33, green: 0.40, blue: 0.95)),
        AccentPreset(name: "Lime", color: Color(red: 0.55, green: 0.75, blue: 0.20)),
        AccentPreset(name: "Brown", color: Color(red: 0.62, green: 0.43, blue: 0.30))
    ]
}

@Observable
final class SettingsStore {
    static let shared = SettingsStore()

    // MARK: - Appearance

    var themeMode: ThemeMode {
        didSet { Self.defaults.set(themeMode.rawValue, forKey: Keys.themeMode) }
    }

    /// Resona: the accent always follows the dynamic Material scheme.
    var accentColor: Color {
        MainActor.assumeIsolated { ThemeStore.shared.dark.primary }
    }

    var accentName: String {
        didSet {
            Self.defaults.set(accentName, forKey: Keys.accentName)
        }
    }

    var playerBackgroundStyle: PlayerBackgroundStyle {
        didSet { Self.defaults.set(playerBackgroundStyle.rawValue, forKey: Keys.playerBackgroundStyle) }
    }

    var preferredColorScheme: ColorScheme? {
        switch themeMode {
        case .system: return nil
        case .light: return .light
        case .dark: return .dark
        }
    }

    var defaultTab: Int {
        didSet { Self.defaults.set(defaultTab, forKey: Keys.defaultTab) }
    }

    // MARK: - Lyrics appearance

    var lyricsFontSize: Double {
        didSet { Self.defaults.set(lyricsFontSize, forKey: Keys.lyricsFontSize) }
    }

    var lyricsAlignment: LyricsAlignment {
        didSet { Self.defaults.set(lyricsAlignment.rawValue, forKey: Keys.lyricsAlignment) }
    }

    /// Shifts lyric timing by this many seconds (positive = later, negative = earlier).
    /// Lyrics offset of the CURRENT song (saved per song; LyricsView loads
    /// the stored value whenever the song changes).
    /// Round 16: start lyrics Picture in Picture by itself when leaving the app while music plays.
    var lyricsPiPAuto: Bool {
        didSet {
            Self.defaults.set(lyricsPiPAuto, forKey: Keys.lyricsPiPAuto)
            let on = lyricsPiPAuto
            Task { @MainActor in LyricsPiP.shared.setAutomatic(on) }
        }
    }

    var lyricsOffsetSeconds: Double {
        didSet {
            Self.defaults.set(lyricsOffsetSeconds, forKey: Keys.lyricsOffsetSeconds)
            let value = lyricsOffsetSeconds
            MainActor.assumeIsolated {
                LyricsSongAdjustments.shared.setOffset(value, for: NowPlaying.shared.videoId)
            }
        }
    }

    /// Shows a progress ring during long instrumental gaps in synced lyrics.
    var showIntervalIndicator: Bool {
        didSet { Self.defaults.set(showIntervalIndicator, forKey: Keys.showIntervalIndicator) }
    }

    /// Displays romanized lyrics for Japanese/Korean/Cyrillic lines when available.
    var romanizeCurrentTrack: Bool {
        didSet { Self.defaults.set(romanizeCurrentTrack, forKey: Keys.romanizeCurrentTrack) }
    }

    // MARK: - Playback

    var equalizerEnabled: Bool {
        didSet { Self.defaults.set(equalizerEnabled, forKey: Keys.equalizerEnabled) }
    }

    /// The id of the selected preset, or "custom" when the user edited bands manually.
    var equalizerPresetID: String {
        didSet { Self.defaults.set(equalizerPresetID, forKey: Keys.equalizerPresetID) }
    }

    /// Current band gains in dB, one per `equalizerFrequencies`.
    var equalizerGains: [Double] {
        didSet { Self.defaults.set(equalizerGains, forKey: Keys.equalizerGains) }
    }

    /// Round 16: AutoEq profile (bundle line, "" = off) and its strength in % (per output via OutputEqualizer).
    var autoEqProfile: String {
        didSet { Self.defaults.set(autoEqProfile, forKey: Keys.autoEqProfile) }
    }

    var autoEqStrength: Int {
        didSet { Self.defaults.set(autoEqStrength, forKey: Keys.autoEqStrength) }
    }

    var audioQuality: AudioQuality {
        didSet { Self.defaults.set(audioQuality.rawValue, forKey: Keys.audioQuality) }
    }

    var audioNormalization: Bool {
        didSet { Self.defaults.set(audioNormalization, forKey: Keys.audioNormalization) }
    }

    /// Resolve the next song's stream ahead of time (faster song changes).
    var preloadNextSong: Bool {
        didSet { Self.defaults.set(preloadNextSong, forKey: Keys.preloadNextSong) }
    }

    /// Play alongside other apps' audio: their sounds no longer pause
    /// Resona (the lock-screen controls may then be missing).
    var mixWithOtherAudio: Bool {
        didSet { Self.defaults.set(mixWithOtherAudio, forKey: Keys.mixWithOtherAudio) }
    }

    /// Lyrics translation: Apple on device or an AI model via OpenRouter.
    var lyricsTranslationEngine: LyricsTranslationEngine {
        didSet { Self.defaults.set(lyricsTranslationEngine.rawValue, forKey: Keys.lyricsTranslationEngine) }
    }

    var openRouterModel: String {
        didSet { Self.defaults.set(openRouterModel, forKey: Keys.openRouterModel) }
    }

    /// Appended to the default translation prompt.
    var openRouterPrompt: String {
        didSet { Self.defaults.set(openRouterPrompt, forKey: Keys.openRouterPrompt) }
    }

    /// Full-screen lyrics: no status bar, home indicator fades.
    var lyricsHideStatusBar: Bool {
        didSet { Self.defaults.set(lyricsHideStatusBar, forKey: Keys.lyricsHideStatusBar) }
    }

    /// Full-screen lyrics: ✕ / ⋯ only appear after a tap (for ~3 s).
    var lyricsAutoHideButtons: Bool {
        didSet { Self.defaults.set(lyricsAutoHideButtons, forKey: Keys.lyricsAutoHideButtons) }
    }

    /// "Most replayed" wave behind the player's progress bar.
    var showMostReplayedCurve: Bool {
        didSet { Self.defaults.set(showMostReplayedCurve, forKey: Keys.showMostReplayedCurve) }
    }

    /// iPad full-screen lyrics: fade out title/controls after 5 s without
    /// touch (off by default — controls always visible).
    var lyricsAutoHideControls: Bool {
        didSet { Self.defaults.set(lyricsAutoHideControls, forKey: Keys.lyricsAutoHideControls) }
    }

    /// Shifts the lyric line change (scroll) earlier (−) or later (+), ms.
    var lyricsLineChangeAdjustMs: Double {
        didSet { Self.defaults.set(lyricsLineChangeAdjustMs, forKey: Keys.lyricsLineChangeAdjustMs) }
    }

    /// Brightness of the player background (0.7–1.3, 1 = default).
    var playerBackgroundBrightness: Double {
        didSet { Self.defaults.set(playerBackgroundBrightness, forKey: Keys.playerBackgroundBrightness) }
    }

    /// Technical stream info (codec • bitrate • size) under the player title.
    var showAudioDetails: Bool {
        didSet { Self.defaults.set(showAudioDetails, forKey: Keys.showAudioDetails) }
    }

    /// Downloaded playlists: delete songs locally that were removed from the
    /// playlist on YouTube Music.
    var removeDeletedPlaylistSongs: Bool {
        didSet { Self.defaults.set(removeDeletedPlaylistSongs, forKey: Keys.removeDeletedPlaylistSongs) }
    }

    var lyricsAnimationStyle: LyricsAnimationStyle {
        didSet { Self.defaults.set(lyricsAnimationStyle.rawValue, forKey: Keys.lyricsAnimationStyle) }
    }

    var lyricsWordStyle: LyricsWordStyle {
        didSet { Self.defaults.set(lyricsWordStyle.rawValue, forKey: Keys.lyricsWordStyle) }
    }

    var playerLayoutStyle: PlayerLayoutStyle {
        didSet { Self.defaults.set(playerLayoutStyle.rawValue, forKey: Keys.playerLayoutStyle) }
    }

    /// Frosted or Liquid Glass. Stored where ResonaLiquidGlassLaunch reads it
    /// before the first window exists (system chrome switches on next launch).
    var glassStyle: ResonaGlassStyle {
        didSet { Self.defaults.set(glassStyle.rawValue, forKey: Keys.glassStyle) }
    }

    /// Strength of the frosted glass (0.5 = see-through, 1.5 = dense).
    var glassStrength: Double {
        didSet { Self.defaults.set(glassStrength, forKey: Keys.glassStrength) }
    }

    /// German translation under each line (provider's or on-device).
    var lyricsTranslationMode: LyricsTranslationMode {
        didSet { Self.defaults.set(lyricsTranslationMode.rawValue, forKey: Keys.lyricsTranslationMode) }
    }

    /// Show the provider's translation under each line.
    var showLyricsTranslation: Bool {
        didSet { Self.defaults.set(showLyricsTranslation, forKey: Keys.showLyricsTranslation) }
    }

    /// Sleep timer fades the volume out over its last N seconds (0 = off).
    var sleepFadeSeconds: Double {
        didSet { Self.defaults.set(sleepFadeSeconds, forKey: Keys.sleepFadeSeconds) }
    }

    /// Smart downloads (off by default): most played + liked, on Wi-Fi.
    var smartDownloadsEnabled: Bool {
        didSet { Self.defaults.set(smartDownloadsEnabled, forKey: Keys.smartDownloadsEnabled) }
    }

    /// Storage limit for smart downloads in GB.
    var smartDownloadsLimitGB: Double {
        didSet { Self.defaults.set(smartDownloadsLimitGB, forKey: Keys.smartDownloadsLimitGB) }
    }

    /// WhisperKit model for "Sync with AI".
    /// Slowed / sped-up songs: calibrate the lyrics tempo with AI.
    var aiCalibrationMode: AICalibrationMode {
        didSet { Self.defaults.set(aiCalibrationMode.rawValue, forKey: Keys.aiCalibrationMode) }
    }

    var aiSyncModel: AISyncModel {
        didSet { Self.defaults.set(aiSyncModel.rawValue, forKey: Keys.aiSyncModel) }
    }

    /// Crossfade length between songs in seconds (0 = off).
    var crossfadeSeconds: Double {
        didSet { Self.defaults.set(crossfadeSeconds, forKey: Keys.crossfadeSeconds) }
    }

    /// Lock screen / Control Center buttons (round 13).
    var lockScreenButtons: LockScreenButtons {
        didSet { Self.defaults.set(lockScreenButtons.rawValue, forKey: Keys.lockScreenButtons) }
    }

    /// Like button in the lock screen's long-press menu (round 13).
    var lockScreenLike: Bool {
        didSet { Self.defaults.set(lockScreenLike, forKey: Keys.lockScreenLike) }
    }

    /// How the crossfade sounds (round 13, ArchiveTune 16.1 "Smart Mix" styles).
    var crossfadeStyle: CrossfadeStyle {
        didSet { Self.defaults.set(crossfadeStyle.rawValue, forKey: Keys.crossfadeStyle) }
    }

    /// Slowly flowing mesh gradient behind the player.
    var animatedPlayerBackground: Bool {
        didSet { Self.defaults.set(animatedPlayerBackground, forKey: Keys.animatedPlayerBackground) }
    }

    /// Editorial / Immersive: the cover turns slowly while playing.
    var rotateArtwork: Bool {
        didSet { Self.defaults.set(rotateArtwork, forKey: Keys.rotateArtwork) }
    }

    var gaplessPlayback: Bool {
        didSet { Self.defaults.set(gaplessPlayback, forKey: Keys.gaplessPlayback) }
    }

    var autoplaySimilar: Bool {
        didSet { Self.defaults.set(autoplaySimilar, forKey: Keys.autoplaySimilar) }
    }

    /// Round 15: the player background swells with the bass of the song
    /// (decoded a second time by a silent mpv instance, see BassPulse).
    var playerBassPulse: Bool {
        didSet { Self.defaults.set(playerBassPulse, forKey: Keys.playerBassPulse) }
    }

    /// Round 15: soft fade on pause/resume in ms (0 = off).
    var playPauseFadeMs: Int {
        didSet { Self.defaults.set(playPauseFadeMs, forKey: Keys.playPauseFadeMs) }
    }

    /// Round 15: swipe left/right anywhere in the player for next/previous.
    var playerSwipeAnywhere: Bool {
        didSet { Self.defaults.set(playerSwipeAnywhere, forKey: Keys.playerSwipeAnywhere) }
    }

    /// Round 15: holding the next button plays at double speed.
    var holdNextFastForward: Bool {
        didSet { Self.defaults.set(holdNextFastForward, forKey: Keys.holdNextFastForward) }
    }

    /// Round 15: radio without repeats (songs of the last hours / last songs are skipped).
    var radioNoRepeat: Bool {
        didSet { Self.defaults.set(radioNoRepeat, forKey: Keys.radioNoRepeat) }
    }

    var radioNoRepeatHours: Int {
        didSet { Self.defaults.set(radioNoRepeatHours, forKey: Keys.radioNoRepeatHours) }
    }

    var radioNoRepeatSongs: Int {
        didSet { Self.defaults.set(radioNoRepeatSongs, forKey: Keys.radioNoRepeatSongs) }
    }

    var persistQueue: Bool {
        didSet { Self.defaults.set(persistQueue, forKey: Keys.persistQueue) }
    }

    var lastRadioStyle: RadioStyle {
        didSet { Self.defaults.set(lastRadioStyle.rawValue, forKey: Keys.lastRadioStyle) }
    }

    var lastRadioLimit: Int {
        didSet { Self.defaults.set(lastRadioLimit, forKey: Keys.lastRadioLimit) }
    }

    var lastRadioAllowExplicit: Bool {
        didSet { Self.defaults.set(lastRadioAllowExplicit, forKey: Keys.lastRadioAllowExplicit) }
    }

    var playerVolume: Double {
        didSet { Self.defaults.set(playerVolume, forKey: Keys.playerVolume) }
    }

    /// Volume booster above the system volume, 0 (off) … +12 dB.
    var volumeBoostDb: Double {
        didSet { Self.defaults.set(volumeBoostDb, forKey: Keys.volumeBoostDb) }
    }

    var artworkSwipeNavigation: Bool {
        didSet { Self.defaults.set(artworkSwipeNavigation, forKey: Keys.artworkSwipeNavigation) }
    }

    // MARK: - Content

    var hideExplicit: Bool {
        didSet { Self.defaults.set(hideExplicit, forKey: Keys.hideExplicit) }
    }

    var showQuickPicks: Bool {
        didSet { Self.defaults.set(showQuickPicks, forKey: Keys.showQuickPicks) }
    }

    /// Round 17: home shelf "DJ mixes" (Mixcloud).
    var showDjMixes: Bool {
        didSet { Self.defaults.set(showDjMixes, forKey: Keys.showDjMixes) }
    }

    var topListsLength: Int {
        didSet { Self.defaults.set(topListsLength, forKey: Keys.topListsLength) }
    }

    var contentCountry: String {
        didSet {
            Self.defaults.set(contentCountry, forKey: Keys.contentCountry)
            Task { await InnerTubeClient.tropShared.syncTropLocale() }
        }
    }

    // MARK: - Lyrics providers

    var disabledLyricsProviders: Set<String> {
        didSet { Self.defaults.set(disabledLyricsProviders.sorted(), forKey: Keys.disabledLyricsProviders) }
    }

    // MARK: - Privacy

    var trackSearchHistory: Bool {
        didSet { Self.defaults.set(trackSearchHistory, forKey: Keys.trackSearchHistory) }
    }

    var trackPlayHistory: Bool {
        didSet { Self.defaults.set(trackPlayHistory, forKey: Keys.trackPlayHistory) }
    }

    // MARK: - Downloads & storage

    var downloadQuality: DownloadQuality {
        didSet { Self.defaults.set(downloadQuality.rawValue, forKey: Keys.downloadQuality) }
    }

    var wifiOnlyDownloads: Bool {
        didSet { Self.defaults.set(wifiOnlyDownloads, forKey: Keys.wifiOnlyDownloads) }
    }

    var autoDownloadOnLike: Bool {
        didSet { Self.defaults.set(autoDownloadOnLike, forKey: Keys.autoDownloadOnLike) }
    }

    var autoDownloadNewEpisodes: Bool {
        didSet { Self.defaults.set(autoDownloadNewEpisodes, forKey: Keys.autoDownloadNewEpisodes) }
    }

    // MARK: - Sync

    var syncArtists: Bool {
        didSet { Self.defaults.set(syncArtists, forKey: Keys.syncArtists) }
    }

    var syncPlaylists: Bool {
        didSet { Self.defaults.set(syncPlaylists, forKey: Keys.syncPlaylists) }
    }

    var syncAlbums: Bool {
        didSet { Self.defaults.set(syncAlbums, forKey: Keys.syncAlbums) }
    }

    var syncPodcasts: Bool {
        didSet { Self.defaults.set(syncPodcasts, forKey: Keys.syncPodcasts) }
    }

    var syncSongs: Bool {
        didSet { Self.defaults.set(syncSongs, forKey: Keys.syncSongs) }
    }

    // MARK: - Spotify Canvas

    var canvasEnabled: Bool {
        didSet { Self.defaults.set(canvasEnabled, forKey: Keys.canvasEnabled) }
    }

    var canvasOverCellular: Bool {
        didSet { Self.defaults.set(canvasOverCellular, forKey: Keys.canvasOverCellular) }
    }

    // MARK: - Keys

    private enum Keys {
        static let themeMode = "settings.themeMode"
        static let accentName = "settings.accentName"
        static let playerBackgroundStyle = "settings.playerBackgroundStyle"
        static let defaultTab = "settings.defaultTab"
        static let lyricsFontSize = "settings.lyricsFontSize"
        static let lyricsAlignment = "settings.lyricsAlignment"
        static let lyricsOffsetSeconds = "settings.lyricsOffsetSeconds"
        static let lyricsPiPAuto = "resona.lyricsPiPAuto"
        static let showIntervalIndicator = "settings.showIntervalIndicator"
        static let romanizeCurrentTrack = "settings.romanizeCurrentTrack"
        static let equalizerEnabled = "settings.equalizerEnabled"
        static let equalizerPresetID = "settings.equalizerPresetID"
        static let equalizerGains = "settings.equalizerGains"
        static let autoEqProfile = "settings.autoEqProfile"
        static let autoEqStrength = "settings.autoEqStrength"
        static let audioQuality = "settings.audioQuality"
        static let audioNormalization = "settings.audioNormalization"
        static let gaplessPlayback = "settings.gaplessPlayback"
        static let animatedPlayerBackground = "resona.animatedPlayerBackground"
        static let rotateArtwork = "resona.rotateArtwork"
        static let lyricsLineChangeAdjustMs = "resona.lyricsLineChangeAdjustMs"
        static let lyricsAutoHideControls = "resona.lyricsAutoHideControls"
        static let showMostReplayedCurve = "resona.showMostReplayedCurve"
        static let lyricsHideStatusBar = "resona.lyricsHideStatusBar"
        static let lyricsTranslationEngine = "resona.lyricsTranslationEngine"
        static let preloadNextSong = "resona.preloadNextSong"
        static let mixWithOtherAudio = "resona.mixWithOtherAudio"
        static let openRouterModel = "resona.openRouterModel"
        static let openRouterPrompt = "resona.openRouterPrompt"
        static let lyricsAutoHideButtons = "resona.lyricsAutoHideButtons"
        static let playerBackgroundBrightness = "resona.playerBackgroundBrightness"
        static let showAudioDetails = "resona.showAudioDetails"
        static let crossfadeSeconds = "resona.crossfadeSeconds"
        static let crossfadeStyle = "resona.crossfadeStyle"
        static let lockScreenButtons = "resona.lockScreenButtons"
        static let lockScreenLike = "resona.lockScreenLike"
        static let sleepFadeSeconds = "resona.sleepFadeSeconds"
        static let lyricsTranslationMode = "resona.lyricsTranslationMode"
        static let smartDownloadsEnabled = "resona.smartDownloadsEnabled"
        static let aiSyncModel = "resona.aiSyncModel"
        static let aiCalibrationMode = "resona.aiCalibrationMode"
        static let smartDownloadsLimitGB = "resona.smartDownloadsLimitGB"
        static let removeDeletedPlaylistSongs = "resona.removeDeletedPlaylistSongs"
        static let lyricsAnimationStyle = "resona.lyricsAnimationStyle"
        static let lyricsWordStyle = "resona.lyricsWordStyle"
        static let playerLayoutStyle = "resona.playerLayoutStyle"
        static let glassStrength = "resona.glassStrength"
        static let glassStyle = "resona.glassStyle"
        static let showLyricsTranslation = "resona.showLyricsTranslation"
        static let autoplaySimilar = "settings.autoplaySimilar"
        static let playerBassPulse = "resona.playerBassPulse"
        static let playPauseFadeMs = "resona.playPauseFadeMs"
        static let playerSwipeAnywhere = "resona.playerSwipeAnywhere"
        static let holdNextFastForward = "resona.holdNextFastForward"
        static let radioNoRepeat = "resona.radioNoRepeat"
        static let radioNoRepeatHours = "resona.radioNoRepeatHours"
        static let radioNoRepeatSongs = "resona.radioNoRepeatSongs"
        static let persistQueue = "settings.persistQueue"
        static let lastRadioStyle = "settings.lastRadioStyle"
        static let lastRadioLimit = "settings.lastRadioLimit"
        static let lastRadioAllowExplicit = "settings.lastRadioAllowExplicit"
        static let playerVolume = "settings.playerVolume"
        static let volumeBoostDb = "resona.volumeBoostDb"
        static let artworkSwipeNavigation = "settings.artworkSwipeNavigation"
        static let hideExplicit = "settings.hideExplicit"
        static let showQuickPicks = "settings.showQuickPicks"
        static let showDjMixes = "settings.showDjMixes"
        static let topListsLength = "settings.topListsLength"
        static let contentCountry = "settings.contentCountry"
        static let disabledLyricsProviders = "settings.disabledLyricsProviders"
        static let trackSearchHistory = "settings.trackSearchHistory"
        static let trackPlayHistory = "settings.trackPlayHistory"
        static let downloadQuality = "settings.downloadQuality"
        static let wifiOnlyDownloads = "settings.wifiOnlyDownloads"
        static let autoDownloadOnLike = "settings.autoDownloadOnLike"
        static let autoDownloadNewEpisodes = "settings.autoDownloadNewEpisodes"
        static let syncArtists = "settings.syncArtists"
        static let syncPlaylists = "settings.syncPlaylists"
        static let syncAlbums = "settings.syncAlbums"
        static let syncPodcasts = "settings.syncPodcasts"
        static let syncSongs = "settings.syncSongs"
        static let canvasEnabled = "settings.canvasEnabled"
        static let canvasOverCellular = "settings.canvasOverCellular"
    }

    private static let defaults: UserDefaults = .standard

    private static func load<T>(_ key: String, default defaultValue: T) -> T {
        defaults.object(forKey: key) as? T ?? defaultValue
    }

    private static func loadString(_ key: String, default defaultValue: String) -> String {
        defaults.string(forKey: key) ?? defaultValue
    }

    private static func loadEnum<E: RawRepresentable>(_ key: String, default defaultValue: E) -> E where E.RawValue == String {
        E(rawValue: defaults.string(forKey: key) ?? "") ?? defaultValue
    }

    private init() {
        let d = Self.defaults
        themeMode = Self.loadEnum(Keys.themeMode, default: .dark)
        accentName = d.string(forKey: Keys.accentName) ?? AccentPreset.all[0].name
        playerBackgroundStyle = Self.loadEnum(Keys.playerBackgroundStyle, default: .canvasGradient)
        // Migrated when Explore took index 2 (was Search): stored 2 → 3.
        let storedTab = Self.load(Keys.defaultTab, default: 0)
        defaultTab = storedTab == 2 ? 3 : storedTab
        lyricsFontSize = Self.load(Keys.lyricsFontSize, default: 30)
        lyricsAlignment = Self.loadEnum(Keys.lyricsAlignment, default: .left)
        lyricsOffsetSeconds = Self.load(Keys.lyricsOffsetSeconds, default: 0)
        lyricsPiPAuto = Self.load(Keys.lyricsPiPAuto, default: false)
        showIntervalIndicator = Self.load(Keys.showIntervalIndicator, default: true)
        romanizeCurrentTrack = Self.load(Keys.romanizeCurrentTrack, default: true)
        equalizerEnabled = Self.load(Keys.equalizerEnabled, default: false)
        equalizerPresetID = Self.loadString(Keys.equalizerPresetID, default: "flat")
        autoEqProfile = Self.loadString(Keys.autoEqProfile, default: "")
        autoEqStrength = Self.load(Keys.autoEqStrength, default: 100)
        if let saved = d.array(forKey: Keys.equalizerGains) as? [Double], saved.count == equalizerFrequencies.count {
            equalizerGains = saved
        } else {
            equalizerGains = EqualizerPresets.all.first?.gains ?? Array(repeating: 0, count: equalizerFrequencies.count)
        }
        audioQuality = Self.loadEnum(Keys.audioQuality, default: .auto)
        audioNormalization = Self.load(Keys.audioNormalization, default: false)
        gaplessPlayback = Self.load(Keys.gaplessPlayback, default: true)
        animatedPlayerBackground = Self.load(Keys.animatedPlayerBackground, default: true)
        rotateArtwork = Self.load(Keys.rotateArtwork, default: true)
        lyricsLineChangeAdjustMs = Self.load(Keys.lyricsLineChangeAdjustMs, default: 0.0)
        lyricsAutoHideControls = Self.load(Keys.lyricsAutoHideControls, default: false)
        showMostReplayedCurve = Self.load(Keys.showMostReplayedCurve, default: true)
        lyricsHideStatusBar = Self.load(Keys.lyricsHideStatusBar, default: true)
        lyricsTranslationEngine = Self.loadEnum(Keys.lyricsTranslationEngine, default: LyricsTranslationEngine.apple)
        preloadNextSong = Self.load(Keys.preloadNextSong, default: true)
        mixWithOtherAudio = Self.load(Keys.mixWithOtherAudio, default: false)
        openRouterModel = Self.load(Keys.openRouterModel, default: AILyricsTranslator.defaultModel)
        openRouterPrompt = Self.load(Keys.openRouterPrompt, default: "")
        lyricsAutoHideButtons = Self.load(Keys.lyricsAutoHideButtons, default: true)
        playerBackgroundBrightness = Self.load(Keys.playerBackgroundBrightness, default: 1.0)
        showAudioDetails = Self.load(Keys.showAudioDetails, default: false)
        crossfadeSeconds = Self.load(Keys.crossfadeSeconds, default: 0.0)
        crossfadeStyle = Self.loadEnum(Keys.crossfadeStyle, default: .smooth)
        lockScreenButtons = Self.loadEnum(Keys.lockScreenButtons, default: .tracks)
        lockScreenLike = Self.load(Keys.lockScreenLike, default: true)
        sleepFadeSeconds = Self.load(Keys.sleepFadeSeconds, default: 30.0)
        smartDownloadsEnabled = Self.load(Keys.smartDownloadsEnabled, default: false)
        aiSyncModel = Self.loadEnum(Keys.aiSyncModel, default: AISyncModel.fast)
        aiCalibrationMode = Self.loadEnum(Keys.aiCalibrationMode, default: AICalibrationMode.ask)
        smartDownloadsLimitGB = Self.load(Keys.smartDownloadsLimitGB, default: 2.0)
        lyricsTranslationMode = Self.loadEnum(Keys.lyricsTranslationMode, default: LyricsTranslationMode.onRequest)
        removeDeletedPlaylistSongs = Self.load(Keys.removeDeletedPlaylistSongs, default: false)
        lyricsAnimationStyle = Self.loadEnum(Keys.lyricsAnimationStyle, default: LyricsAnimationStyle.karaoke)
        lyricsWordStyle = Self.loadEnum(Keys.lyricsWordStyle, default: LyricsWordStyle.fill)
        playerLayoutStyle = Self.loadEnum(Keys.playerLayoutStyle, default: PlayerLayoutStyle.largeCover)
        glassStrength = Self.load(Keys.glassStrength, default: 1.0)
        glassStyle = Self.loadEnum(Keys.glassStyle, default: ResonaGlassStyle.frosted)
        showLyricsTranslation = Self.load(Keys.showLyricsTranslation, default: true)
        autoplaySimilar = Self.load(Keys.autoplaySimilar, default: true)
        playerBassPulse = Self.load(Keys.playerBassPulse, default: false)
        playPauseFadeMs = Self.load(Keys.playPauseFadeMs, default: 200)
        playerSwipeAnywhere = Self.load(Keys.playerSwipeAnywhere, default: true)
        holdNextFastForward = Self.load(Keys.holdNextFastForward, default: true)
        radioNoRepeat = Self.load(Keys.radioNoRepeat, default: true)
        radioNoRepeatHours = Self.load(Keys.radioNoRepeatHours, default: RadioNoRepeat.defaultHours)
        radioNoRepeatSongs = Self.load(Keys.radioNoRepeatSongs, default: RadioNoRepeat.defaultSongs)
        persistQueue = Self.load(Keys.persistQueue, default: false)
        lastRadioStyle = Self.loadEnum(Keys.lastRadioStyle, default: .similar)
        lastRadioLimit = Self.load(Keys.lastRadioLimit, default: 25)
        lastRadioAllowExplicit = Self.load(Keys.lastRadioAllowExplicit, default: true)
        playerVolume = Self.load(Keys.playerVolume, default: 1)
        volumeBoostDb = Self.load(Keys.volumeBoostDb, default: 0.0)
        artworkSwipeNavigation = Self.load(Keys.artworkSwipeNavigation, default: true)
        hideExplicit = Self.load(Keys.hideExplicit, default: false)
        showQuickPicks = Self.load(Keys.showQuickPicks, default: true)
        showDjMixes = Self.load(Keys.showDjMixes, default: true)
        topListsLength = Self.load(Keys.topListsLength, default: 8)
        contentCountry = Self.loadString(Keys.contentCountry, default: "US")
        disabledLyricsProviders = Set(d.stringArray(forKey: Keys.disabledLyricsProviders) ?? [])
        trackSearchHistory = Self.load(Keys.trackSearchHistory, default: true)
        trackPlayHistory = Self.load(Keys.trackPlayHistory, default: true)
        downloadQuality = Self.loadEnum(Keys.downloadQuality, default: .auto)
        wifiOnlyDownloads = Self.load(Keys.wifiOnlyDownloads, default: false)
        autoDownloadOnLike = Self.load(Keys.autoDownloadOnLike, default: false)
        autoDownloadNewEpisodes = Self.load(Keys.autoDownloadNewEpisodes, default: false)
        syncArtists = Self.load(Keys.syncArtists, default: true)
        syncPlaylists = Self.load(Keys.syncPlaylists, default: true)
        syncAlbums = Self.load(Keys.syncAlbums, default: true)
        syncPodcasts = Self.load(Keys.syncPodcasts, default: true)
        syncSongs = Self.load(Keys.syncSongs, default: true)
        canvasEnabled = Self.load(Keys.canvasEnabled, default: false)
        canvasOverCellular = Self.load(Keys.canvasOverCellular, default: false)
    }
}

// MARK: - Environment Key

private struct SettingsStoreKey: EnvironmentKey {
    static let defaultValue: SettingsStore = .shared
}

extension EnvironmentValues {
    var settingsStore: SettingsStore {
        get { self[SettingsStoreKey.self] }
        set { self[SettingsStoreKey.self] = newValue }
    }
}

/// Lock screen / Control Center buttons (round 13).
enum LockScreenButtons: String, CaseIterable, Identifiable, SettingsOption {
    case tracks
    case skip

    var id: String { rawValue }

    var displayName: String {
        switch self {
        case .tracks: return String(localized: "Previous / next song")
        case .skip: return String(localized: "15 s back / forward")
        }
    }
}
