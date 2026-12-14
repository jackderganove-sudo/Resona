package dev.jackderganove.resona.desktop

import androidx.compose.foundation.layout.Box

import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.History
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.LibraryMusic
import androidx.compose.material.icons.filled.Search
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
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.isCtrlPressed
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.DpSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import androidx.compose.ui.window.rememberWindowState
import dev.jackderganove.resona.desktop.data.Database
import dev.jackderganove.resona.desktop.data.Paths
import dev.jackderganove.resona.desktop.player.PlayerController
import dev.jackderganove.resona.desktop.ui.AppModel
import dev.jackderganove.resona.desktop.ui.CurrentScreen
import dev.jackderganove.resona.desktop.ui.PlayerBar
import dev.jackderganove.resona.desktop.ui.QueuePanel
import dev.jackderganove.resona.desktop.ui.ResonaTheme
import dev.jackderganove.resona.desktop.ui.Screen
import moe.rukamori.archivetune.innertube.YouTube
import moe.rukamori.archivetune.innertube.models.YouTubeLocale
import java.net.InetAddress
import java.util.Locale

fun main() {
    val locale = Locale.getDefault()
    YouTube.locale = YouTubeLocale(gl = locale.country.ifBlank { "DE" }, hl = locale.language.ifBlank { "de" })
    val db = Database(Paths.database)
    val device = runCatching { InetAddress.getLocalHost().hostName }.getOrDefault("desktop")
    application {
        val scope = rememberCoroutineScope()
        val strings = remember { Strings(locale) }
        val player = remember { PlayerController(db, scope, "desktop:$device") }
        val model = remember { AppModel(db, player, strings, scope) }
        val windowState = rememberWindowState(size = DpSize(1180.dp, 780.dp))
        Window(
            onCloseRequest = {
                player.shutdown()
                db.close()
                exitApplication()
            },
            title = "Resona",
            icon = painterResource("resona.png"),
            state = windowState,
            onPreviewKeyEvent = { e ->
                if (e.type != KeyEventType.KeyDown || !e.isCtrlPressed) return@Window false
                when (e.key) {
                    Key.Spacebar -> player.togglePlay()
                    Key.DirectionRight -> player.next()
                    Key.DirectionLeft -> player.previous()
                    Key.F -> model.select(Screen.Search)
                    else -> return@Window false
                }
                true
            },
        ) {
            window.minimumSize = java.awt.Dimension(820, 560)
            ResonaTheme { App(model) }
        }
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
    Scaffold(snackbarHost = { SnackbarHost(snackbar) }, bottomBar = { PlayerBar(model) }) { pad ->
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
                }
                Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.TopStart) { CurrentScreen(model) }
                if (model.showQueue) QueuePanel(model)
            }
        }
    }
}

@Composable
private fun RailItem(label: String, icon: androidx.compose.ui.graphics.vector.ImageVector, selected: Boolean, onClick: () -> Unit) {
    NavigationRailItem(selected = selected, onClick = onClick, icon = { Icon(icon, label) }, label = { Text(label) })
}

