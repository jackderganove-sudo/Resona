package moe.rukamori.archivetune.resona.sync

import android.graphics.Bitmap
import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import moe.rukamori.archivetune.resona.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import moe.rukamori.archivetune.resona.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.navigation.NavController
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import dev.jackderganove.resona.sync.SyncCrypto
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.LocalDatabase
import moe.rukamori.archivetune.R
import java.text.DateFormat
import java.util.Date

object HomeSyncRoutes {
    const val SYNC = "settings/home_sync"
}

@Composable
private fun problemText(problem: HomeSync.Problem): String =
    stringResource(
        when (problem) {
            HomeSync.Problem.UNREACHABLE -> R.string.resona_sync_error_unreachable
            HomeSync.Problem.BAD_KEY -> R.string.resona_sync_error_key
            HomeSync.Problem.REJECTED -> R.string.resona_sync_error_rejected
            HomeSync.Problem.PROTOCOL -> R.string.resona_sync_error_protocol
            HomeSync.Problem.INPUT -> R.string.resona_sync_error_input
            HomeSync.Problem.OTHER -> R.string.resona_sync_error_other
            HomeSync.Problem.UNPAIRED -> R.string.resona_sync_log_rejected
        },
    )

internal fun qr(text: String): ImageBitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, 480, 480, mapOf(EncodeHintType.MARGIN to 1))
    val bmp = Bitmap.createBitmap(m.width, m.height, Bitmap.Config.RGB_565)
    for (x in 0 until m.width) for (y in 0 until m.height) bmp.setPixel(x, y, if (m[x, y]) 0xFF000000.toInt() else 0xFFFFFFFF.toInt())
    return bmp.asImageBitmap()
}

