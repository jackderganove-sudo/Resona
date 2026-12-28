/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.radar

import android.Manifest
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.text.format.DateUtils
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Badge
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.pluralStringResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.app.NotificationManagerCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.ThumbnailCornerRadius
import moe.rukamori.archivetune.innertube.models.AlbumItem
import moe.rukamori.archivetune.innertube.models.Artist
import moe.rukamori.archivetune.resona.Scaffold
import moe.rukamori.archivetune.resona.TopAppBar
import moe.rukamori.archivetune.resona.extras.ReleaseRadarKey
import moe.rukamori.archivetune.resona.extras.ReleaseRadarNotifyKey
import moe.rukamori.archivetune.resona.flyingcover.flyingCover
import moe.rukamori.archivetune.ui.component.ChipsRow
import moe.rukamori.archivetune.ui.component.ExpressivePullToRefreshBox
import moe.rukamori.archivetune.ui.component.IconButton
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.menu.YouTubeAlbumMenu
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.ui.utils.navigateToAlbum
import moe.rukamori.archivetune.ui.utils.navigateToArtist
import moe.rukamori.archivetune.utils.rememberPreference
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import javax.inject.Inject

const val RELEASE_RADAR_ROUTE = "release_radar"

private val PageWidth = 720.dp

@HiltViewModel
class ReleaseRadarShelfViewModel
    @Inject
    constructor(
        private val radar: ReleaseRadarRepository,
    ) : ViewModel() {
        val state = radar.state

        fun checkIfStale() {
            viewModelScope.launch { radar.checkIfStale() }
        }
    }

@HiltViewModel
class ReleaseRadarViewModel
    @Inject
    constructor(
        @param:ApplicationContext private val context: Context,
        private val radar: ReleaseRadarRepository,
    ) : ViewModel() {
        val state = radar.state
        val progress = radar.progress
        val failed = radar.failed

        init {
            viewModelScope.launch { radar.checkIfStale() }
        }

        fun refresh() {
            viewModelScope.launch { radar.check() }
        }

        fun onShown() {
            ReleaseRadarNotification.cancel(context)
            radar.markAllNotified()
        }

        override fun onCleared() = radar.markSeen()
    }

private enum class RadarTab { OUT, UPCOMING }

