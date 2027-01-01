/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.songtree

import android.net.Uri
import android.widget.Toast
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.combinedClickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsetsSides
import androidx.compose.foundation.layout.asPaddingValues
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.only
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SuggestionChip
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.hapticfeedback.HapticFeedbackType
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalHapticFeedback
import androidx.compose.ui.platform.LocalUriHandler
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.viewModelScope
import androidx.navigation.NavController
import androidx.navigation.NavGraphBuilder
import androidx.navigation.NavType
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.innertube.models.SongItem
import moe.rukamori.archivetune.models.toMediaMetadata
import moe.rukamori.archivetune.playback.queues.YouTubeQueue
import moe.rukamori.archivetune.resona.Scaffold
import moe.rukamori.archivetune.resona.TopAppBar
import moe.rukamori.archivetune.ui.component.ChipsRow
import moe.rukamori.archivetune.ui.component.IconButton
import moe.rukamori.archivetune.ui.component.LocalMenuState
import moe.rukamori.archivetune.ui.menu.YouTubeSongMenu
import moe.rukamori.archivetune.ui.screens.search.onlineSearchResultRoute
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.resona.sources.isOtherSourceMediaId
import timber.log.Timber
import javax.inject.Inject

/** "Song-Stammbaum": who wrote and produced a song, what it samples, who covered it; every name leads on. */
object SongTreeRoutes {
    internal const val SONG = "song_tree?title={title}&artist={artist}&duration={duration}&recording={recording}"
    internal const val PERSON = "song_tree_person/{person}?name={name}"

    /** Mixcloud mixes and SoundCloud uploads are not in MusicBrainz; files on the phone can be. */
    fun supports(
        mediaId: String?,
        artist: String?,
    ): Boolean = !mediaId.isNullOrBlank() && !mediaId.isOtherSourceMediaId() && !artist.isNullOrBlank()

    internal fun song(
        title: String,
        artist: String,
        duration: Int = 0,
        recording: String = "",
    ) = "song_tree?title=${Uri.encode(title)}&artist=${Uri.encode(artist)}&duration=$duration&recording=$recording"

    internal fun person(person: TreePerson) = "song_tree_person/${person.id}?name=${Uri.encode(person.name)}"
}

fun NavController.navigateToSongTree(
    title: String,
    artist: String?,
    duration: Int,
) {
    navigate(SongTreeRoutes.song(title, artist.orEmpty(), duration.coerceAtLeast(0)))
}

fun NavGraphBuilder.songTreeScreens(navController: NavController) {
    fun text(name: String) =
        navArgument(name) {
            type = NavType.StringType
            defaultValue = ""
        }
    composable(
        route = SongTreeRoutes.SONG,
        arguments = listOf(text("title"), text("artist"), text("recording"), navArgument("duration") { type = NavType.IntType; defaultValue = 0 }),
    ) { SongTreeScreen(navController) }
    composable(
        route = SongTreeRoutes.PERSON,
        arguments = listOf(navArgument("person") { type = NavType.StringType }, text("name")),
    ) { PersonSongsScreen(navController) }
}

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class SongTreeViewModel
    @Inject
    constructor(
        handle: SavedStateHandle,
        private val repository: SongTreeRepository,
    ) : ViewModel() {
        internal val query =
            SongTreeQuery(
                title = handle.get<String>("title").orEmpty(),
                artist = handle.get<String>("artist").orEmpty(),
                durationSeconds = handle.get<Int>("duration") ?: 0,
                recordingId = handle.get<String>("recording")?.takeIf { it.isNotEmpty() },
            )
        private val attempt = MutableStateFlow(0)
        val state = attempt.flatMapLatest { repository.tree(query) }.stateIn(viewModelScope, SharingStarted.Lazily, TreeState())

        fun retry() = attempt.update { it + 1 }

        internal suspend fun onYouTube(song: TreeSong) = repository.onYouTube(song)
    }

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PersonSongsViewModel
    @Inject
    constructor(
        handle: SavedStateHandle,
        private val repository: SongTreeRepository,
    ) : ViewModel() {
        val name = handle.get<String>("name").orEmpty()
        private val personId = handle.get<String>("person").orEmpty()
        private val attempt = MutableStateFlow(0)
        val state =
            attempt.flatMapLatest { repository.personSongs(personId) }.stateIn(viewModelScope, SharingStarted.Lazily, TreeState())

        fun retry() = attempt.update { it + 1 }

        internal suspend fun onYouTube(song: TreeSong) = repository.onYouTube(song)
    }

