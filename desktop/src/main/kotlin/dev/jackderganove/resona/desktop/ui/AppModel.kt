package dev.jackderganove.resona.desktop.ui

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import dev.jackderganove.resona.desktop.Strings
import dev.jackderganove.resona.desktop.data.Database
import dev.jackderganove.resona.desktop.data.HistoryEntry
import dev.jackderganove.resona.desktop.data.Playlist
import dev.jackderganove.resona.desktop.data.Track
import dev.jackderganove.resona.desktop.player.PlayerController
import dev.jackderganove.resona.desktop.player.YouTubeTracks
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.history.HistoryMixes
import java.time.LocalDate
import java.time.LocalDateTime

sealed interface Screen {
    data object Home : Screen

    data object Search : Screen

    data object Library : Screen

    data object History : Screen

    data class Mix(val kind: HistoryMixes.Kind) : Screen

    data class PlaylistScreen(val id: String) : Screen

    data object Liked : Screen

    data object Settings : Screen

    /** Full player: cover, background, lyrics, mix tracklist. */
    data object NowPlaying : Screen

    data object LyricsEditor : Screen

    data object Downloads : Screen

    data object Import : Screen
}

data class MixUi(val mix: HistoryMixes.Mix, val tracks: List<Track>)

/** UI state of the desktop window. Lives on the Swing main thread. */
class AppModel(
    val db: Database,
    val player: PlayerController,
    val strings: Strings,
    private val scope: CoroutineScope,
    val settings: dev.jackderganove.resona.desktop.data.Settings,
    /** Whether the desktop offers a system tray (AWT SystemTray). */
    val traySupported: Boolean = false,
) {
    /** Song title for logs shown in the UI (falls back to the id). */
    fun songTitle(id: String): String = runCatching { db.songTitle(id) }.getOrNull() ?: id

    var windowVisible by mutableStateOf(true)
    var mprisActive by mutableStateOf(false)
    var syncHub: dev.jackderganove.resona.desktop.sync.SyncHub? = null
    var miniPlayer by mutableStateOf(false)
    var closeToTray by mutableStateOf(settings.closeToTray && traySupported)
        private set
    var miniOnTop by mutableStateOf(settings.miniPlayerOnTop)
        private set

    fun changeCloseToTray(v: Boolean) {
        closeToTray = v && traySupported
        settings.closeToTray = v
    }

    fun changeMiniOnTop(v: Boolean) {
        miniOnTop = v
        settings.miniPlayerOnTop = v
    }

    /** Brings the main window back (tray, MPRIS Raise, second start). */
    var raiseRequest by mutableStateOf(0)

    fun raise() {
        windowVisible = true
        raiseRequest++
    }

    var screen: Screen by mutableStateOf(Screen.Home)

    /** Ctrl+F: bumped so the search field takes the focus (also when Search is already open). */
    var searchFocusRequest by mutableStateOf(0)
    private val backStack = ArrayDeque<Screen>()

    var query by mutableStateOf("")
    var suggestions by mutableStateOf<List<String>>(emptyList())
    var results by mutableStateOf<List<Track>>(emptyList())
    var searching by mutableStateOf(false)
    var searchFailed by mutableStateOf(false)
    var searched by mutableStateOf(false)

    var mixes by mutableStateOf<List<MixUi>>(emptyList())
    var recent by mutableStateOf<List<HistoryEntry>>(emptyList())
    var liked by mutableStateOf<List<Track>>(emptyList())
    var playlists by mutableStateOf<List<Playlist>>(emptyList())
    var openPlaylist by mutableStateOf<List<Track>>(emptyList())
    var showQueue by mutableStateOf(false)
    var snackbar by mutableStateOf<String?>(null)

    private var suggestJob: Job? = null
    private var searchJob: Job? = null

    // ---- lyrics ----

    val lyricsService = dev.jackderganove.resona.desktop.lyrics.LyricsService(settings)
    var lyrics by mutableStateOf<dev.jackderganove.resona.desktop.lyrics.Lyrics?>(null)
    var lyricsLoading by mutableStateOf(false)
    private var lyricsFor: String? = null
    private var lyricsJob: Job? = null
    var translate by mutableStateOf(settings.bool("lyrics.translate", false))
        private set
    var translation by mutableStateOf<List<String>?>(null)
    var lyricsStyle by mutableStateOf(settings.string("lyrics.style") ?: "fill")
        private set
    var depthBlur by mutableStateOf(settings.bool("lyrics.depth", true))
        private set
    var lyricsSize by mutableStateOf(settings.int("lyrics.size", 30))
        private set
    var miniLyrics by mutableStateOf(false)

    fun changeLyricsStyle(v: String) {
        lyricsStyle = v
        settings.setString("lyrics.style", v)
    }

    fun changeDepthBlur(v: Boolean) {
        depthBlur = v
        settings.setBool("lyrics.depth", v)
    }

    fun changeLyricsSize(v: Int) {
        lyricsSize = v.coerceIn(18, 48)
        settings.setInt("lyrics.size", lyricsSize)
    }

    fun changeTranslate(v: Boolean) {
        translate = v
        settings.setBool("lyrics.translate", v)
        if (v) loadTranslation() else translation = null
    }

    fun loadLyrics(t: Track?, refresh: Boolean = false) {
        lyricsJob?.cancel()
        if (t == null) {
            lyrics = null
            lyricsFor = null
            return
        }
        if (!refresh && lyricsFor == t.id) return
        lyricsFor = t.id
        lyrics = null
        translation = null
        // Long mixes (Mixcloud, SoundCloud sets) have no lyrics, like on Android.
        if (t.source == "mixcloud" || (t.durationMs ?: 0) > 20 * 60_000L) return
        lyricsLoading = true
        lyricsJob =
            scope.launch {
                val l = runCatching { lyricsService.load(t, refresh) }.getOrNull()
                if (lyricsFor != t.id) return@launch
                lyrics = l
                lyricsLoading = false
                if (translate) loadTranslation()
            }
    }

    fun setLyrics(t: Track, l: dev.jackderganove.resona.desktop.lyrics.Lyrics, own: Boolean) {
        if (own) lyricsService.saveOwn(t.id, l.raw) else lyricsService.choose(t, l)
        if (lyricsFor == t.id || player.state.value.queue.current?.id == t.id) {
            lyricsFor = t.id
            lyrics = l
            translation = null
            if (translate) loadTranslation()
        }
    }

    private fun loadTranslation() {
        val l = lyrics ?: return
        if (l.lines.any { it.translation != null }) {
            translation = l.lines.map { it.translation.orEmpty() }
            return
        }
        val target = strings.locale.language.ifBlank { "de" }
        scope.launch {
            val tr = withContext(Dispatchers.IO) { dev.jackderganove.resona.desktop.lyrics.Translator.translate(l.lines.map { it.text }, target) }
            if (lyrics === l) translation = tr
        }
    }

    // ---- files ----

    val downloads = dev.jackderganove.resona.desktop.data.Downloads(db)
    val stick = dev.jackderganove.resona.desktop.data.Ps5Stick(db, downloads)
    val importer = dev.jackderganove.resona.desktop.data.HistoryImporter(db)

    fun download(tracks: List<Track>) {
        val ok = tracks.filter(downloads::canDownload)
        if (ok.isEmpty()) {
            snackbar = strings.t("Mixcloud-Mixe können nicht heruntergeladen werden.", "Mixcloud mixes cannot be downloaded.")
            return
        }
        snackbar = strings.t("Download gestartet (${ok.size})", "Download started (${ok.size})")
        scope.launch {
            var failed = 0
            for (t in ok) if (!downloads.download(t)) failed++
            if (failed > 0) snackbar = strings.t("$failed Download(s) fehlgeschlagen (yt-dlp installiert?)", "$failed download(s) failed (is yt-dlp installed?)")
        }
    }

    // ---- look ----

    /** Use Caelestia/Matugen colours (SystemColors) instead of the Resona palette. */
    var systemColors by mutableStateOf(settings.bool("systemColors", false))
        private set

    fun changeSystemColors(v: Boolean) {
        systemColors = v
        settings.setBool("systemColors", v)
    }

    /** A text field has focus: plain keys (Space, arrows) belong to it, not to the player. */
    var textFocused by mutableStateOf(false)

    /** Glass look: transparent window background so the Hyprland blur shines through. */
    val glass: Boolean = settings.bool("glass", false)

    var glassSetting by mutableStateOf(glass)
        private set

    fun changeGlass(v: Boolean) {
        glassSetting = v
        settings.setBool("glass", v)
    }

    var eqSameForAll by mutableStateOf(false)
        private set

    fun changeEqSameForAll(v: Boolean) {
        eqSameForAll = v
        player.setEqSameForAll(v)
    }

    // ---- other sources ----

    var sourceResults by mutableStateOf<Map<String, List<Track>>>(emptyMap())
    var searchTab by mutableStateOf("all")

    /** Track for the "insert at position" dialog. */
    var insertTarget by mutableStateOf<Track?>(null)

    fun searchSources(text: String) {
        sourceResults = emptyMap()
        if (!settings.bool("sources.enabled", true)) return
        for (src in listOf(moe.rukamori.archivetune.sources.SourceId.SOUNDCLOUD, moe.rukamori.archivetune.sources.SourceId.MIXCLOUD)) {
            scope.launch {
                val r = withContext(Dispatchers.IO) { dev.jackderganove.resona.desktop.player.SourceTracks.search(src, text) }.getOrDefault(emptyList())
                if (query == text) sourceResults = sourceResults + (src.key to r)
            }
        }
    }

    init {
        player.localPath = downloads::localPath
        player.onHistoryChanged = { refreshHome() }
        player.onTrackChanged = { t -> scope.launch { loadLyrics(t) } }
        refreshHome()
        refreshLibrary()
    }

    fun navigate(to: Screen) {
        if (to == screen) return
        backStack.addLast(screen)
        if (backStack.size > 30) backStack.removeFirst()
        screen = to
        onEnter(to)
    }

    /** Top-level destinations reset the back stack. */
    fun select(to: Screen) {
        backStack.clear()
        screen = to
        onEnter(to)
    }

    fun back(): Boolean {
        val prev = backStack.removeLastOrNull() ?: return false
        screen = prev
        onEnter(prev)
        return true
    }

    val canGoBack: Boolean get() = backStack.isNotEmpty()

    private fun onEnter(s: Screen) {
        when (s) {
            Screen.Home, Screen.History -> refreshHome()
            Screen.Library, Screen.Liked -> refreshLibrary()
            is Screen.PlaylistScreen -> scope.launch { openPlaylist = withContext(Dispatchers.IO) { db.playlistTracks(s.id) } }
            else -> Unit
        }
    }

    fun onQueryChange(q: String) {
        query = q
        suggestJob?.cancel()
        if (q.isBlank()) {
            suggestions = emptyList()
            return
        }
        suggestJob =
            scope.launch {
                delay(250)
                suggestions = withContext(Dispatchers.IO) { runCatching { YouTubeTracks.suggestions(q) }.getOrDefault(emptyList()) }.take(6)
            }
    }

    fun search(q: String = query) {
        val text = q.trim()
        if (text.isEmpty()) return
        query = text
        suggestions = emptyList()
        suggestJob?.cancel()
        searchJob?.cancel()
        searching = true
        searchFailed = false
        searchJob =
            scope.launch {
                val r = withContext(Dispatchers.IO) { YouTubeTracks.searchSongs(text) }
                results = r.getOrDefault(emptyList())
                searchFailed = r.isFailure
                searchSources(text)
                searching = false
                searched = true
            }
    }

    fun refreshHome() {
        scope.launch {
            val (m, h) =
                withContext(Dispatchers.IO) {
                    val plays = db.historyPlays()
                    val computed = HistoryMixes.compute(plays, LocalDateTime.now())
                    val ui = computed.map { mix -> MixUi(mix, db.songs(mix.songIds)) }.filter { it.tracks.size >= HistoryMixes.MIN_SONGS }
                    ui to db.recentHistory(200)
                }
            mixes = m
            recent = h
        }
    }

    fun refreshLibrary() {
        scope.launch {
            val (l, p) = withContext(Dispatchers.IO) { db.likedSongs() to db.playlists() }
            liked = l
            playlists = p
        }
    }

    fun saveMix(mix: MixUi) {
        val name = strings.mixPlaylistName(mix.mix, LocalDate.now())
        scope.launch {
            withContext(Dispatchers.IO) { db.createPlaylist(name, mix.tracks) }
            snackbar = strings.saved(name)
            refreshLibrary()
        }
    }

    fun addToPlaylist(id: String, track: Track) {
        scope.launch {
            withContext(Dispatchers.IO) { db.addToPlaylist(id, track) }
            snackbar = strings.saved(playlists.firstOrNull { it.id == id }?.name.orEmpty())
            refreshLibrary()
        }
    }

    fun newPlaylistWith(track: Track) {
        val name = track.title
        scope.launch {
            withContext(Dispatchers.IO) { db.createPlaylist(name, listOf(track)) }
            snackbar = strings.saved(name)
            refreshLibrary()
        }
    }

    fun removeFromPlaylist(id: String, track: Track) {
        scope.launch {
            withContext(Dispatchers.IO) { db.removeFromPlaylist(id, track.id) }
            refreshLibrary()
            if (screen == Screen.PlaylistScreen(id)) openPlaylist = withContext(Dispatchers.IO) { db.playlistTracks(id) }
        }
    }

    fun deletePlaylist(id: String) {
        scope.launch {
            withContext(Dispatchers.IO) { db.deletePlaylist(id) }
            refreshLibrary()
            if (screen == Screen.PlaylistScreen(id)) back() || run { select(Screen.Library); true }
        }
    }

    fun toggleHistory() {
        player.historyEnabled = !player.historyEnabled
        historyEnabled = player.historyEnabled
    }

    var historyEnabled by mutableStateOf(player.historyEnabled)

    // ---- appearance / app ----

    var appIcon by mutableStateOf(settings.appIcon)
        private set

    fun changeAppIcon(id: String) {
        appIcon = id
        settings.appIcon = id
        scope.launch(Dispatchers.IO) { runCatching { dev.jackderganove.resona.desktop.system.AppIcons.applyUserIcon(id) } }
    }

    var scaleSetting by mutableStateOf(settings.scale)
        private set

    fun changeScale(v: String) {
        scaleSetting = v
        settings.scale = v
    }

    var updateCheck by mutableStateOf(settings.updateCheck)
        private set
    var update by mutableStateOf<dev.jackderganove.resona.desktop.system.UpdateCheck.Update?>(null)

    fun changeUpdateCheck(v: Boolean) {
        updateCheck = v
        settings.updateCheck = v
        if (v) checkForUpdate() else update = null
    }

    /** Once per start (and when switched on). Never installs anything. */
    fun checkForUpdate() {
        if (!settings.updateCheck || System.getenv("RESONA_NO_UPDATE_CHECK") != null) return
        scope.launch {
            val u = withContext(Dispatchers.IO) { runCatching { dev.jackderganove.resona.desktop.system.UpdateCheck.check(dev.jackderganove.resona.desktop.BuildInfo.VERSION) }.getOrNull() }
            update = u?.takeIf { it.version != settings.dismissedUpdate }
        }
    }

    fun dismissUpdate() {
        update?.let { settings.dismissedUpdate = it.version }
        update = null
    }
}
