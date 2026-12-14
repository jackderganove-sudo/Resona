package dev.jackderganove.resona.desktop.ui

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bedtime
import androidx.compose.material.icons.filled.Equalizer
import androidx.compose.material.icons.filled.FastForward
import androidx.compose.material.icons.filled.Speaker
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.ui.focus.onFocusChanged
import androidx.compose.ui.layout.layout
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.jackderganove.resona.desktop.audio.AutoEqBundle
import dev.jackderganove.resona.desktop.audio.EqSetting
import dev.jackderganove.resona.desktop.audio.Tempo
import kotlinx.coroutines.launch
import java.util.Locale

/** Drop, speed/pitch, sleep timer, output device and EQ buttons (player view and player bar). */
@Composable
fun PlayerExtras(model: AppModel, light: Boolean = false) {
    val st by model.player.state.collectAsState()
    val s = model.strings
    val tint = if (light) Color.White else LocalContentColor.current
    val accent = if (light) Color(0xFFFFE7A0) else MaterialTheme.colorScheme.primary
    var speedOpen by remember { mutableStateOf(false) }
    var sleepOpen by remember { mutableStateOf(false) }
    var outOpen by remember { mutableStateOf(false) }
    var eqOpen by remember { mutableStateOf(false) }
    val scope = rememberCoroutineScope()
    Row(verticalAlignment = Alignment.CenterVertically) {
        IconButton(onClick = { model.player.jumpToDrop() }, enabled = st.dropS != null) {
            Icon(Icons.Filled.FastForward, s.t("Zum Drop springen", "Jump to the drop"), tint = if (st.dropS != null) tint else tint.copy(alpha = 0.35f))
        }
        Box {
            IconButton(onClick = { speedOpen = true }) { Icon(Icons.Filled.Speed, s.t("Tempo und Tonhöhe", "Speed and pitch"), tint = if (st.tempo.isDefault) tint else accent) }
            DropdownMenu(speedOpen, onDismissRequest = { speedOpen = false }) { TempoPanel(model) }
        }
        Box {
            IconButton(onClick = { sleepOpen = true }) { Icon(Icons.Filled.Bedtime, s.t("Schlaf-Timer", "Sleep timer"), tint = if (st.sleep != null) accent else tint) }
            DropdownMenu(sleepOpen, onDismissRequest = { sleepOpen = false }) {
                st.sleep?.let { sl ->
                    val label = if (sl.endOfTrack) s.t("Endet nach diesem Song", "Ends after this song") else s.t("Endet um ", "Ends at ") + java.time.format.DateTimeFormatter.ofPattern("HH:mm").format(java.time.Instant.ofEpochMilli(sl.endsAtMs!!).atZone(java.time.ZoneId.systemDefault()))
                    DropdownMenuItem(text = { Text(label) }, onClick = {}, enabled = false)
                    DropdownMenuItem(text = { Text(s.t("Timer aus", "Timer off")) }, onClick = { model.player.setSleep(0); sleepOpen = false })
                }
                for (m in listOf(5, 15, 30, 45, 60, 90)) {
                    DropdownMenuItem(text = { Text("$m min") }, onClick = { model.player.setSleep(m); sleepOpen = false })
                }
                DropdownMenuItem(text = { Text(s.t("Ende des Songs", "End of song")) }, onClick = { model.player.setSleep(0, endOfTrack = true); sleepOpen = false })
            }
        }
        Box {
            IconButton(onClick = { outOpen = true; scope.launch { model.player.refreshOutputs() } }) { Icon(Icons.Filled.Speaker, s.t("Ausgabegerät", "Output device"), tint = if (st.output == "auto") tint else accent) }
            DropdownMenu(outOpen, onDismissRequest = { outOpen = false }) {
                for (d in st.outputs) {
                    DropdownMenuItem(
                        text = { Text((if (d.isAuto) s.t("Systemstandard", "System default") else d.description) + if (d.name == st.output) "  ✓" else "") },
                        onClick = { model.player.selectOutput(d.name); outOpen = false },
                    )
                }
                if (st.outputs.size <= 1) DropdownMenuItem(text = { Text(s.t("Keine weiteren Geräte gefunden", "No other devices found")) }, onClick = {}, enabled = false)
            }
        }
        IconButton(onClick = { eqOpen = true }) { Icon(Icons.Filled.Equalizer, "EQ", tint = if (st.eq.isFlat) tint else accent) }
    }
    if (eqOpen) EqDialog(model) { eqOpen = false }
}

