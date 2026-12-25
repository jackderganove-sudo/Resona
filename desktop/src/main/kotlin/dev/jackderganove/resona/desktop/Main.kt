package dev.jackderganove.resona.desktop

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Lyrics
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationRail
import androidx.compose.material3.NavigationRailItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.SnackbarHost
import androidx.compose.material3.SnackbarHostState
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.isMetaPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Tray
import androidx.compose.foundation.window.WindowDraggableArea
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.WindowPlacement
import androidx.compose.ui.window.WindowPosition
import androidx.compose.ui.window.application
import androidx.compose.ui.window.isTraySupported
import androidx.compose.ui.window.rememberWindowState
import dev.jackderganove.resona.desktop.data.Database
import dev.jackderganove.resona.desktop.data.Paths
import dev.jackderganove.resona.desktop.data.Settings
import dev.jackderganove.resona.desktop.player.PlayerController
import dev.jackderganove.resona.desktop.player.UriTracks
import dev.jackderganove.resona.desktop.sync.SyncHub
import dev.jackderganove.resona.desktop.system.MacMedia
import dev.jackderganove.resona.desktop.system.Mpris
import dev.jackderganove.resona.desktop.system.MprisTarget
import dev.jackderganove.resona.desktop.system.Platform
import dev.jackderganove.resona.desktop.ui.AppModel
import dev.jackderganove.resona.desktop.ui.CurrentScreen
import dev.jackderganove.resona.desktop.ui.MiniPlayer
import dev.jackderganove.resona.desktop.ui.PlayerBar
import dev.jackderganove.resona.desktop.ui.QueuePanel
import dev.jackderganove.resona.desktop.ui.ResonaTheme
import dev.jackderganove.resona.desktop.ui.Screen
import dev.jackderganove.resona.desktop.ui.UpdateBanner
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.YouTubeLocale
import java.net.InetAddress
import java.util.Locale
import javax.swing.SwingUtilities
import kotlin.system.exitProcess

/** Bridges MPRIS (D-Bus threads; macOS: remote commands) to the UI thread. Filled once the window exists. */
private class MprisBridge : MprisTarget {
    @Volatile var model: AppModel? = null

    @Volatile var quitApp: () -> Unit = {}

    private fun ui(f: (AppModel) -> Unit) {
        val m = model ?: return
        SwingUtilities.invokeLater { f(m) }
    }

    override fun snapshot(): MprisTarget.Snapshot {
        val st = model?.player?.state?.value ?: return MprisTarget.Snapshot(null, false, 0.0, 0.0, 70, false, false)
        return MprisTarget.Snapshot(st.queue.current, st.playing, st.positionS, st.durationS, st.volume, st.queue.hasNext, st.queue.hasPrevious, st.buffering)
    }

    override fun play() = ui { it.player.setPlaying(true) }

    override fun pause() = ui { it.player.setPlaying(false) }

    override fun playPause() = ui { it.player.togglePlay() }

    override fun stop() = ui { it.player.stop() }

    override fun next() = ui { it.player.next() }

    override fun previous() = ui { it.player.previous() }

    override fun seekTo(seconds: Double) = ui { it.player.seek(seconds) }

    override fun setVolume(volume: Int) = ui { it.player.setVolume(volume) }

    override fun raise() = ui { it.raise() }

    override fun quit() = SwingUtilities.invokeLater { quitApp() }

    override fun openUri(uri: String) = ui { m -> UriTracks.fromArgument(uri)?.let { m.player.play(listOf(it)); m.raise() } }
}

/** X11 WM_CLASS "resona" (default would be the main class name), matches StartupWMClass in resona.desktop. */
private fun setWmClass() {
    runCatching {
        val tk = java.awt.Toolkit.getDefaultToolkit()
        val f = tk.javaClass.getDeclaredField("awtAppClassName")
        f.isAccessible = true
        f.set(tk, "resona")
    }
}

