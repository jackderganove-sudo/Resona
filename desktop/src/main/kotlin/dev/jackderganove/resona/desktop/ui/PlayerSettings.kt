package dev.jackderganove.resona.desktop.ui

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.FilterChip
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.jackderganove.resona.desktop.system.Platform

/** Settings for playback, lyrics, look (glass/colours), sources and history import. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun PlayerSettingsSection(model: AppModel) {
    val s = model.strings
    val st by model.player.state.collectAsState()
    Column {
        SectionTitle(s.t("Wiedergabe", "Playback"), Modifier.padding(top = 16.dp))
        ListItem(
            headlineContent = { Text(s.t("Überblenden", "Crossfade") + if (st.crossfadeS > 0) " · ${st.crossfadeS} s" else " · " + s.t("aus", "off")) },
            supportingContent = { Slider(st.crossfadeS.toFloat(), { model.player.setCrossfade(it.toInt()) }, valueRange = 0f..12f, steps = 11, modifier = Modifier.width(320.dp)) },
        )
        var pulse by remember { mutableStateOf(model.settings.bool("player.pulse", true)) }
        ListItem(
            headlineContent = { Text(s.t("Cover-Puls im Player", "Cover pulse in the player")) },
            supportingContent = { Text(s.t("Das Cover pulsiert mit dem Pegel der Musik.", "The cover pulses with the music level.")) },
            trailingContent = { Switch(pulse, { pulse = it; model.settings.setBool("player.pulse", it) }) },
        )

        SectionTitle(s.t("Songtexte", "Lyrics"), Modifier.padding(top = 16.dp))
        Text(s.t("Wort-Animation", "Word animation"), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp))
        Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for ((k, label) in listOf("fill" to s.t("Füllen", "Fill"), "glow" to "Glow", "bounce" to "Bounce", "wave" to s.t("Welle", "Wave"))) {
                FilterChip(model.lyricsStyle == k, { model.changeLyricsStyle(k) }, label = { Text(label) })
            }
        }
        ListItem(
            headlineContent = { Text(s.t("Tiefen-Blur", "Depth blur")) },
            supportingContent = { Text(s.t("Zeilen weiter weg von der aktuellen werden unscharf.", "Lines further from the current one get blurred.")) },
            trailingContent = { Switch(model.depthBlur, model::changeDepthBlur) },
        )
        ListItem(
            headlineContent = { Text(s.t("Schriftgröße", "Text size") + " · ${model.lyricsSize}") },
            supportingContent = { Slider(model.lyricsSize.toFloat(), { model.changeLyricsSize(it.toInt()) }, valueRange = 18f..48f, modifier = Modifier.width(320.dp)) },
        )
        Text(s.t("Anbieter (parallel gefragt, beste Synchronisierung gewinnt)", "Providers (asked in parallel, best sync wins)"), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, top = 4.dp))
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (p in model.lyricsService.providers) {
                var on by remember(p.id) { mutableStateOf(model.lyricsService.enabled(p.id)) }
                FilterChip(on, { on = !on; model.lyricsService.setEnabled(p.id, on) }, label = { Text(p.name) })
            }
        }

        if (!Platform.isMac) {
            SectionTitle(s.t("Aussehen unter Hyprland", "Look on Hyprland"), Modifier.padding(top = 16.dp))
            ListItem(
                headlineContent = { Text(s.t("Glas-Look (transparentes Fenster)", "Glass look (transparent window)")) },
                supportingContent = {
                    Text(
                        s.t(
                            "Der Fensterhintergrund wird durchsichtig, Hyprlands Blur scheint durch. Dazu in hyprland.conf: windowrule = opacity 0.999, class:^(resona)$. Wirkt nach Neustart.",
                            "The window background becomes see-through and Hyprland's blur shows. In hyprland.conf: windowrule = opacity 0.999, class:^(resona)$. Applies after restart.",
                        ),
                    )
                },
                trailingContent = { Switch(model.glassSetting, model::changeGlass) },
            )
            val found = remember { SystemColors.files().firstOrNull { it.isFile }?.path }
            ListItem(
                headlineContent = { Text(s.t("Farben von Caelestia/Matugen", "Colours from Caelestia/Matugen")) },
                supportingContent = { Text(found ?: s.t("Keine Farbdatei gefunden (~/.local/state/caelestia/scheme.json oder ~/.config/resona/colors.json).", "No colour file found (~/.local/state/caelestia/scheme.json or ~/.config/resona/colors.json).")) },
                trailingContent = { Switch(model.systemColors, model::changeSystemColors, enabled = found != null) },
            )
        }

        SectionTitle(s.t("Quellen und Verlauf", "Sources and history"), Modifier.padding(top = 16.dp))
        var sources by remember { mutableStateOf(model.settings.bool("sources.enabled", true)) }
        ListItem(
            headlineContent = { Text(s.t("SoundCloud und Mixcloud in der Suche", "SoundCloud and Mixcloud in search")) },
            trailingContent = { Switch(sources, { sources = it; model.settings.setBool("sources.enabled", it) }) },
        )
        Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            TextButton(onClick = { model.navigate(Screen.Import) }) { Text(s.t("Verlauf importieren (Last.fm, Spotify, YouTube) …", "Import history (Last.fm, Spotify, YouTube) …")) }
        }
    }
}
