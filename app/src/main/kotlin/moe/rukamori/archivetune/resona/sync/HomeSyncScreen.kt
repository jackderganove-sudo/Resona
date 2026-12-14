package moe.rukamori.archivetune.resona.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.input.KeyboardCapitalization
import androidx.compose.ui.unit.dp
import androidx.navigation.NavController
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
            HomeSync.Problem.OTHER -> R.string.resona_sync_error_other
        },
    )

/** Round 19 point 3: Settings › Behavior › Home network sync. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun HomeSyncScreen(navController: NavController) {
    val context = LocalContext.current
    val database = LocalDatabase.current
    val scope = rememberCoroutineScope()
    remember { HomeSync.load(context) }
    val state by HomeSync.state.collectAsState()
    val pending by HomeSync.pendingLink.collectAsState()
    var link by rememberSaveable { mutableStateOf("") }
    var code by rememberSaveable { mutableStateOf("") }
    var inputError by remember { mutableStateOf(false) }
    var confirmUnpair by remember { mutableStateOf(false) }

    LaunchedEffect(pending) {
        pending?.let {
            link = it
            HomeSync.pendingLink.value = null
        }
    }

    if (confirmUnpair) {
        AlertDialog(
            onDismissRequest = { confirmUnpair = false },
            title = { Text(stringResource(R.string.resona_sync_unpair)) },
            text = { Text(stringResource(R.string.resona_sync_unpair_text)) },
            confirmButton = {
                TextButton(onClick = {
                    confirmUnpair = false
                    HomeSync.unpair(context)
                }) { Text(stringResource(R.string.resona_sync_unpair)) }
            },
            dismissButton = { TextButton(onClick = { confirmUnpair = false }) { Text(stringResource(R.string.cancel)) } },
        )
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
            if (state.busy) LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            val hub = state.hub
            if (hub == null) {
                Text(stringResource(R.string.resona_sync_how), style = MaterialTheme.typography.bodyMedium)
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
                state.problem?.let { Text(problemText(it), color = MaterialTheme.colorScheme.error) }
                Button(
                    enabled = !state.busy,
                    onClick = {
                        val parsed = HomeSync.parseInput(link, code)
                        if (parsed == null) {
                            inputError = true
                        } else {
                            scope.launch { HomeSync.pair(context, database, parsed) }
                        }
                    },
                ) { Text(stringResource(R.string.resona_sync_pair)) }
            } else {
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                        Text(stringResource(R.string.resona_sync_paired_with, hub.name.ifBlank { hub.host }), style = MaterialTheme.typography.titleMedium)
                        Text(stringResource(R.string.resona_sync_address, "${hub.host}:${hub.port}"), style = MaterialTheme.typography.bodySmall)
                        Text(
                            if (state.lastSyncAt > 0) {
                                stringResource(R.string.resona_sync_last, DateFormat.getDateTimeInstance(DateFormat.MEDIUM, DateFormat.SHORT).format(Date(state.lastSyncAt)))
                            } else {
                                stringResource(R.string.resona_sync_never)
                            },
                            style = MaterialTheme.typography.bodySmall,
                        )
                        val sent = state.lastSent
                        val received = state.lastReceived
                        if (sent != null && received != null) {
                            Text(
                                stringResource(R.string.resona_sync_result, sent.events, received.events, received.likes, received.playlists),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }
                    }
                }
                state.problem?.let { Text(problemText(it), color = MaterialTheme.colorScheme.error) }
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    Button(enabled = !state.busy, onClick = { scope.launch { HomeSync.syncNow(context, database) } }) {
                        Text(stringResource(if (state.busy) R.string.resona_sync_busy else R.string.resona_sync_now))
                    }
                    OutlinedButton(enabled = !state.busy, onClick = { confirmUnpair = true }) {
                        Text(stringResource(R.string.resona_sync_unpair))
                    }
                }
            }
        }
    }
}
