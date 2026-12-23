/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.playingfrom

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.compositionLocalOf
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.navigation.NavController
import androidx.navigation.NavGraph.Companion.findStartDestination
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.LocalDatabase
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.db.MusicDatabase
import moe.rukamori.archivetune.models.MediaMetadata
import moe.rukamori.archivetune.ui.component.BottomSheetState
import moe.rukamori.archivetune.ui.screens.Screens
import moe.rukamori.archivetune.ui.utils.tvFocusIndicationOrNull

/** Opens the place the queue plays from; null while there is none or the player is not fully open. */
val LocalPlayingFromClick = compositionLocalOf<(() -> Unit)?> { null }

/** Makes the "Now playing" header of a player design open the playlist, album, ... it names. */
@Composable
fun Modifier.playingFromClickable(): Modifier {
    val onClick = LocalPlayingFromClick.current ?: return this
    return clickable(
        interactionSource = remember { MutableInteractionSource() },
        indication = tvFocusIndicationOrNull(),
        role = Role.Button,
        onClick = onClick,
    )
}

@Composable
fun rememberPlayingFromClick(
    navController: NavController,
    state: BottomSheetState,
): (() -> Unit)? {
    val playerConnection = LocalPlayerConnection.current ?: return null
    val database = LocalDatabase.current

    // Lists that do not name their source themselves belong to the screen they were started on.
    DisposableEffect(playerConnection, navController) {
        val provider = navController::currentScreenRoute
        playerConnection.screenRouteProvider = provider
        onDispose {
            if (playerConnection.screenRouteProvider === provider) playerConnection.screenRouteProvider = null
        }
    }

    val queueTitle by playerConnection.queueTitle.collectAsState()
    val sourceRoute by playerConnection.queueSourceRoute.collectAsState()
    val mediaMetadata by playerConnection.mediaMetadata.collectAsState()
    var target by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(queueTitle, sourceRoute, mediaMetadata?.id, mediaMetadata?.album?.id) {
        target = withContext(Dispatchers.IO) { resolveTarget(database, queueTitle, sourceRoute, mediaMetadata) }
    }

    val route = target ?: return null
    if (!state.isExpanded) return null
    return remember(route, navController, state) {
        {
            state.collapseSoft()
            navController.openPlayingFrom(route)
        }
    }
}

private suspend fun resolveTarget(
    database: MusicDatabase,
    title: String?,
    sourceRoute: String?,
    metadata: MediaMetadata?,
): String? {
    if (sourceRoute != null) {
        val playlistId = PlayingFromRoutes.localPlaylistId(sourceRoute)?.let(Uri::decode)
        // A playlist can be deleted while it is still playing.
        if (playlistId == null || database.getPlaylistById(playlistId) != null) return sourceRoute
    }
    if (!title.isNullOrBlank()) {
        // Queues saved by older versions and those started from the car or a widget only have a title.
        database.playlistIdByName(title, metadata?.id.orEmpty())?.let { return PlayingFromRoutes.localPlaylist(it) }
    }
    val album = metadata?.album ?: return null
    return if (title == null || title == album.title) PlayingFromRoutes.album(album.id) else null
}

private fun NavController.currentScreenRoute(): String? {
    val entry = currentBackStackEntry ?: return null
    val pattern = entry.destination.route ?: return null
    val arguments = entry.arguments
    @Suppress("DEPRECATION")
    return PlayingFromRoutes.fill(pattern) { name -> arguments?.get(name)?.toString() }
}

private fun NavController.openPlayingFrom(route: String) {
    // The screen may already be open under the player.
    if (currentScreenRoute() == route) return
    if (Screens.MainScreens.any { it.route == route }) {
        navigate(route) {
            popUpTo(graph.findStartDestination().id) { saveState = true }
            launchSingleTop = true
            restoreState = true
        }
    } else {
        navigate(route)
    }
}