private val PageWidth = 720.dp
private const val SHORT_LIST = 5

/** Songs of a tree are only names until one is tapped; then it is looked up on YouTube Music. */
private class SongActions(
    val openingId: String?,
    val play: (TreeSong) -> Unit,
    val menu: (TreeSong) -> Unit,
    val tree: (TreeSong) -> Unit,
)

@Composable
private fun rememberSongActions(
    navController: NavController,
    find: suspend (TreeSong) -> SongItem?,
): SongActions {
    val context = LocalContext.current
    val menuState = LocalMenuState.current
    val haptic = LocalHapticFeedback.current
    val playerConnection = LocalPlayerConnection.current
    val scope = rememberCoroutineScope()
    var opening by remember { mutableStateOf<String?>(null) }

    fun open(
        song: TreeSong,
        then: (SongItem) -> Unit,
    ) {
        if (opening != null) return
        opening = song.recordingId
        scope.launch {
            try {
                val item = find(song)
                if (item != null) {
                    then(item)
                } else {
                    Toast.makeText(context, R.string.resona_tree_not_on_youtube, Toast.LENGTH_SHORT).show()
                    navController.navigate(onlineSearchResultRoute("${song.artist} ${song.title}".trim()))
                }
            } catch (exception: CancellationException) {
                throw exception
            } catch (exception: Exception) {
                Timber.w(exception, "Song of the family tree not opened")
                Toast.makeText(context, R.string.resona_tree_open_failed, Toast.LENGTH_SHORT).show()
            } finally {
                opening = null
            }
        }
    }
    return SongActions(
        openingId = opening,
        play = { song -> open(song) { playerConnection?.playQueue(YouTubeQueue.radio(it.toMediaMetadata())) } },
        menu = { song ->
            haptic.performHapticFeedback(HapticFeedbackType.LongPress)
            open(song) { item ->
                menuState.show { YouTubeSongMenu(song = item, navController = navController, onDismiss = menuState::dismiss) }
            }
        },
        tree = { song -> navController.navigate(SongTreeRoutes.song(song.title, song.artist, recording = song.recordingId)) },
    )
}

