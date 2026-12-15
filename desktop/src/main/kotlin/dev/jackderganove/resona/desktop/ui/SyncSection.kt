package dev.jackderganove.resona.desktop.ui

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.selection.SelectionContainer
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Computer
import androidx.compose.material.icons.filled.PhoneAndroid
import androidx.compose.material.icons.filled.TabletMac
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.Switch
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.google.zxing.BarcodeFormat
import com.google.zxing.EncodeHintType
import com.google.zxing.qrcode.QRCodeWriter
import dev.jackderganove.resona.desktop.sync.SyncHub
import dev.jackderganove.resona.sync.SyncCrypto
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import java.awt.image.BufferedImage
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle

fun qrImage(text: String, size: Int = 480): ImageBitmap {
    val m = QRCodeWriter().encode(text, BarcodeFormat.QR_CODE, size, size, mapOf(EncodeHintType.MARGIN to 2))
    val img = BufferedImage(m.width, m.height, BufferedImage.TYPE_INT_RGB)
    for (x in 0 until m.width) for (y in 0 until m.height) img.setRGB(x, y, if (m[x, y]) 0x000000 else 0xFFFFFF)
    return img.toComposeImageBitmap()
}

@Composable
fun SyncSection(model: AppModel, hub: SyncHub?) {
    val s = model.strings
    SectionTitle(s.syncTitle, Modifier.padding(top = 16.dp))
    if (hub == null) {
        Text(s.syncOff, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.padding(horizontal = 16.dp))
        return
    }
    val st by hub.state.collectAsState()
    val fmt = DateTimeFormatter.ofLocalizedDateTime(FormatStyle.SHORT).withLocale(s.locale)
    fun time(ms: Long) = Instant.ofEpochMilli(ms).atZone(ZoneId.systemDefault()).format(fmt)
    val toggleScope = rememberCoroutineScope()
    ListItem(
        headlineContent = { Text(s.syncSwitch) },
        supportingContent = {
            Text(listOfNotNull(st.lastSync?.let { s.syncLastAny(time(it)) }, s.syncSwitchHint.takeIf { !st.enabled }).joinToString("\n"))
        },
        trailingContent = { Switch(st.enabled, { on -> toggleScope.launch(Dispatchers.IO) { hub.setEnabled(on) } }) },
    )
    if (!st.enabled) {
        SyncLog(model, hub, st, ::time)
        return
    }
    Column(Modifier.padding(horizontal = 16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Text(
            if (st.running) s.syncRunning(st.host ?: "?", st.port) else s.syncNotRunning(st.error.orEmpty()),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        val pairing = st.pairing
        if (pairing == null) {
            FilledTonalButton(onClick = { hub.startPairing() }, enabled = st.running && st.host != null) { Text(s.syncPair) }
        } else {
            var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
            LaunchedEffect(pairing) {
                while (true) {
                    now = System.currentTimeMillis()
                    if (now > pairing.expiresAt) {
                        hub.cancelPairing()
                        break
                    }
                    delay(1_000)
                }
            }
            val qr = remember(pairing) { qrImage(pairing.link.toUri()) }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Image(qr, s.syncPair, Modifier.size(220.dp).clip(RoundedCornerShape(12.dp)))
                Spacer(Modifier.width(20.dp))
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text(s.syncPairHint)
                    SelectionContainer {
                        Text(
                            SyncCrypto.formatCode(pairing.code),
                            fontFamily = FontFamily.Monospace,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.SemiBold,
                            modifier = Modifier.background(MaterialTheme.colorScheme.surfaceContainerHighest, RoundedCornerShape(8.dp)).padding(horizontal = 12.dp, vertical = 6.dp),
                        )
                    }
                    Text(s.syncAddress(pairing.link.host, pairing.link.port), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    Text(s.syncExpires(((pairing.expiresAt - now) / 1000).coerceAtLeast(0)), color = MaterialTheme.colorScheme.onSurfaceVariant)
                    OutlinedButton(onClick = hub::cancelPairing) { Text(s.cancel) }
                }
            }
        }
        // pair with a code shown on another device (phone/iPad/other computer)
        var linkText by remember { mutableStateOf("") }
        var codeText by remember { mutableStateOf("") }
        val scope = rememberCoroutineScope()
        Text(s.syncPairWith, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
        Text(s.syncPairWithHint, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            OutlinedTextField(linkText, { linkText = it }, label = { Text(s.syncLinkLabel) }, singleLine = true, modifier = Modifier.width(320.dp).trackTextFocus(model))
            if (!linkText.trim().startsWith("resona-sync:")) {
                OutlinedTextField(codeText, { codeText = it }, label = { Text(s.syncCodeLabel) }, singleLine = true, modifier = Modifier.width(200.dp).trackTextFocus(model))
            }
            FilledTonalButton(
                enabled = !st.busy,
                onClick = {
                    scope.launch(Dispatchers.IO) {
                        if (hub.pairWith(linkText, codeText) == null) {
                            linkText = ""
                            codeText = ""
                        }
                    }
                },
            ) { Text(s.syncConnect) }
        }
        st.problem?.let { Text(s.syncProblem(it), color = MaterialTheme.colorScheme.error) }
        if (st.peers.isNotEmpty()) {
            OutlinedButton(enabled = !st.busy, onClick = { scope.launch(Dispatchers.IO) { hub.syncAllBlocking() } }) {
                Text(if (st.busy) s.syncBusy else s.syncNow)
            }
        }
        if (st.peers.isNotEmpty()) Text(s.syncPeers, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
        st.peers.forEach { p ->
            ListItem(
                leadingContent = {
                    Icon(
                        when (p.platform) {
                            "android" -> Icons.Filled.PhoneAndroid
                            "ipad" -> Icons.Filled.TabletMac
                            else -> Icons.Filled.Computer
                        },
                        null,
                    )
                },
                headlineContent = { Text(p.name) },
                supportingContent = {
                    val last = p.lastSync?.let { s.syncLast(Instant.ofEpochMilli(it).atZone(ZoneId.systemDefault()).format(fmt)) } ?: s.syncNever
                    Text(listOfNotNull(last, p.address, s.syncUnreachable.takeIf { p.id in st.unreachable }).joinToString(" · "))
                },
                trailingContent = {
                    var ask by androidx.compose.runtime.remember { androidx.compose.runtime.mutableStateOf(false) }
                    TextButton(onClick = { ask = true }) { Text(s.remove) }
                    if (ask) ConfirmDialog(s.confirmRemoveDevice(p.name), s.remove, s.cancel, onDismiss = { ask = false }) { ask = false; hub.unpair(p.id) }
                },
            )
        }
    }
    SyncLog(model, hub, st, ::time)
}

@Composable
private fun SyncLog(model: AppModel, hub: SyncHub, st: SyncHub.State, time: (Long) -> String) {
    val s = model.strings
    Column(Modifier.padding(horizontal = 16.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text(s.syncLogTitle, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            if (st.log.isNotEmpty()) TextButton(onClick = hub::clearLog) { Text(s.syncLogClear) }
        }
        if (st.log.isEmpty()) Text(s.syncLogEmpty, color = MaterialTheme.colorScheme.onSurfaceVariant)
        st.log.forEach { row ->
            val parts = row.detail.split('|')
            val text =
                when (row.kind) {
                    "sync" -> s.syncLogSync(parts.take(3).sumOf { it.toIntOrNull() ?: 0 }, parts.drop(3).sumOf { it.toIntOrNull() ?: 0 })
                    "served" -> s.syncLogServed(parts.sumOf { it.toIntOrNull() ?: 0 })
                    "paired" -> s.syncLogPaired
                    "removed" -> s.syncLogRemoved
                    "error" -> s.syncLogError(row.detail)
                    "conflict" -> {
                        val name = if (parts.getOrNull(0) == "like") model.songTitle(parts.getOrNull(2).orEmpty()) else parts.drop(3).joinToString("|")
                        s.syncLogConflict(parts.getOrNull(0).orEmpty(), parts.getOrNull(1).orEmpty(), name)
                    }
                    else -> row.detail
                }
            Row {
                Text(time(row.time) + " · " + row.peer, color = MaterialTheme.colorScheme.onSurfaceVariant, modifier = Modifier.width(220.dp))
                Text(text, color = if (row.kind == "conflict") MaterialTheme.colorScheme.tertiary else if (row.kind == "error") MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurface)
            }
        }
    }
}

/** Yes/no question before something that cannot be undone (delete playlist, remove device). */
@Composable
fun ConfirmDialog(
    text: String,
    confirm: String,
    cancel: String,
    onDismiss: () -> Unit,
    onConfirm: () -> Unit,
) {
    androidx.compose.material3.AlertDialog(
        onDismissRequest = onDismiss,
        text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text(confirm, color = MaterialTheme.colorScheme.error) } },
        dismissButton = { TextButton(onClick = onDismiss) { Text(cancel) } },
    )
}
