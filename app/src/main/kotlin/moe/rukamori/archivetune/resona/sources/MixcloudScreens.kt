/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.sources

import android.net.Uri
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.lifecycle.viewmodel.compose.viewModel
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.ListThumbnailSize
import moe.rukamori.archivetune.constants.ThumbnailCornerRadius
import moe.rukamori.archivetune.sources.ItemKind
import moe.rukamori.archivetune.sources.SourceException
import moe.rukamori.archivetune.sources.SourceId
import moe.rukamori.archivetune.sources.SourceItem
import moe.rukamori.archivetune.sources.mixcloud.MixcloudList
import moe.rukamori.archivetune.utils.makeTimeString

/** Round 17 point 3: Mixcloud search, DJ profiles and tag pages. */
class MixcloudListViewModel : ViewModel() {
    val items = mutableStateListOf<SourceItem>()
    var loading by mutableStateOf(false)
        private set
    var error by mutableStateOf<String?>(null)
        private set
    private var nextOffset: Int? = 0
    private var request: (suspend (Int) -> moe.rukamori.archivetune.sources.Page<SourceItem>)? = null
    private var requestId: String? = null
    private var job: Job? = null

    fun load(id: String, block: suspend (offset: Int) -> moe.rukamori.archivetune.sources.Page<SourceItem>) {
        if (id == requestId) return
        requestId = id
        request = block
        items.clear()
        nextOffset = 0
        error = null
        job?.cancel()
        loadMore()
    }

    fun loadMore() {
        val offset = nextOffset ?: return
        val block = request ?: return
        if (loading) return
        loading = true
        job = viewModelScope.launch {
            try {
                val page = block(offset)
                items.addAll(page.items.filter { new -> items.none { it.key == new.key } })
                nextOffset = page.nextOffset
            } catch (e: SourceException) {
                error = e.message
                nextOffset = null
            } finally {
                loading = false
            }
        }
    }
}

object MixcloudRoutes {
    const val LIST = "mixcloud/list?path={path}&title={title}"
    fun list(path: String, title: String) = "mixcloud/list?path=${Uri.encode(path)}&title=${Uri.encode(title)}"
    fun user(item: SourceItem) = list(MixcloudList.UserMixes(item.key).path, item.title)
    fun tag(item: SourceItem) = list(
        MixcloudList.TagPopular(item.key.trim('/').substringAfterLast('/')).path,
        item.title,
    )
}

/** Search results for one query: mixes, DJs or tags. */
@Composable
fun MixcloudSearchResults(query: String, navController: NavController, modifier: Modifier = Modifier) {
    var kind by rememberSaveable { mutableStateOf(ItemKind.MIX) }
    val vm: MixcloudListViewModel = viewModel(key = "mixcloud-search")
    LaunchedEffect(query, kind) {
        vm.load("search:$kind:$query") { offset -> ResonaSources.mixcloud.search(query, kind, offset) }
    }
    Column(modifier) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        ) {
            listOf(
                ItemKind.MIX to R.string.resona_mixcloud_mixes,
                ItemKind.ARTIST to R.string.resona_mixcloud_djs,
                ItemKind.TAG to R.string.resona_mixcloud_tags,
            ).forEach { (k, label) ->
                FilterChip(selected = kind == k, onClick = { kind = k }, label = { Text(stringResource(label)) })
            }
        }
        MixcloudItemList(vm, navController, title = query)
    }
}

/** A DJ's mixes or a tag page (route [MixcloudRoutes.LIST]). */
@Composable
fun MixcloudListScreen(path: String, title: String, navController: NavController) {
    val vm: MixcloudListViewModel = viewModel(key = "mixcloud-list:$path")
    LaunchedEffect(path) {
        vm.load(path) { offset ->
            ResonaSources.mixcloud.browsePath(path, offset)
        }
    }
    Column(Modifier.fillMaxSize().padding(top = 48.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.padding(horizontal = 16.dp, vertical = 8.dp)) {
            Text(title, style = MaterialTheme.typography.headlineSmall, modifier = Modifier.weight(1f))
            SourceBadge(SourceId.MIXCLOUD)
        }
        MixcloudItemList(vm, navController, title = title, playAsList = true)
    }
}