/** New releases of the artists the user follows or hears most, and what is announced. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ReleaseRadarScreen(
    navController: NavController,
    viewModel: ReleaseRadarViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val progress by viewModel.progress.collectAsStateWithLifecycle()
    val failed by viewModel.failed.collectAsStateWithLifecycle()
    var tab by rememberSaveable { mutableStateOf(RadarTab.OUT) }
    val current = state
    LaunchedEffect(current?.checkedAt) { viewModel.onShown() }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.resona_radar_title)) },
                navigationIcon = {
                    IconButton(onClick = navController::navigateUp, onLongClick = navController::backToMain) {
                        Icon(painterResource(R.drawable.arrow_back), contentDescription = stringResource(R.string.back_button_desc))
                    }
                },
            )
        },
    ) { inner ->
        val today = LocalDate.now()
        ExpressivePullToRefreshBox(
            // The first check shows its own progress bar.
            isRefreshing = progress != null && current != null && current.checkedAt > 0,
            onRefresh = viewModel::refresh,
            indicatorOffset = inner.calculateTopPadding(),
            modifier = Modifier.fillMaxSize(),
        ) {
            if (current == null) return@ExpressivePullToRefreshBox
            LazyColumn(
                contentPadding =
                    PaddingValues(
                        top = inner.calculateTopPadding() + 8.dp,
                        bottom =
                            LocalPlayerAwareWindowInsets.current
                                .only(WindowInsetsSides.Bottom)
                                .asPaddingValues()
                                .calculateBottomPadding() + 16.dp,
                    ),
                horizontalAlignment = Alignment.CenterHorizontally,
                modifier = Modifier.fillMaxSize(),
            ) {
                item(key = "status") { RadarStatus(current, progress, failed) }
                item(key = "allow") { AllowNotifications() }
                if (current.checkedAt == 0L) {
                    if (progress == null) {
                        item(key = "start") {
                            RadarMessage(
                                text = stringResource(if (failed) R.string.resona_radar_failed else R.string.resona_radar_not_checked),
                                onAction = viewModel::refresh,
                            )
                        }
                    }
                    return@LazyColumn
                }
                item(key = "tabs") {
                    ChipsRow(
                        chips =
                            listOf(
                                RadarTab.OUT to stringResource(R.string.resona_radar_out),
                                RadarTab.UPCOMING to stringResource(R.string.resona_radar_upcoming),
                            ),
                        currentValue = tab,
                        onValueUpdate = { tab = it },
                        modifier = Modifier.widthIn(max = PageWidth).padding(vertical = 8.dp),
                    )
                }
                when (tab) {
                    RadarTab.OUT -> releases(current, today, navController)
                    RadarTab.UPCOMING -> upcoming(current, today, navController)
                }
            }
        }
    }
}

private fun LazyListScope.releases(
    state: RadarState,
    today: LocalDate,
    navController: NavController,
) {
    val out = state.releases.filter { it.releasedOn <= today.toEpochDay() }
    if (out.isEmpty()) {
        item(key = "empty") {
            RadarMessage(stringResource(if (state.artistCount == 0) R.string.resona_radar_no_artists else R.string.resona_radar_nothing_new))
        }
        return
    }
    val sections =
        out.groupBy {
            when (today.toEpochDay() - it.releasedOn) {
                in 0..6 -> R.string.resona_radar_this_week
                in 7..29 -> R.string.resona_radar_this_month
                else -> R.string.resona_radar_earlier
            }
        }
    sections.forEach { (title, releases) ->
        item(key = "title_$title", contentType = "title") { SectionTitle(stringResource(title)) }
        items(releases, key = { it.id }, contentType = { "release" }) { release -> ReleaseRow(release, navController) }
    }
}

private fun LazyListScope.upcoming(
    state: RadarState,
    today: LocalDate,
    navController: NavController,
) {
    // YouTube Music lists some releases before their day; those can be opened already.
    val listed = state.releases.filter { it.releasedOn > today.toEpochDay() }.sortedBy { it.releasedOn }
    val announced = state.upcoming.filter { it.releasedOn > today.toEpochDay() }
    if (listed.isEmpty() && announced.isEmpty()) {
        item(key = "empty") { RadarMessage(stringResource(R.string.resona_radar_nothing_upcoming)) }
    }
    items(listed, key = { it.id }, contentType = { "release" }) { release -> ReleaseRow(release, navController) }
    items(announced, key = { "upcoming_${it.id}" }, contentType = { "upcoming" }) { release ->
        RadarRow(
            cover = release.cover,
            title = release.title,
            artist = release.artistName,
            detail = releaseDetail(release.type, release.releasedOn),
            isNew = false,
            modifier = Modifier.clickable { navController.navigateToArtist(release.artistId) },
        )
    }
    item(key = "source") {
        Text(
            stringResource(R.string.resona_radar_upcoming_source),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.widthIn(max = PageWidth).fillMaxWidth().padding(16.dp),
        )
    }
}

@Composable
private fun RadarStatus(
    state: RadarState,
    progress: RadarProgress?,
    failed: Boolean,
) {
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.widthIn(max = PageWidth).fillMaxWidth().padding(horizontal = 16.dp),
    ) {
        val text =
            when {
                progress != null -> stringResource(R.string.resona_radar_checking, progress.done, progress.total)
                state.checkedAt == 0L -> null
                failed -> stringResource(R.string.resona_radar_failed_keeps)
                else ->
                    pluralStringResource(
                        R.plurals.resona_radar_checked,
                        state.artistCount,
                        state.artistCount,
                        checkedAgo(state.checkedAt),
                    )
            }
        if (text != null) {
            Text(text, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
        if (progress != null && progress.total > 0) {
            LinearProgressIndicator(progress = { progress.done.toFloat() / progress.total }, modifier = Modifier.fillMaxWidth())
        }
    }
}

@Composable
private fun checkedAgo(checkedAt: Long): String {
    val now = System.currentTimeMillis()
    return if (now - checkedAt < DateUtils.MINUTE_IN_MILLIS) {
        stringResource(R.string.resona_radar_just_now)
    } else {
        DateUtils.getRelativeTimeSpanString(checkedAt, now, DateUtils.MINUTE_IN_MILLIS).toString()
    }
}

/** The notification is switched on, but Android does not let Resona show any. */
@Composable
private fun AllowNotifications() {
    val context = LocalContext.current
    val (wanted) = rememberPreference(ReleaseRadarNotifyKey, true)
    var allowed by remember { mutableStateOf(true) }
    LifecycleResumeEffect(Unit) {
        allowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
        onPauseOrDispose {}
    }
    // Android asks at most twice; after that only its settings help.
    val openSettings = {
        context.startActivity(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName),
        )
    }
    val ask =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {
            allowed = NotificationManagerCompat.from(context).areNotificationsEnabled()
            if (!allowed) openSettings()
        }
    if (!wanted || allowed) return
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.widthIn(max = PageWidth).fillMaxWidth().padding(horizontal = 16.dp, vertical = 4.dp),
    ) {
        Text(
            stringResource(R.string.resona_radar_notify_blocked),
            style = MaterialTheme.typography.bodyMedium,
            modifier = Modifier.weight(1f),
        )
        TextButton(
            onClick = {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    ask.launch(Manifest.permission.POST_NOTIFICATIONS)
                } else {
                    openSettings()
                }
            },
        ) { Text(stringResource(R.string.resona_radar_notify_allow)) }
    }
}

@Composable
private fun SectionTitle(text: String) {
    Text(
        text,
        style = MaterialTheme.typography.titleMedium,
        fontWeight = FontWeight.Bold,
        modifier =
            Modifier
                .widthIn(max = PageWidth)
                .fillMaxWidth()
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
                .semantics { heading() },
    )
}