fun main(args: Array<String>) {
    // Dark title bar: Resona only has a dark theme.
    if (Platform.isMac) System.setProperty("apple.awt.application.appearance", "NSAppearanceNameDarkAqua")
    // HiDPI must be decided before AWT starts (see DisplayScale).
    val earlySettings = Settings()
    dev.jackderganove.resona.desktop.system.DisplayScale.apply(
        dev.jackderganove.resona.desktop.system.DisplayScale.detect(earlySettings.scale),
    )
    if (!Platform.isMac) setWmClass()
    // Same as the Android build (GATEKEEPER_ENABLED = false): the upstream remote check is off,
    // otherwise every InnerTube request fails with "Connection blocked by ArchiveTune Remote".
    moe.rukamori.archivetune.innertube.NetworkGatekeeperControl.allowConnections()
    val bridge = MprisBridge()
    // Single instance: if another Resona owns the MPRIS name, it was raised; hand over
    // links/files from the command line (MPRIS OpenUri) and stop here.
    // macOS has no session bus and starts an app only once by itself.
    val mprisStart = if (Platform.isMac) null else Mpris.start(bridge)
    val macMedia = if (Platform.isMac) MacMedia.start(bridge) else null
    if (mprisStart is Mpris.Companion.StartResult.AlreadyRunning) {
        args.firstOrNull()?.let { Mpris.openUriInRunning(it) }
        exitProcess(0)
    }
    val mpris = (mprisStart as? Mpris.Companion.StartResult.Started)?.mpris
    if (mprisStart is Mpris.Companion.StartResult.Unavailable) System.err.println("Resona: MPRIS unavailable: ${mprisStart.error}")

    val locale = Locale.getDefault()
    YouTube.locale = YouTubeLocale(gl = locale.country.ifBlank { "DE" }, hl = locale.language.ifBlank { "de" })
    val db = Database(Paths.database)
    val settings = earlySettings
    val device = runCatching { InetAddress.getLocalHost().hostName }.getOrDefault("desktop")
    application {
        val scope = rememberCoroutineScope()
        val strings = remember { Strings(locale) }
        val tray = remember { isTraySupported }
        val player = remember { PlayerController(db, scope, "desktop:$device", settings, dev.jackderganove.resona.desktop.audio.EqStore()) }
        val model = remember { AppModel(db, player, strings, scope, settings, tray).also { it.mprisActive = mpris != null || macMedia != null } }
        val hub =
            remember {
                SyncHub(db) { SwingUtilities.invokeLater { model.refreshHome(); model.refreshLibrary() } }.also {
                    it.startIfEnabled()
                    model.syncHub = it
                }
            }
        val quit = {
            hub.close()
            player.shutdown()
            mpris?.close()
            macMedia?.close()
            // The database stays open until the process ends: background work (home refresh,
            // lyrics, downloads) may still read it while the windows close. Commits are durable.
            exitApplication()
        }
        remember {
            bridge.model = model
            bridge.quitApp = quit
            player.onSeeked = {
                mpris?.seeked(it)
                macMedia?.update()
            }
            if (Platform.isMac) {
                val desktop = java.awt.Desktop.getDesktop()
                // ⌘Q and shutdown: save the running play first, like the Quit menu item.
                desktop.setQuitHandler { _, response ->
                    quit()
                    response.performQuit()
                }
                // Click on the Dock icon while the window is hidden ("keep playing when closed").
                desktop.addAppEventListener(java.awt.desktop.AppReopenedListener { model.raise() })
                if (model.appIcon != dev.jackderganove.resona.desktop.system.AppIcons.DEFAULT) dev.jackderganove.resona.desktop.system.AppIcons.applyDockIcon(model.appIcon)
            }
            args.mapNotNull(UriTracks::fromArgument).takeIf { it.isNotEmpty() }?.let { player.play(it) }
        }
        // MPRIS PropertiesChanged on every relevant change (not on each position tick).
        LaunchedEffect(Unit) {
            player.state
                .map { listOf(it.queue.current?.id, it.playing, it.volume, it.queue.hasNext, it.durationS > 0, it.buffering) }
                .distinctUntilChanged()
                .collect {
                    mpris?.update()
                    macMedia?.update()
                }
        }

        val appIcon = rememberAppIcon(model.appIcon)
        val scheme = remember(model.systemColors) { if (model.systemColors) dev.jackderganove.resona.desktop.ui.SystemColors.load() ?: dev.jackderganove.resona.desktop.ui.ResonaDark else dev.jackderganove.resona.desktop.ui.ResonaDark }
        val windowState = rememberWindowState(size = DpSize(1180.dp, 780.dp))
        if (tray) {
            val st by player.state.collectAsState()
            Tray(
                icon = appIcon,
                tooltip = st.queue.current?.let { "${it.title} – ${it.artists}" } ?: "Resona",
                onAction = { model.raise() },
                menu = {
                    Item(strings.playPause, onClick = player::togglePlay)
                    Item(strings.next, onClick = player::next)
                    Item(strings.previous, onClick = player::previous)
                    Separator()
                    Item(strings.miniPlayer, onClick = { model.miniPlayer = !model.miniPlayer })
                    Item(strings.showWindow, onClick = { model.raise() })
                    Separator()
                    Item(strings.quit, onClick = quit)
                },
            )
        }

        Window(
            onCloseRequest = { if (model.closeToTray) model.windowVisible = false else quit() },
            visible = model.windowVisible,
            title = "Resona",
            icon = appIcon,
            state = windowState,
            undecorated = model.glass,
            transparent = model.glass,
            onPreviewKeyEvent = { e -> handleKey(model, e) },
        ) {
            window.minimumSize = java.awt.Dimension(820, 560)
            LaunchedEffect(Unit) {
                snapshotFlow { model.raiseRequest }.collect {
                    if (it > 0) {
                        if (windowState.isMinimized) windowState.isMinimized = false
                        if (windowState.placement == WindowPlacement.Fullscreen) windowState.placement = WindowPlacement.Floating
                        window.toFront()
                        window.requestFocus()
                    }
                }
            }
            ResonaTheme(scheme, model.glass) { App(model) }
        }

        // Mini lyrics: small, always on top, movable, transparent (instead of a floating bar).
        if (model.miniLyrics) {
            // A dialog, not a normal window: tiling WMs (Hyprland) float dialogs instead of tiling them.
            val lyricsState = androidx.compose.ui.window.rememberDialogState(size = DpSize(620.dp, 120.dp), position = WindowPosition(Alignment.BottomCenter))
            androidx.compose.ui.window.DialogWindow(
                onCloseRequest = { model.miniLyrics = false },
                title = "Resona – Lyrics",
                icon = appIcon,
                state = lyricsState,
                alwaysOnTop = true,
                undecorated = true,
                transparent = true,
                resizable = true,
                focusable = false,
            ) {
                ResonaTheme(scheme) {
                    WindowDraggableArea {
                        androidx.compose.foundation.layout.Box(
                            Modifier.fillMaxSize().background(androidx.compose.ui.graphics.Color(0xB0101018), androidx.compose.foundation.shape.RoundedCornerShape(16.dp)),
                            contentAlignment = Alignment.Center,
                        ) {
                            dev.jackderganove.resona.desktop.ui.MiniLyricsLines(model, androidx.compose.ui.graphics.Color.White)
                            androidx.compose.material3.IconButton(onClick = { model.miniLyrics = false }, modifier = Modifier.align(Alignment.TopEnd).size(28.dp)) {
                                Icon(androidx.compose.material.icons.Icons.Filled.Close, null, tint = androidx.compose.ui.graphics.Color.White.copy(alpha = 0.6f), modifier = Modifier.size(14.dp))
                            }
                        }
                    }
                }
            }
        }

        if (model.miniPlayer) {
            val miniState = androidx.compose.ui.window.rememberDialogState(size = DpSize(380.dp, 120.dp), position = WindowPosition(Alignment.BottomEnd))
            androidx.compose.ui.window.DialogWindow(
                onCloseRequest = { model.miniPlayer = false },
                title = "Resona – " + strings.miniPlayer,
                icon = appIcon,
                state = miniState,
                alwaysOnTop = model.miniOnTop,
                resizable = false,
            ) {
                ResonaTheme(scheme) { MiniPlayer(model) }
            }
        }
    }
}