@Composable
internal fun MixcloudItemList(
    vm: MixcloudListViewModel,
    navController: NavController,
    title: String,
    playAsList: Boolean = false,
    source: SourceId = SourceId.MIXCLOUD,
) {
    val playerConnection = LocalPlayerConnection.current
    LazyColumn(contentPadding = PaddingValues(bottom = 96.dp), modifier = Modifier.fillMaxSize()) {
        itemsIndexed(vm.items, key = { _, it -> it.key }) { index, item ->
            if (index >= vm.items.size - 4) LaunchedEffect(vm.items.size) { vm.loadMore() }
            SourceItemRow(item) {
                when (item.kind) {
                    ItemKind.MIX, ItemKind.TRACK -> {
                        val playable = vm.items.filter { it.kind == ItemKind.MIX || it.kind == ItemKind.TRACK }
                        val queue =
                            if (playAsList) {
                                sourceListQueue(playable, playable.indexOf(item), title)
                            } else {
                                SourceRadioQueue(item)
                            }
                        playerConnection?.playQueue(queue)
                    }
                    ItemKind.ARTIST ->
                        navController.navigate(
                            if (item.source == SourceId.SOUNDCLOUD) SoundCloudRoutes.user(item) else MixcloudRoutes.user(item),
                        )
                    ItemKind.PLAYLIST, ItemKind.ALBUM -> navController.navigate(SoundCloudRoutes.playlist(item))
                    ItemKind.TAG -> navController.navigate(MixcloudRoutes.tag(item))
                }
            }
        }
        item {
            Box(Modifier.fillMaxWidth().padding(16.dp), contentAlignment = Alignment.Center) {
                when {
                    vm.loading -> CircularProgressIndicator(Modifier.size(28.dp))
                    vm.error != null -> Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(vm.error.orEmpty(), style = MaterialTheme.typography.bodyMedium)
                        TextButton(onClick = vm::loadMore) { Text(stringResource(R.string.resona_retry)) }
                    }
                    vm.items.isEmpty() -> Text(stringResource(R.string.resona_source_empty, source.displayName), style = MaterialTheme.typography.bodyMedium)
                }
            }
        }
    }
}

/** One row of a source list (Mixcloud / SoundCloud) with the origin badge. */
@Composable
internal fun SourceItemRow(item: SourceItem, onClick: () -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(horizontal = 16.dp, vertical = 8.dp),
    ) {
        if (item.kind != ItemKind.TAG) {
            AsyncImage(
                model = item.artworkUrl,
                contentDescription = null,
                modifier = Modifier.size(ListThumbnailSize).let {
                    if (item.kind == ItemKind.ARTIST) it.clip(CircleShape) else it.clip(RoundedCornerShape(ThumbnailCornerRadius))
                },
            )
        }
        Column(Modifier.weight(1f).padding(horizontal = 12.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(item.title, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                SourceBadge(item.source)
                if (item.capabilities.previewOnly) PreviewLabel()
                val sub = listOfNotNull(item.subtitle, item.durationSeconds?.let { makeTimeString(it * 1000L) }).joinToString(" • ")
                if (sub.isNotEmpty()) {
                    Text(sub, style = MaterialTheme.typography.bodyMedium, color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
            }
        }
    }
}

/** Home "DJ mixes": popular mixes of a few tags, a horizontal shelf (optional, setting). */
@Composable
fun MixcloudHomeShelf(modifier: Modifier = Modifier) {
    val vm: MixcloudListViewModel = viewModel(key = "mixcloud-home")
    LaunchedEffect(Unit) {
        vm.load("home") { offset ->
            if (offset > 0) return@load moe.rukamori.archivetune.sources.Page(emptyList(), null)
            val tags = listOf("house", "techno", "deep-house", "drum-and-bass")
            val pages = tags.map { tag -> runCatching { ResonaSources.mixcloud.browse(MixcloudList.TagPopular(tag), limit = 6).items }.getOrDefault(emptyList()) }
            val mixed = moe.rukamori.archivetune.resona.radio.RadioNoRepeat.interleave(pages) { it.key }
            moe.rukamori.archivetune.sources.Page(mixed.take(16), null)
        }
    }
    val playerConnection = LocalPlayerConnection.current
    if (vm.items.isEmpty()) return
    androidx.compose.foundation.lazy.LazyRow(
        modifier = modifier,
        contentPadding = PaddingValues(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        itemsIndexed(vm.items, key = { _, it -> it.key }) { _, item ->
            Column(
                modifier = Modifier.size(width = 150.dp, height = 210.dp).clickable { playerConnection?.playQueue(SourceRadioQueue(item)) },
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                AsyncImage(
                    model = item.artworkUrl,
                    contentDescription = null,
                    modifier = Modifier.size(150.dp).clip(RoundedCornerShape(ThumbnailCornerRadius)),
                )
                Text(item.title, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                    SourceBadge(SourceId.MIXCLOUD)
                    Text(item.subtitle.orEmpty(), style = MaterialTheme.typography.bodySmall, maxLines = 1,
                        overflow = TextOverflow.Ellipsis, color = MaterialTheme.colorScheme.onSurfaceVariant)
                }
            }
        }
    }
}