@Composable
private fun TempoPanel(model: AppModel) {
    val st by model.player.state.collectAsState()
    val s = model.strings
    Column(Modifier.width(300.dp).padding(14.dp)) {
        Text(s.t("Tempo", "Speed") + "  " + String.format(Locale.ROOT, "%.2f×", st.tempo.speed))
        Slider(value = st.tempo.speed.toFloat(), onValueChange = { model.player.setTempo(st.tempo.copy(speed = (Math.round(it * 20) / 20.0))) }, valueRange = 0.5f..2f, steps = 29)
        Text(s.t("Tonhöhe", "Pitch") + "  " + String.format(Locale.ROOT, "%+.1f", 12 * Math.log(st.tempo.pitch) / Math.log(2.0)) + s.t(" Halbtöne", " semitones"))
        Slider(
            value = (12 * Math.log(st.tempo.pitch) / Math.log(2.0)).toFloat(),
            onValueChange = { model.player.setTempo(st.tempo.copy(pitch = Math.pow(2.0, Math.round(it * 2) / 2.0 / 12))) },
            valueRange = -6f..6f,
            steps = 23,
        )
        if (!model.player.rubberband && st.tempo.pitch != 1.0) {
            Text(s.t("mpv ohne rubberband: Tonhöhe ändert das Tempo mit.", "mpv without rubberband: pitch also changes speed."), style = MaterialTheme.typography.bodySmall)
        }
        TextButton(onClick = { model.player.setTempo(Tempo()) }) { Text(s.t("Zurücksetzen", "Reset")) }
    }
}

@Composable
fun EqDialog(model: AppModel, onDismiss: () -> Unit) {
    val st by model.player.state.collectAsState()
    val s = model.strings
    val eq = st.eq
    var search by remember { mutableStateOf("") }
    val results = remember(search) { if (search.length >= 2) AutoEqBundle.search(search).take(30) else emptyList() }
    AlertDialog(
        onDismissRequest = onDismiss,
        confirmButton = { TextButton(onClick = onDismiss) { Text("OK") } },
        title = { Text("Equalizer · " + model.player.currentOutputName()) },
        text = {
            Column(Modifier.width(560.dp)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(s.t("An", "On"), Modifier.weight(1f))
                    Switch(checked = eq.enabled, onCheckedChange = { model.player.setEq(eq.copy(enabled = it)) })
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(s.t("Gleich für alle Ausgabegeräte", "Same for all outputs"), Modifier.weight(1f))
                    val same = model.player.let { it.state.value; model.eqSameForAll }
                    Switch(checked = same, onCheckedChange = { model.changeEqSameForAll(it) })
                }
                Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                    for ((k, v) in EqSetting.PRESETS) {
                        FilterChip(selected = eq.bandsDb == v, onClick = { model.player.setEq(eq.copy(enabled = true, bandsDb = v)) }, label = { Text(presetName(model, k)) })
                    }
                }
                Row(Modifier.fillMaxWidth().height(170.dp).padding(top = 8.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    EqSetting.BANDS.forEachIndexed { i, f ->
                        Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.width(48.dp)) {
                            Text(String.format(Locale.ROOT, "%+.0f", eq.bandsDb[i]), style = MaterialTheme.typography.bodySmall)
                            VerticalSlider(eq.bandsDb[i].toFloat(), -12f, 12f, Modifier.weight(1f)) { v ->
                                val b = eq.bandsDb.toMutableList().also { it[i] = Math.round(v * 2) / 2.0 }
                                model.player.setEq(eq.copy(enabled = true, bandsDb = b))
                            }
                            Text(if (f >= 1000) "${(f / 1000).toInt()}k" else "${f.toInt()}", style = MaterialTheme.typography.bodySmall)
                        }
                    }
                }
                Text("Preamp " + String.format(Locale.ROOT, "%+.1f dB", eq.preampDb), Modifier.padding(top = 6.dp))
                Slider(eq.preampDb.toFloat(), { model.player.setEq(eq.copy(preampDb = Math.round(it * 2) / 2.0)) }, valueRange = -12f..6f)
                Text("AutoEq", style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(top = 6.dp))
                val profile = eq.profile
                if (profile != null) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text(profile.name + " (" + profile.source + ")", Modifier.weight(1f), maxLines = 1, overflow = TextOverflow.Ellipsis)
                        TextButton(onClick = { model.player.setEq(eq.copy(autoEq = null)) }) { Text(s.t("Entfernen", "Remove")) }
                    }
                    Text(s.t("Stärke ", "Strength ") + "${(eq.autoEqStrength * 100).toInt()} %")
                    Slider(eq.autoEqStrength.toFloat(), { model.player.setEq(eq.copy(autoEqStrength = it.toDouble())) })
                }
                OutlinedTextField(search, { search = it }, label = { Text(s.t("Kopfhörer-Modell suchen", "Search headphone model")) }, singleLine = true, modifier = Modifier.fillMaxWidth().trackTextFocus(model))
                LazyColumn(Modifier.heightIn(max = 160.dp)) {
                    items(results) { p ->
                        Text(
                            p.name + " · " + p.source,
                            Modifier.fillMaxWidth().clickable {
                                model.player.setEq(eq.copy(enabled = true, autoEq = p.toLine(), autoEqStrength = 1.0))
                                search = ""
                            }.padding(6.dp),
                        )
                    }
                }
            }
        },
    )
}