@Composable
private fun rememberAppIcon(id: String): androidx.compose.ui.graphics.painter.Painter =
    remember(id) {
        val svg = dev.jackderganove.resona.desktop.system.AppIcons.svg(id) ?: dev.jackderganove.resona.desktop.system.AppIcons.svg(dev.jackderganove.resona.desktop.system.AppIcons.DEFAULT)
        val png = svg?.let { dev.jackderganove.resona.desktop.system.AppIcons.renderPng(it, 256) }
        if (png != null) {
            androidx.compose.ui.graphics.painter.BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(png).toComposeImageBitmap())
        } else {
            androidx.compose.ui.graphics.painter.BitmapPainter(org.jetbrains.skia.Image.makeFromEncoded(Thread.currentThread().contextClassLoader.getResourceAsStream("resona.png")!!.readBytes()).toComposeImageBitmap())
        }
    }

@Composable
fun App(model: AppModel) {
    val s = model.strings
    val st by model.player.state.collectAsState()
    val snackbar = remember { SnackbarHostState() }
    LaunchedEffect(model.snackbar) {
        model.snackbar?.let {
            snackbar.showSnackbar(it)
            model.snackbar = null
        }
    }
    LaunchedEffect(st.error) {
        st.error?.let {
            snackbar.showSnackbar(s.error(it))
            if (it != PlayerController.PlayerError.MPV_MISSING) model.player.clearError()
        }
    }
    LaunchedEffect(Unit) { model.checkForUpdate() }
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, topBar = { UpdateBanner(model) }, bottomBar = { PlayerBar(model) }) { pad ->
        Surface(Modifier.fillMaxSize().padding(pad), color = MaterialTheme.colorScheme.background) {
            Row(Modifier.fillMaxSize()) {
                NavigationRail(containerColor = MaterialTheme.colorScheme.surfaceContainer, modifier = Modifier.fillMaxHeight()) {
                    if (model.canGoBack) {
                        IconButton(onClick = { model.back() }) { Icon(Icons.AutoMirrored.Filled.ArrowBack, null) }
                    }
                    val top = model.screen
                    RailItem(s.home, Icons.Filled.Home, top == Screen.Home) { model.select(Screen.Home) }
                    RailItem(s.search, Icons.Filled.Search, top == Screen.Search) { model.select(Screen.Search) }
                    RailItem(s.library, Icons.Filled.LibraryMusic, top == Screen.Library) { model.select(Screen.Library) }
                    RailItem(s.history, Icons.Filled.History, top == Screen.History) { model.select(Screen.History) }
                    RailItem(s.t("Player", "Player"), androidx.compose.material.icons.Icons.Filled.Lyrics, top == Screen.NowPlaying) { model.select(Screen.NowPlaying) }
                    RailItem("Downloads", androidx.compose.material.icons.Icons.Filled.Download, top == Screen.Downloads) { model.select(Screen.Downloads) }
                    RailItem(s.settings, Icons.Filled.Settings, top == Screen.Settings) { model.select(Screen.Settings) }
                }
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopStart) { CurrentScreen(model) }
                if (model.showQueue) QueuePanel(model)
            }
        }
    }
    dev.jackderganove.resona.desktop.ui.AutoEqSuggestionCardHost(model)
    dev.jackderganove.resona.desktop.ui.InsertAtDialog(model)
}

