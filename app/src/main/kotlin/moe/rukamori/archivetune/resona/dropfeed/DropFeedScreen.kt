/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.dropfeed

import android.widget.Toast
import androidx.activity.compose.LocalActivity
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBars
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.pager.VerticalPager
import androidx.compose.foundation.pager.rememberPagerState
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import androidx.navigation.NavController
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.filterNotNull
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.withTimeoutOrNull
import moe.rukamori.archivetune.LocalAnimationsDisabled
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.playback.PlayerConnection
import moe.rukamori.archivetune.resona.livelyrics.ResonaLiveLyrics
import moe.rukamori.archivetune.ui.component.IconButton
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.menu.YouTubeSongMenu
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.utils.rememberPreference

/**
 * The drop feed: full-screen cards, each starting at the best part of a new song.
 * Right = like, left = less like this, up = just the next one.
 */
@Composable
fun DropFeedScreen(
    navController: NavController,
    viewModel: DropFeedViewModel = hiltViewModel(),
) {
    val connection = LocalPlayerConnection.current
    val context = LocalContext.current
    LaunchedEffect(connection) { connection?.let(viewModel::open) }
    LaunchedEffect(viewModel) {
        viewModel.messages.collect { Toast.makeText(context, it, Toast.LENGTH_SHORT).show() }
    }
    LightSystemBarIcons()

    CompositionLocalProvider(LocalContentColor provides Color.White) {
        Box(Modifier.fillMaxSize().background(Color.Black)) {
            val status by viewModel.status.collectAsStateWithLifecycle()
            if (connection == null) {
                FeedMessage(DropFeedStatus.LOADING) {}
            } else {
                val queue by connection.queue.collectAsStateWithLifecycle()
                val sourceRoute by connection.queueSourceRoute.collectAsStateWithLifecycle()
                val cards = remember(queue) { queue.toCards() }
                if (status == DropFeedStatus.READY && sourceRoute == DROP_FEED_ROUTE && cards.isNotEmpty()) {
                    FeedPager(
                        cards = cards,
                        playingKey = queue.currentKey,
                        connection = connection,
                        viewModel = viewModel,
                        navController = navController,
                    )
                } else {
                    FeedMessage(status) { viewModel.startNew(connection) }
                }
            }
            FeedTopBar(navController)
        }
    }
}

@Composable
private fun FeedPager(
    cards: List<DropFeedCard>,
    playingKey: String?,
    connection: PlayerConnection,
    viewModel: DropFeedViewModel,
    navController: NavController,
) {
    val menuState = LocalMenuState.current
    val withoutAnimation = LocalAnimationsDisabled.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val currentCards by rememberUpdatedState(cards)
    val currentPlayingKey by rememberUpdatedState(playingKey)
    val pagerState = rememberPagerState(cards.indexOfFirst { it.key == playingKey }.coerceAtLeast(0)) { currentCards.size }
    val disliked by viewModel.disliked.collectAsStateWithLifecycle()
    val (learned, onLearnedChange) = rememberPreference(DropFeedLearnedKey, false)

    DisposableEffect(Unit) {
        ResonaLiveLyrics.acquire()
        onDispose { ResonaLiveLyrics.release() }
    }

    suspend fun goTo(page: Int) {
        if (withoutAnimation) pagerState.scrollToPage(page) else pagerState.animateScrollToPage(page)
    }

    LaunchedEffect(lifecycleOwner, connection, viewModel) {
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.RESUMED) {
            // In the background songs play on from their start; go to the card that plays now.
            currentPlayingKey?.let { key ->
                viewModel.adopt(connection, key)
                val page = currentCards.indexOfFirst { it.key == key }
                if (page >= 0) pagerState.scrollToPage(page)
            }
            launch {
                snapshotFlow { currentCards.getOrNull(pagerState.settledPage)?.key }
                    .filterNotNull()
                    .distinctUntilChanged()
                    .collect { viewModel.show(connection, it) }
            }
            launch {
                snapshotFlow { currentPlayingKey }.filterNotNull().distinctUntilChanged().collect { key ->
                    if (viewModel.follow(connection, key)) {
                        val page = currentCards.indexOfFirst { it.key == key }
                        // Own coroutine: a finger on the screen cancels the scroll.
                        if (page >= 0) launch { goTo(page) }
                    }
                }
            }
        }
    }

    VerticalPager(
        state = pagerState,
        key = { page -> cards.getOrNull(page)?.key ?: page },
        beyondViewportPageCount = 1,
        modifier = Modifier.fillMaxSize(),
    ) { page ->
        val card = cards.getOrNull(page) ?: return@VerticalPager
        DropFeedCardPage(
            song = card.song,
            isActive = card.key == playingKey && page == pagerState.settledPage,
            isDisliked = card.song.id in disliked,
            showHint = !learned,
            connection = connection,
            onLike = {
                onLearnedChange(true)
                viewModel.like(card.song)
            },
            onUnlike = { viewModel.unlike(card.song) },
            onDislike = {
                onLearnedChange(true)
                viewModel.dislike(connection, card.song)
            },
            onTakeBackDislike = { viewModel.takeBackDislike(card.song.id) },
            onFromStart = { viewModel.playFromStart(connection) },
            onMenu = {
                menuState.show {
                    YouTubeSongMenu(song = card.song.toSongItem(), navController = navController, onDismiss = menuState::dismiss)
                }
            },
            // Next songs may still be loading, then the card comes back.
            goToNext = {
                val hasNext =
                    withTimeoutOrNull(NEXT_CARD_WAIT_MS) {
                        snapshotFlow { currentCards.indexOfFirst { it.key == card.key } }.first { it in 0 until currentCards.lastIndex }
                    }
                if (hasNext != null) goTo(hasNext + 1)
            },
        )
    }
}