private fun presetName(model: AppModel, k: String) =
    when (k) {
        "flat" -> model.strings.t("Neutral", "Flat")
        "bass" -> "Bass"
        "treble" -> model.strings.t("Höhen", "Treble")
        "vocal" -> model.strings.t("Stimme", "Vocal")
        "loudness" -> "Loudness"
        else -> model.strings.t("Elektronisch", "Electronic")
    }

/** A slider turned upright (Compose has no vertical Material slider). */
@Composable
private fun VerticalSlider(value: Float, min: Float, max: Float, modifier: Modifier, onChange: (Float) -> Unit) {
    androidx.compose.foundation.layout.BoxWithConstraints(modifier, contentAlignment = Alignment.Center) {
        val h = maxHeight
        Slider(
            value = value,
            onValueChange = onChange,
            valueRange = min..max,
            modifier =
                Modifier
                    .width(h)
                    .graphicsLayerRotate(),
        )
    }
}

private fun Modifier.graphicsLayerRotate(): Modifier =
    this.then(
        Modifier.layout { measurable, constraints ->
            val p = measurable.measure(constraints.copy(minWidth = constraints.maxHeight, maxWidth = constraints.maxHeight, minHeight = 0, maxHeight = constraints.maxWidth))
            layout(p.height, p.width) { p.placeWithLayer(-(p.width - p.height) / 2, (p.width - p.height) / 2) { rotationZ = -90f } }
        },
    )

/** Card shown when a headphone with an AutoEq profile is the output (Android: connect prompt). */
@Composable
fun AutoEqSuggestionCard(model: AppModel) {
    val st by model.player.state.collectAsState()
    val sug = st.autoEqSuggestion ?: return
    val s = model.strings
    Card(Modifier.padding(12.dp)) {
        Column(Modifier.padding(14.dp)) {
            Text(s.t("AutoEq-Profil für „${sug.deviceName}“ verwenden?", "Use AutoEq profile for \"${sug.deviceName}\"?"), style = MaterialTheme.typography.titleSmall)
            Text(sug.profile.name + " · " + sug.profile.source, style = MaterialTheme.typography.bodySmall)
            Spacer(Modifier.height(6.dp))
            Row {
                TextButton(onClick = { model.player.answerAutoEq(true) }) { Text(s.t("Verwenden", "Use")) }
                TextButton(onClick = { model.player.answerAutoEq(false) }) { Text(s.t("Nicht jetzt", "Not now")) }
                TextButton(onClick = { model.player.answerAutoEq(false, never = true) }) { Text(s.t("Nie für dieses Gerät", "Never for this device")) }
            }
        }
    }
}

/** Floating AutoEq suggestion at the bottom right of the main window. */
@Composable
fun AutoEqSuggestionCardHost(model: AppModel) {
    androidx.compose.foundation.layout.Box(androidx.compose.ui.Modifier.fillMaxSize(), contentAlignment = Alignment.BottomEnd) {
        androidx.compose.foundation.layout.Box(Modifier.padding(bottom = 96.dp)) { AutoEqSuggestionCard(model) }
    }
}

/** Marks [model] as "typing" while this text field has focus (see handleKey in Main.kt). */
fun Modifier.trackTextFocus(model: AppModel): Modifier = this.then(Modifier.onFocusChanged { model.textFocused = it.isFocused })
