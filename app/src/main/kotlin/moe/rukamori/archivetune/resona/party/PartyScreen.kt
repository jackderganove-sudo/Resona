/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.party

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.net.Uri
import android.os.Build
import android.provider.Settings
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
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
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material3.Button
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton as PlainIconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleResumeEffect
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.navigation.NavController
import coil3.compose.AsyncImage
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.LocalPlayerAwareWindowInsets
import moe.rukamori.archivetune.LocalPlayerConnection
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.ThumbnailCornerRadius
import moe.rukamori.archivetune.resona.Scaffold
import moe.rukamori.archivetune.resona.TopAppBar
import moe.rukamori.archivetune.resona.sync.HomeSync
import moe.rukamori.archivetune.resona.sync.qr
import moe.rukamori.archivetune.ui.component.IconButton
import moe.rukamori.archivetune.ui.component.ListPreference
import moe.rukamori.archivetune.ui.component.PreferenceGroup
import moe.rukamori.archivetune.ui.component.SwitchPreference
import moe.rukamori.archivetune.ui.utils.backToMain
import moe.rukamori.archivetune.utils.rememberPreference

const val PARTY_ROUTE = "party_requests"

private const val LOCAL_NETWORK_PERMISSION = "android.permission.ACCESS_LOCAL_NETWORK"
private const val FINISHED_SHOWN = 10
private val PageWidth = 720.dp
private val WishLimits = listOf(1, 2, 3, 5, 10, 0)

/** From Android 17 on nobody in the Wi-Fi reaches the phone without this permission. */
private fun mayServe(context: Context) =
    Build.VERSION.SDK_INT < 37 ||
        ContextCompat.checkSelfPermission(context, LOCAL_NETWORK_PERMISSION) == PackageManager.PERMISSION_GRANTED