@Composable
fun SongTreeScreen(
    navController: NavController,
    viewModel: SongTreeViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = rememberSongActions(navController, viewModel::onYouTube)
    val uriHandler = LocalUriHandler.current
    var longLists by rememberSaveable { mutableStateOf(emptyList<Int>()) }
    val tree = state.value
    TreePage(stringResource(R.string.resona_tree_title), navController) {
        item(key = "song") {
            Column(Modifier.pageWidth().padding(horizontal = 16.dp, vertical = 8.dp)) {
                Text(tree?.title ?: viewModel.query.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Bold)
                Text(
                    listOfNotNull(tree?.artist ?: viewModel.query.artist, tree?.year?.toString()).joinToString(" · "),
                    style = MaterialTheme.typography.bodyLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        progress(state, hasContent = tree != null, retry = viewModel::retry)
        if (tree == null) {
            if (!state.loading && !state.failed) {
                item(key = "unknown") { TreeMessage(stringResource(R.string.resona_tree_unknown_song)) }
            }
            return@TreePage
        }
        people(R.string.resona_tree_written_by, tree.writers, navController)
        people(R.string.resona_tree_produced_by, tree.producers, navController)

        fun songs(
            title: Int,
            songs: List<TreeSong>,
        ) {
            if (songs.isEmpty()) return
            item(key = "title_$title", contentType = "title") { SectionTitle(stringResource(title)) }
            val all = title in longLists
            items(if (all) songs else songs.take(SHORT_LIST), key = { "${title}_${it.recordingId}" }, contentType = { "song" }) {
                TreeSongRow(it, actions)
            }
            if (!all && songs.size > SHORT_LIST) {
                item(key = "more_$title", contentType = "more") {
                    Box(Modifier.pageWidth().padding(horizontal = 8.dp)) {
                        TextButton(onClick = { longLists = longLists + title }) {
                            Text(stringResource(R.string.resona_tree_show_all, songs.size))
                        }
                    }
                }
            }
        }
        songs(R.string.resona_tree_earliest, listOfNotNull(tree.earliest))
        songs(R.string.resona_tree_samples, tree.samples)
        songs(R.string.resona_tree_sampled_by, tree.sampledBy)
        songs(R.string.resona_tree_covers, tree.covers)
        if (tree.isEmpty && !state.loading && !state.failed) {
            item(key = "empty") { TreeMessage(stringResource(R.string.resona_tree_empty)) }
        }
        item(key = "source") {
            Column(Modifier.pageWidth().padding(16.dp)) {
                Text(
                    stringResource(R.string.resona_tree_source),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(
                    onClick = { uriHandler.openUri("https://musicbrainz.org/recording/${tree.recordingId}") },
                    contentPadding = PaddingValues(0.dp),
                ) { Text(stringResource(R.string.resona_tree_open_source)) }
            }
        }
    }
}

private enum class PersonTab { ALL, WROTE, PRODUCED }

@Composable
fun PersonSongsScreen(
    navController: NavController,
    viewModel: PersonSongsViewModel = hiltViewModel(),
) {
    val state by viewModel.state.collectAsStateWithLifecycle()
    val actions = rememberSongActions(navController, viewModel::onYouTube)
    var tab by rememberSaveable { mutableStateOf(PersonTab.ALL) }
    val songs = state.value.orEmpty()
    val both = songs.any { it.wrote } && songs.any { it.produced }
    TreePage(
        title = viewModel.name,
        navController = navController,
        actions = {
            IconButton(onClick = { navController.navigate(onlineSearchResultRoute(viewModel.name)) }, onLongClick = {}) {
                Icon(painterResource(R.drawable.search), contentDescription = stringResource(R.string.search))
            }
        },
    ) {
        progress(state, hasContent = songs.isNotEmpty(), retry = viewModel::retry)
        if (songs.isEmpty()) {
            if (!state.loading && !state.failed) {
                item(key = "empty") { TreeMessage(stringResource(R.string.resona_tree_person_empty)) }
            }
            return@TreePage
        }
        if (both) {
            item(key = "tabs") {
                ChipsRow(
                    chips =
                        listOf(
                            PersonTab.ALL to stringResource(R.string.resona_tree_all),
                            PersonTab.WROTE to stringResource(R.string.resona_tree_wrote),
                            PersonTab.PRODUCED to stringResource(R.string.resona_tree_produced),
                        ),
                    currentValue = tab,
                    onValueUpdate = { tab = it },
                    modifier = Modifier.pageWidth().padding(vertical = 8.dp),
                )
            }
        }
        val shown =
            songs.filter {
                !both || tab == PersonTab.ALL || (tab == PersonTab.WROTE && it.wrote) || (tab == PersonTab.PRODUCED && it.produced)
            }
        items(shown, key = { it.recordingId }, contentType = { "song" }) { TreeSongRow(it, actions, showRole = true) }
        item(key = "source") {
            Text(
                stringResource(R.string.resona_tree_source),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.pageWidth().padding(16.dp),
            )
        }
    }
}

private fun Modifier.pageWidth() = widthIn(max = PageWidth).fillMaxWidth()

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun TreePage(
    title: String,
    navController: NavController,
    actions: @Composable () -> Unit = {},
    content: LazyListScope.() -> Unit,
) {
    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(title, maxLines = 1, overflow = TextOverflow.Ellipsis) },
                navigationIcon = {
                    IconButton(onClick = navController::navigateUp, onLongClick = navController::backToMain) {
                        Icon(painterResource(R.drawable.arrow_back), contentDescription = stringResource(R.string.back_button_desc))
                    }
                },
                actions = { actions() },
            )
        },
    ) { inner ->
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
            content = content,
        )
    }
}