@Composable
private fun FeedTopBar(navController: NavController) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier =
            Modifier
                .fillMaxWidth()
                .windowInsetsPadding(WindowInsets.statusBars)
                .windowInsetsPadding(LocalPlayerAwareWindowInsets.current.only(WindowInsetsSides.Horizontal))
                .padding(4.dp),
    ) {
        IconButton(onClick = navController::navigateUp, onLongClick = navController::backToMain) {
            Icon(painterResource(R.drawable.arrow_back), contentDescription = stringResource(R.string.back_button_desc))
        }
        Text(
            stringResource(R.string.resona_drop_feed_title),
            style = MaterialTheme.typography.titleLarge,
            modifier = Modifier.padding(start = 4.dp).semantics { heading() },
        )
    }
}

@Composable
private fun FeedMessage(
    status: DropFeedStatus,
    onStart: () -> Unit,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(20.dp, Alignment.CenterVertically),
        modifier = Modifier.fillMaxSize().padding(32.dp),
    ) {
        if (status == DropFeedStatus.LOADING) {
            CircularProgressIndicator(color = Color.White)
        } else {
            Icon(painterResource(R.drawable.resona_drop_feed), contentDescription = null)
        }
        Text(
            stringResource(
                when (status) {
                    DropFeedStatus.LOADING -> R.string.resona_drop_feed_loading
                    DropFeedStatus.READY -> R.string.resona_drop_feed_ended
                    DropFeedStatus.EMPTY -> R.string.resona_drop_feed_empty
                    DropFeedStatus.FAILED -> R.string.resona_drop_feed_failed
                    DropFeedStatus.GUEST -> R.string.resona_drop_feed_guest
                },
            ),
            style = MaterialTheme.typography.bodyLarge,
            textAlign = TextAlign.Center,
            modifier = Modifier.widthIn(max = 420.dp),
        )
        if (status != DropFeedStatus.LOADING) {
            Button(onClick = onStart) {
                Text(stringResource(if (status == DropFeedStatus.READY) R.string.resona_drop_feed_start else R.string.retry))
            }
        }
        Spacer(Modifier)
    }
}

/** The cards are dark in every theme. */
@Composable
private fun LightSystemBarIcons() {
    val window = LocalActivity.current?.window ?: return
    DisposableEffect(window) {
        val bars = WindowCompat.getInsetsController(window, window.decorView)
        val status = bars.isAppearanceLightStatusBars
        val navigation = bars.isAppearanceLightNavigationBars
        bars.isAppearanceLightStatusBars = false
        bars.isAppearanceLightNavigationBars = false
        onDispose {
            bars.isAppearanceLightStatusBars = status
            bars.isAppearanceLightNavigationBars = navigation
        }
    }
}

/** Opens the feed; next to "Schnelle Auswahl" on the home page. Nothing while the extra is switched off. */
@Composable
fun DropFeedButton(navController: NavController) {
    val (enabled) = rememberPreference(DropFeedKey, true)
    if (!enabled) return
    androidx.compose.material3.IconButton(onClick = { navController.navigate(DROP_FEED_ROUTE) }) {
        Icon(painterResource(R.drawable.resona_drop_feed), contentDescription = stringResource(R.string.resona_drop_feed_title))
    }
}

private const val NEXT_CARD_WAIT_MS = 5_000L