/**
 * Keyboard: Space play/pause (not while typing), ←/→ seek 5 s, Ctrl+←/→ previous/next,
 * ↑/↓ volume, Ctrl+F search, Ctrl+L lyrics (player view), Ctrl+D drop, Esc back.
 * On macOS ⌘ works like Ctrl. Media keys come through MPRIS / macOS remote commands.
 */
private fun handleKey(model: AppModel, e: androidx.compose.ui.input.key.KeyEvent): Boolean {
    if (e.type != KeyEventType.KeyDown) return false
    val p = model.player
    val typing = model.textFocused
    if (e.isCtrlPressed || (Platform.isMac && e.isMetaPressed)) {
        when (e.key) {
            Key.Spacebar -> p.togglePlay()
            Key.DirectionRight -> p.next()
            Key.DirectionLeft -> p.previous()
            Key.F -> {
                model.select(Screen.Search)
                model.searchFocusRequest++
            }
            Key.L -> if (model.screen == Screen.NowPlaying) model.back() else model.navigate(Screen.NowPlaying)
            Key.D -> p.jumpToDrop()
            Key.M -> model.miniLyrics = !model.miniLyrics
            else -> return false
        }
        return true
    }
    if (typing) return false
    when (e.key) {
        Key.Spacebar, Key.MediaPlayPause -> p.togglePlay()
        Key.DirectionRight -> p.seekBy(5.0)
        Key.DirectionLeft -> p.seekBy(-5.0)
        Key.DirectionUp -> p.setVolume(p.state.value.volume + 5)
        Key.DirectionDown -> p.setVolume(p.state.value.volume - 5)
        Key.MediaNext -> p.next()
        Key.MediaPrevious -> p.previous()
        Key.Escape -> return model.back()
        else -> return false
    }
    return true
}

@Composable
private fun RailItem(label: String, icon: ImageVector, selected: Boolean, onClick: () -> Unit) {
    NavigationRailItem(selected = selected, onClick = onClick, icon = { Icon(icon, label) }, label = { Text(label) })
}