private fun LazyListScope.progress(
    state: TreeState<*>,
    hasContent: Boolean,
    retry: () -> Unit,
) {
    when {
        state.loading ->
            item(key = "loading") {
                Column(
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                    modifier = Modifier.pageWidth().padding(horizontal = 16.dp, vertical = 8.dp),
                ) {
                    LinearProgressIndicator(Modifier.fillMaxWidth())
                    Text(
                        stringResource(if (hasContent) R.string.resona_tree_loading_more else R.string.resona_tree_loading),
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        state.failed ->
            item(key = "failed") {
                TreeMessage(
                    stringResource(if (hasContent) R.string.resona_tree_failed_partly else R.string.resona_tree_failed),
                    onRetry = retry,
                )
            }
    }
}

@OptIn(ExperimentalLayoutApi::class)
private fun LazyListScope.people(
    title: Int,
    people: List<TreePerson>,
    navController: NavController,
) {
    if (people.isEmpty()) return
    item(key = "title_$title", contentType = "title") { SectionTitle(stringResource(title)) }
    item(key = "people_$title", contentType = "people") {
        FlowRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.pageWidth().padding(horizontal = 16.dp),
        ) {
            people.forEach { person ->
                SuggestionChip(
                    onClick = { navController.navigate(SongTreeRoutes.person(person)) },
                    enabled = person.id != null,
                    label = { Text(person.name) },
                )
            }
        }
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
                .pageWidth()
                .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
                .semantics { heading() },
    )
}

@Composable
private fun TreeMessage(
    text: String,
    onRetry: (() -> Unit)? = null,
) {
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(16.dp),
        modifier = Modifier.pageWidth().padding(horizontal = 32.dp, vertical = 32.dp),
    ) {
        Icon(
            painterResource(R.drawable.resona_family_tree),
            contentDescription = null,
            tint = MaterialTheme.colorScheme.primary,
            modifier = Modifier.size(48.dp),
        )
        Text(text, style = MaterialTheme.typography.bodyLarge, textAlign = TextAlign.Center)
        if (onRetry != null) {
            Button(onClick = onRetry) { Text(stringResource(R.string.retry)) }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun TreeSongRow(
    song: TreeSong,
    actions: SongActions,
    showRole: Boolean = false,
) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(16.dp),
        modifier =
            Modifier
                .pageWidth()
                .combinedClickable(
                    onClickLabel = stringResource(R.string.play),
                    onClick = { actions.play(song) },
                    onLongClick = { actions.menu(song) },
                ).padding(start = 16.dp, end = 4.dp, top = 6.dp, bottom = 6.dp),
    ) {
        Box(
            contentAlignment = Alignment.Center,
            modifier = Modifier.size(40.dp).background(MaterialTheme.colorScheme.secondaryContainer, CircleShape),
        ) {
            if (actions.openingId == song.recordingId) {
                CircularProgressIndicator(strokeWidth = 2.dp, modifier = Modifier.size(20.dp))
            } else {
                Icon(
                    painterResource(R.drawable.play),
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSecondaryContainer,
                    modifier = Modifier.size(20.dp),
                )
            }
        }
        Column(Modifier.weight(1f)) {
            Text(song.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            val role =
                when {
                    !showRole -> null
                    song.wrote && song.produced ->
                        stringResource(R.string.resona_tree_wrote) + ", " + stringResource(R.string.resona_tree_produced)
                    song.wrote -> stringResource(R.string.resona_tree_wrote)
                    else -> stringResource(R.string.resona_tree_produced)
                }
            Text(
                listOfNotNull(song.artist.ifEmpty { null }, role ?: song.year?.toString()).joinToString(" · "),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        IconButton(onClick = { actions.tree(song) }, onLongClick = {}) {
            Icon(
                painterResource(R.drawable.resona_family_tree),
                contentDescription = stringResource(R.string.resona_tree_open_tree),
                tint = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
