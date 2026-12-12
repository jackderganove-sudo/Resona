/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.autoeq

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.ResonaAutoEqProfileKey
import moe.rukamori.archivetune.constants.ResonaAutoEqStrengthKey
import moe.rukamori.archivetune.resona.AlertDialog
import moe.rukamori.archivetune.resona.speakers.OutputEq
import moe.rukamori.archivetune.utils.rememberPreference
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * EQ screen (round 16): AutoEq profile of the current output — manual search (bundle,
 * optionally online), strength 0–100 %, preamp shown, response curve. Stored in the EQ
 * preferences, so the per-device EQ of round 12 keeps it per output.
 */
@Composable
fun AutoEqCard(modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val scope = rememberCoroutineScope()
    val (line, setLine) = rememberPreference(ResonaAutoEqProfileKey, "")
    val (strength, setStrength) = rememberPreference(ResonaAutoEqStrengthKey, 100)
    val profile = remember(line) { AutoEqProfile.parseLine(line) }
    var query by remember { mutableStateOf("") }
    var results by remember { mutableStateOf<List<AutoEqProfile>>(emptyList()) }
    var online by remember { mutableStateOf<List<AutoEqLibrary.OnlineEntry>?>(null) }
    var loadingOnline by remember { mutableStateOf(false) }
    var sliderValue by remember(strength) { mutableFloatStateOf(strength.toFloat()) }

    LaunchedEffect(query) {
        online = null
        if (query.isBlank()) {
            results = emptyList()
            return@LaunchedEffect
        }
        delay(150)
        results = AutoEqLibrary.search(context, query).take(8)
    }

    fun choose(p: AutoEqProfile) {
        setLine(p.toLine())
        setStrength(100)
        query = ""
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = MaterialTheme.shapes.extraLarge,
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerLow),
    ) {
        Column(modifier = Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(stringResource(R.string.resona_autoeq_title), style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold)
            Text(
                stringResource(R.string.resona_autoeq_subtitle),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            if (profile == null) {
                Text(stringResource(R.string.resona_autoeq_none), style = MaterialTheme.typography.bodyLarge)
            } else {
                Text(
                    stringResource(R.string.resona_autoeq_source, profile.name, profile.source),
                    style = MaterialTheme.typography.bodyLarge,
                    fontWeight = FontWeight.Medium,
                )
                ResponseCurve(profile, sliderValue / 100.0, Modifier.fillMaxWidth().height(72.dp))
                Text(stringResource(R.string.resona_autoeq_strength, sliderValue.roundToInt()), style = MaterialTheme.typography.bodyMedium)
                Slider(
                    value = sliderValue,
                    onValueChange = { sliderValue = it },
                    onValueChangeFinished = { setStrength(sliderValue.roundToInt()) },
                    valueRange = 0f..100f,
                    steps = 19,
                )
                val preamp = remember(profile, strength) { AutoEqMath.preampDb(profile, strength / 100.0) }
                Text(
                    stringResource(R.string.resona_autoeq_preamp, "%.1f".format(preamp)),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                TextButton(onClick = { setLine("") }) {
                    Text(stringResource(R.string.resona_autoeq_remove), fontWeight = FontWeight.SemiBold)
                }
            }
            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                label = { Text(stringResource(R.string.resona_autoeq_search)) },
                singleLine = true,
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                modifier = Modifier.fillMaxWidth(),
            )
            results.forEach { p ->
                ResultRow(p.name, p.source) { choose(p) }
            }
            if (query.isNotBlank()) {
                val entries = online
                when {
                    loadingOnline -> CircularProgressIndicator(modifier = Modifier.padding(8.dp))
                    entries == null -> TextButton(onClick = {
                        loadingOnline = true
                        scope.launch {
                            online = AutoEqLibrary.searchOnline(query).take(12)
                            loadingOnline = false
                        }
                    }) { Text(stringResource(R.string.resona_autoeq_search_online)) }
                    entries.isEmpty() -> Text(
                        stringResource(R.string.resona_autoeq_online_none),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    else -> entries.forEach { entry ->
                        ResultRow(entry.name, entry.source) {
                            loadingOnline = true
                            scope.launch {
                                AutoEqLibrary.fetch(entry)?.let { choose(it) }
                                loadingOnline = false
                            }
                        }
                    }
                }
            }
            Text(
                stringResource(R.string.resona_autoeq_credit),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun ResultRow(name: String, source: String, onClick: () -> Unit) {
    Row(modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 8.dp)) {
        Column {
            Text(name, style = MaterialTheme.typography.bodyLarge, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(source, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }
    }
}

/** Combined response 20 Hz – 20 kHz (±12 dB) at the chosen strength. */
@Composable
private fun ResponseCurve(profile: AutoEqProfile, strength: Double, modifier: Modifier) {
    val points = remember(profile, strength) {
        val grid = AutoEqMath.frequencyGrid(perOctave = 6)
        grid.map { AutoEqMath.responseDb(profile, strength, it) }
    }
    val line = MaterialTheme.colorScheme.primary
    val axis = MaterialTheme.colorScheme.outlineVariant
    Canvas(modifier) {
        val mid = size.height / 2
        drawLine(axis, Offset(0f, mid), Offset(size.width, mid), strokeWidth = 1.dp.toPx())
        val range = maxOf(12.0, points.maxOf { abs(it) })
        val path = Path()
        points.forEachIndexed { i, db ->
            val x = size.width * i / (points.size - 1)
            val y = (mid - (db / range) * mid * 0.9).toFloat()
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, line, style = Stroke(width = 2.dp.toPx()))
    }
}

/** App-wide: "Use the AutoEq profile for <model>?" when a known headphone connects. */
@Composable
fun AutoEqSuggestionHost() {
    val suggestion by OutputEq.autoEqSuggestion.collectAsStateWithLifecycle()
    val s = suggestion ?: return
    AlertDialog(
        onDismissRequest = { OutputEq.answerAutoEqSuggestion(use = false) },
        title = { Text(stringResource(R.string.resona_autoeq_suggest_title)) },
        text = { Text(stringResource(R.string.resona_autoeq_suggest_text, s.profile.name, s.deviceName)) },
        confirmButton = {
            TextButton(onClick = { OutputEq.answerAutoEqSuggestion(use = true) }) { Text(stringResource(R.string.resona_autoeq_use)) }
        },
        dismissButton = {
            Row {
                TextButton(onClick = { OutputEq.answerAutoEqSuggestion(use = false, never = true) }) {
                    Text(stringResource(R.string.resona_autoeq_never))
                }
                TextButton(onClick = { OutputEq.answerAutoEqSuggestion(use = false) }) { Text(stringResource(R.string.resona_autoeq_not_now)) }
            }
        },
    )
}