@Composable
private fun RadarMessage(
    text: String,
    onAction: (() -> Unit)? = null,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.widthIn(max = PageWidth).fillMaxWidth().padding(horizontal = 32.dp, vertical = 48.dp),
    ) {
        Icon(
            painterResource(R.drawable.resona_radar),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(48.dp),
        )
        Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        if (onAction != null) {
            Button(onClick = onAction) { Text(stringResource(R.string.resona_radar_check_now)) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun ReleaseRow(
    release: RadarRelease,
    navController: NavController,
) {
    val menuState = LocalMenuState.current
    val haptic = LocalHapticFeedback.current
    RadarRow(
        cover = release.thumbnail,
        title = release.title,
        artist = release.artistName,
        detail = releaseDetail(release.type, release.releasedOn),
        isNew = release.isNew,
        modifier =
            Modifier.combinedClickable(
                onClick = { navController.navigateToAlbum(release.id) },
                onLongClick = {
                    haptic.performHapticFeedback(HapticFeedbackType.LongPress)
                    menuState.show {
                        YouTubeAlbumMenu(
                            albumItem = release.toAlbumItem(),
                            navController = navController,
                            onDismiss = menuState::dismiss,
                        )
                    }
                },
            ),
    )
}

private fun RadarRelease.toAlbumItem() =
    AlbumItem(
        browseId = id,
        playlistId = playlistId,
        title = title,
        artists = listOf(Artist(name = artistName, id = artistId)),
        year = LocalDate.ofEpochDay(releasedOn).year,
        thumbnail = thumbnail,
        explicit = explicit,
    )

@Composable
private fun releaseDetail(
    type: RadarReleaseType?,
    releasedOn: Long,
): String {
    val locale = LocalConfiguration.current.locales[0]
    val day =
        remember(releasedOn, locale) {
            LocalDate.ofEpochDay(releasedOn).format(DateTimeFormatter.ofLocalizedDate(FormatStyle.MEDIUM).withLocale(locale))
        }
    val name =
        when (type) {
            RadarReleaseType.SINGLE -> stringResource(R.string.release_type_single)
            RadarReleaseType.EP -> stringResource(R.string.ep)
            RadarReleaseType.ALBUM -> stringResource(R.string.release_type_album)
            null -> return day
        }
    return "$name · $day"
}

@Composable
private fun RadarRow(
    cover: String?,
    title: String,
    artist: String,
    detail: String,
    isNew: Boolean,
    modifier: Modifier,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier =
            Modifier
                .widthIn(max = PageWidth)
                .fillMaxWidth()
                .then(modifier)
                .padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        Cover(cover, Modifier.size(64.dp))
        Column(Modifier.weight(1f)) {
            Text(title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                artist,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(detail, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant, maxLines = 1)
        }
        if (isNew) {
            Badge(
                containerColor = MaterialTheme.colorScheme.primary,
                contentColor = MaterialTheme.colorScheme.onPrimary,
            ) { Text(stringResource(R.string.resona_radar_new)) }
        }
    }
}

@Composable
private fun Cover(
    url: String?,
    modifier: Modifier,
) {
    Box(
        contentAlignment = Alignment.Center,
        modifier = modifier.clip(RoundedCornerShape(ThumbnailCornerRadius)).background(MaterialTheme.colorScheme.surfaceVariant),
    ) {
        Icon(
            painterResource(R.drawable.album),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.size(24.dp),
        )
        if (url != null) {
            AsyncImage(
                model = url,
                contentDescription = null,
                contentScale = ContentScale.Crop,
                modifier = Modifier.matchParentSize().flyingCover(url, RoundedCornerShape(ThumbnailCornerRadius), listOf(url)),
            )
        }
    }
}

/** Home section with the releases of the last 30 days; hidden while there are none or the radar is off. */
@Composable
fun ReleaseRadarShelf(
    navController: NavController,
    header: @Composable (onClick: () -> Unit) -> Unit,
    modifier: Modifier = Modifier,
    viewModel: ReleaseRadarShelfViewModel = hiltViewModel(),
) {
    val (enabled) = rememberPreference(ReleaseRadarKey, true)
    if (!enabled) return
    LaunchedEffect(Unit) { viewModel.checkIfStale() }
    val state by viewModel.state.collectAsStateWithLifecycle()
    val today = LocalDate.now().toEpochDay()
    val releases = remember(state, today) { state?.releases.orEmpty().filter { today - it.releasedOn in 0 until SHELF_DAYS }.take(SHELF_SIZE) }
    if (releases.isEmpty()) return
    Column(modifier) {
        header { navController.navigate(RELEASE_RADAR_ROUTE) { launchSingleTop = true } }
        LazyRow(
            contentPadding = PaddingValues(horizontal = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            items(releases, key = { it.id }) { release ->
                Column(
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                    modifier =
                        Modifier
                            .width(150.dp)
                            .clip(RoundedCornerShape(ThumbnailCornerRadius))
                            .clickable { navController.navigateToAlbum(release.id) },
                ) {
                    Cover(release.thumbnail, Modifier.size(150.dp))
                    Text(release.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    Text(
                        release.artistName,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
        }
    }
}

private const val SHELF_DAYS = 30L
private const val SHELF_SIZE = 15