/** Round 19: Settings › Behavior › Home network sync (every device with every other). */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeSyncScreen(navController: NavController) {
    val context = LocalContext.current
    val database = LocalDatabase.current
    val scope = rememberCoroutineScope()
    remember { HomeSync.load(context, database) }
    val state by HomeSync.state.collectAsState()
    val pending by HomeSync.pendingLink.collectAsState()
    var link by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var inputError by remember { mutableStateOf(false) }
    val dateFormat = remember { DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT) }

    LaunchedEffect(pending) {
        pending?.let {
            link = it
            HomeSync.pendingLink.value = null
        }
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(stringResource(R.string.resona_sync_title)) },
                navigationIcon = {
                    IconButton(onClick = navController::navigateUp) {
                        Icon(painterResource(R.drawable.arrow_back), contentDescription = null)
                    }
                },
            )
        },
    ) { padding ->
        Column(
            modifier =
                Modifier
                    .fillMaxSize()
                    .padding(padding)
                    .verticalScroll(rememberScrollState())
                    .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(stringResource(R.string.resona_sync_intro), style = MaterialTheme.typography.bodyMedium)
            // switch + last sync (round 19 completion)
            Card(modifier = Modifier.fillMaxWidth()) {
                Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 12.dp), verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Text(stringResource(R.string.resona_sync_switch), style = MaterialTheme.typography.titleSmall)
                        Text(
                            state.lastSyncAny?.let { stringResource(R.string.resona_sync_last_any, dateFormat.format(Date(it))) }
                                ?: stringResource(R.string.resona_sync_never),
                            style = MaterialTheme.typography.bodySmall,
                        )
                        if (!state.enabled) Text(stringResource(R.string.resona_sync_switch_hint), style = MaterialTheme.typography.bodySmall)
                    }
                    Switch(checked = state.enabled, onCheckedChange = { HomeSync.setEnabled(context, database, it) })
                }
            }
            if (state.busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())

            // paired devices + sync button
            Text(stringResource(R.string.resona_sync_peers), style = MaterialTheme.typography.titleMedium)
            if (state.peers.isEmpty()) {
                Text(stringResource(R.string.resona_sync_no_peers), style = MaterialTheme.typography.bodySmall)
            }
            state.peers.forEach { p ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(Modifier.padding(start = 16.dp, top = 8.dp, bottom = 8.dp, end = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Text(p.name, style = MaterialTheme.typography.titleSmall)
                            val last =
                                p.lastSync?.let { stringResource(R.string.resona_sync_last, dateFormat.format(Date(it))) }
                                    ?: stringResource(R.string.resona_sync_never)
                            val unreachable = if (p.id in state.unreachable) stringResource(R.string.resona_sync_peer_unreachable) else null
                            Text(listOfNotNull(last, unreachable).joinToString(" · "), style = MaterialTheme.typography.bodySmall)
                        }
                        TextButton(enabled = !state.busy, onClick = { HomeSync.unpair(p.id) }) { Text(stringResource(R.string.resona_sync_remove)) }
                    }
                }
            }
            if (state.peers.isNotEmpty()) {
                Button(enabled = !state.busy, onClick = { scope.launch { HomeSync.syncNow(context, database) } }) {
                    Text(stringResource(if (state.busy) R.string.resona_sync_busy else R.string.resona_sync_now))
                }
                val sent = state.lastSent
                val received = state.lastReceived
                if (sent != null && received != null) {
                    Text(
                        stringResource(R.string.resona_sync_result, sent.events, received.events, received.likes, received.playlists),
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
            }
            state.problem?.let { Text(problemText(it), color = MaterialTheme.colorScheme.error) }

            // show a code for another device
            Text(stringResource(R.string.resona_sync_show_code), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            val pairing = state.pairing
            if (pairing == null) {
                FilledTonalButton(onClick = {
                    if (HomeSync.startPairing(context, database) == null) inputError = false
                }) { Text(stringResource(R.string.resona_sync_show_code)) }
                if (!state.listening || state.host == null) {
                    Text(stringResource(R.string.resona_sync_not_listening), style = MaterialTheme.typography.bodySmall)
                }
            } else {
                var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
                LaunchedEffect(pairing) {
                    while (true) {
                        now = System.currentTimeMillis()
                        if (now > pairing.expiresAt) {
                            HomeSync.cancelPairing()
                            break
                        }
                        delay(1_000)
                    }
                }
                val image = remember(pairing) { qr(pairing.link.toUri()) }
                Image(image, null, Modifier.size(220.dp).background(androidx.compose.ui.graphics.Color.White, RoundedCornerShape(8.dp)))
                Text(stringResource(R.string.resona_sync_show_code_hint), style = MaterialTheme.typography.bodySmall)
                SelectionContainer {
                    Text(SyncCrypto.formatCode(pairing.code), fontFamily = FontFamily.Monospace, fontSize = 26.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(stringResource(R.string.resona_sync_address, "${pairing.link.host}:${pairing.link.port}"), style = MaterialTheme.typography.bodySmall)
                val left = ((pairing.expiresAt - now) / 1000).coerceAtLeast(0)
                Text(stringResource(R.string.resona_sync_valid, (left / 60).toInt(), (left % 60).toInt()), style = MaterialTheme.typography.bodySmall)
                OutlinedButton(onClick = HomeSync::cancelPairing) { Text(stringResource(R.string.cancel)) }
            }

            // enter a code shown on another device
            Text(stringResource(R.string.resona_sync_pair_with), style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
            Text(stringResource(R.string.resona_sync_how), style = MaterialTheme.typography.bodySmall)
            OutlinedTextField(
                value = link,
                onValueChange = {
                    link = it
                    inputError = false
                },
                label = { Text(stringResource(R.string.resona_sync_link_label)) },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            if (!link.trim().startsWith("resona-sync:")) {
                OutlinedTextField(
                    value = code,
                    onValueChange = {
                        code = it
                        inputError = false
                    },
                    label = { Text(stringResource(R.string.resona_sync_code_label)) },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(capitalization = KeyboardCapitalization.Characters),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            if (inputError) Text(stringResource(R.string.resona_sync_error_input), color = MaterialTheme.colorScheme.error)
            Button(
                enabled = !state.busy,
                onClick = {
                    val parsed = HomeSync.parseInput(link, code)
                    if (parsed == null) {
                        inputError = true
                    } else {
                        scope.launch {
                            if (!state.enabled) HomeSync.setEnabled(context, database, true)
                            if (HomeSync.pair(context, database, parsed) == null) {
                                link = ""
                                code = ""
                            }
                        }
                    }
                },
            ) { Text(stringResource(R.string.resona_sync_pair)) }

            // log: rounds, failures, merged conflicts
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(stringResource(R.string.resona_sync_log), style = MaterialTheme.typography.titleMedium, modifier = Modifier.weight(1f))
                if (state.log.isNotEmpty()) TextButton(onClick = HomeSync::clearLog) { Text(stringResource(R.string.resona_sync_log_clear)) }
            }
            if (state.log.isEmpty()) Text(stringResource(R.string.resona_sync_log_empty), style = MaterialTheme.typography.bodySmall)
            state.log.forEach { row -> SyncLogRow(row, dateFormat) }
        }
    }
}


@Composable
private fun SyncLogRow(
    row: AndroidSyncStore.LogRow,
    dateFormat: DateFormat,
) {
    val parts = row.detail.split('|')
    val text =
        when (row.kind) {
            "sync" ->
                stringResource(
                    R.string.resona_sync_log_sync,
                    parts.take(3).sumOf { it.toIntOrNull() ?: 0 },
                    parts.drop(3).sumOf { it.toIntOrNull() ?: 0 },
                )
            "served" -> stringResource(R.string.resona_sync_log_served, parts.sumOf { it.toIntOrNull() ?: 0 })
            "error" ->
                stringResource(
                    when (row.detail) {
                        "UNREACHABLE" -> R.string.resona_sync_error_unreachable
                        "BAD_KEY", "REJECTED" -> R.string.resona_sync_log_rejected
                        else -> R.string.resona_sync_error_other
                    },
                )
            "conflict" -> {
                val kind = parts.getOrNull(0)
                val resolution = parts.getOrNull(1)
                val name = if (kind == "like") remember(row) { HomeSync.songTitle(parts.getOrNull(2).orEmpty()) } else parts.drop(3).joinToString("|")
                stringResource(
                    when {
                        kind == "playlist" && resolution == "kept" -> R.string.resona_sync_conflict_kept
                        kind == "playlist" -> R.string.resona_sync_conflict_merged
                        resolution == "liked" -> R.string.resona_sync_conflict_liked
                        else -> R.string.resona_sync_conflict_unliked
                    },
                    name,
                )
            }
            else -> row.detail
        }
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(dateFormat.format(Date(row.time)) + " · " + row.peer, style = MaterialTheme.typography.labelSmall)
        Text(
            text,
            style = MaterialTheme.typography.bodySmall,
            color =
                when (row.kind) {
                    "conflict" -> MaterialTheme.colorScheme.tertiary
                    "error" -> MaterialTheme.colorScheme.error
                    else -> MaterialTheme.colorScheme.onSurface
                },
        )
    }
}