/** The host's side: QR code, settings and the wishes of the guests. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PartyScreen(navController: NavController) {
    val context = LocalContext.current
    val service = LocalPlayerConnection.current?.service
    val state by PartyRequests.state.collectAsStateWithLifecycle()
    var refused by rememberSaveable { mutableStateOf(false) }
    val askForNetwork =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            refused = !granted
            if (granted) service?.let(PartyRequests::start)
        }
    LifecycleResumeEffect(Unit) {
        // Allowed in the system settings in the meantime.
        if (mayServe(context)) refused = false
        onPauseOrDispose {}
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.resona_party_title)) },
                navigationIcon = {
                    IconButton(onClick = navController::navigateUp, onLongClick = navController::backToMain) {
                        Icon(painterResource(R.drawable.arrow_back), contentDescription = stringResource(R.string.back_button_desc))
                    }
                },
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
        ) {
            val token = state.token
            if (token == null) {
                item(key = "start") {
                    StartParty(
                        failed = state.failed,
                        refused = refused,
                        enabled = service != null && !state.starting,
                        onStart = {
                            if (mayServe(context)) service?.let(PartyRequests::start) else askForNetwork.launch(LOCAL_NETWORK_PERMISSION)
                        },
                    )
                }
            } else {
                item(key = "invite") { Invitation(state.port, token) }
            }
            item(key = "settings") { PartySettings() }
            if (token != null) wishes(state.wishes)
        }
    }
}

@Composable
private fun StartParty(
    failed: Boolean,
    refused: Boolean,
    enabled: Boolean,
    onStart: () -> Unit,
) {
    val context = LocalContext.current
    Column(
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.widthIn(max = PageWidth).fillMaxWidth().padding(16.dp),
    ) {
        Text(stringResource(R.string.resona_party_intro), style = MaterialTheme.typography.bodyLarge)
        if (failed) Text(stringResource(R.string.resona_party_failed), color = MaterialTheme.colorScheme.error)
        if (refused) {
            Text(stringResource(R.string.resona_party_permission), color = MaterialTheme.colorScheme.error)
            TextButton(
                onClick = {
                    context.startActivity(
                        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", context.packageName, null)),
                    )
                },
            ) { Text(stringResource(R.string.resona_party_permission_open)) }
        }
        Button(onClick = onStart, enabled = enabled, modifier = Modifier.fillMaxWidth()) {
            Text(stringResource(R.string.resona_party_start))
        }
    }
}

@Composable
private fun Invitation(
    port: Int,
    token: String,
) {
    val context = LocalContext.current
    var host by remember { mutableStateOf<String?>(null) }
    var looked by remember { mutableStateOf(false) }
    // The address changes with the Wi-Fi, the code has to follow.
    LaunchedEffect(Unit) {
        while (true) {
            host = withContext(Dispatchers.IO) { HomeSync.lanAddress() }
            looked = true
            delay(3_000)
        }
    }
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.widthIn(max = PageWidth).fillMaxWidth().padding(16.dp),
    ) {
        val address = host?.let { "http://$it:$port/$token" }
        if (address != null) {
            Text(stringResource(R.string.resona_party_scan), textAlign = TextAlign.Center)
            Image(
                remember(address) { qr(address) },
                contentDescription = stringResource(R.string.resona_party_qr),
                modifier = Modifier.size(260.dp).background(Color.White, RoundedCornerShape(16.dp)).padding(8.dp),
            )
            SelectionContainer {
                Text(
                    address.removePrefix("http://"),
                    style = MaterialTheme.typography.titleMedium,
                    fontFamily = FontFamily.Monospace,
                    textAlign = TextAlign.Center,
                )
            }
        } else if (looked) {
            Text(stringResource(R.string.resona_party_no_wifi), color = MaterialTheme.colorScheme.error, textAlign = TextAlign.Center)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            FilledTonalButton(
                enabled = address != null,
                onClick = {
                    val send = Intent(Intent.ACTION_SEND).setType("text/plain").putExtra(Intent.EXTRA_TEXT, address)
                    context.startActivity(Intent.createChooser(send, null))
                },
            ) { Text(stringResource(R.string.resona_party_share)) }
            OutlinedButton(onClick = PartyRequests::stop) { Text(stringResource(R.string.resona_party_end)) }
        }
        Text(
            stringResource(R.string.resona_party_awake),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun PartySettings() {
    val (askFirst, onAskFirstChange) = rememberPreference(PartyAskFirstKey, false)
    val (limit, onLimitChange) = rememberPreference(PartyWishLimitKey, PartyRoom.DEFAULT_LIMIT)
    val askForNotifications = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) {}
    Column(Modifier.widthIn(max = PageWidth).fillMaxWidth().padding(vertical = 8.dp)) {
        PreferenceGroup {
            item {
                SwitchPreference(
                    title = { Text(stringResource(R.string.resona_party_ask)) },
                    description = stringResource(R.string.resona_party_ask_desc),
                    icon = { Icon(painterResource(R.drawable.check), null) },
                    checked = askFirst,
                    onCheckedChange = {
                        onAskFirstChange(it)
                        // A notification tells the host about new requests.
                        if (it && Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                            askForNotifications.launch(Manifest.permission.POST_NOTIFICATIONS)
                        }
                    },
                )
            }
            item {
                ListPreference(
                    title = { Text(stringResource(R.string.resona_party_limit)) },
                    icon = { Icon(painterResource(R.drawable.person), null) },
                    selectedValue = limit,
                    values = WishLimits,
                    valueText = { if (it == 0) stringResource(R.string.resona_party_no_limit) else it.toString() },
                    onValueSelected = onLimitChange,
                )
            }
        }
    }
}

private fun LazyListScope.wishes(wishes: List<PartyWish>) {
    if (wishes.isEmpty()) {
        item(key = "empty") {
            Text(
                stringResource(R.string.resona_party_empty),
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(16.dp),
            )
        }
        return
    }
    section(R.string.resona_party_waiting, wishes.filter { it.state == WishState.WAITING })
    section(R.string.resona_party_queue, wishes.filter { it.state == WishState.PLAYING || it.state == WishState.QUEUED })
    section(R.string.resona_party_done, wishes.filter { !it.state.isOpen }.take(FINISHED_SHOWN))
}

private fun LazyListScope.section(
    title: Int,
    wishes: List<PartyWish>,
) {
    if (wishes.isEmpty()) return
    item(key = "title_$title", contentType = "title") {
        Text(
            stringResource(title),
            style = MaterialTheme.typography.titleMedium,
            modifier =
                Modifier
                    .widthIn(max = PageWidth)
                    .fillMaxWidth()
                    .padding(start = 16.dp, end = 16.dp, top = 16.dp, bottom = 4.dp)
                    .semantics { heading() },
        )
    }
    items(wishes, key = { it.id }, contentType = { "wish" }) { WishRow(it) }
}

@Composable
private fun WishRow(wish: PartyWish) {
    val context = LocalContext.current
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier.widthIn(max = PageWidth).fillMaxWidth().padding(start = 16.dp, end = 8.dp, top = 6.dp, bottom = 6.dp),
    ) {
        AsyncImage(
            model = wish.song.cover,
            contentDescription = null,
            contentScale = ContentScale.Crop,
            modifier = Modifier.size(52.dp).clip(RoundedCornerShape(ThumbnailCornerRadius)),
        )
        Column(Modifier.weight(1f)) {
            Text(wish.song.title, maxLines = 1, overflow = TextOverflow.Ellipsis, fontWeight = FontWeight.SemiBold)
            Text(
                wish.song.artist,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            val detail =
                listOfNotNull(
                    when (wish.state) {
                        WishState.PLAYING -> stringResource(R.string.resona_party_playing)
                        WishState.PLAYED -> stringResource(R.string.resona_party_played)
                        WishState.DECLINED -> stringResource(R.string.resona_party_declined)
                        WishState.REMOVED -> stringResource(R.string.resona_party_removed)
                        WishState.WAITING, WishState.QUEUED -> null
                    },
                    wish.guestName.takeIf { it.isNotEmpty() }?.let { stringResource(R.string.resona_party_from, it) },
                )
            if (detail.isNotEmpty()) {
                Text(
                    detail.joinToString(" · "),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        when (wish.state) {
            WishState.WAITING -> {
                PlainIconButton(
                    onClick = {
                        if (!PartyRequests.accept(wish.id)) {
                            Toast.makeText(context, R.string.resona_party_not_possible, Toast.LENGTH_SHORT).show()
                        }
                    },
                ) {
                    Icon(painterResource(R.drawable.check), stringResource(R.string.resona_party_accept, wish.song.title))
                }
                PlainIconButton(onClick = { PartyRequests.decline(wish.id) }) {
                    Icon(painterResource(R.drawable.close), stringResource(R.string.resona_party_decline, wish.song.title))
                }
            }
            WishState.QUEUED ->
                PlainIconButton(onClick = { PartyRequests.remove(wish.id) }) {
                    Icon(painterResource(R.drawable.close), stringResource(R.string.resona_party_remove, wish.song.title))
                }
            else -> {}
        }
    }
}
