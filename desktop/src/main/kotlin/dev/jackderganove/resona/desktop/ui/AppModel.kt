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

    init {
        player.onHistoryChanged = { refreshHome() }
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
