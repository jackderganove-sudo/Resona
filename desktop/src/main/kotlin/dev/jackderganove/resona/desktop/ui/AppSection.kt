package dev.jackderganove.resona.desktop.ui

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Image
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.SystemUpdate
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.foundation.TooltipArea
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.toComposeImageBitmap
import androidx.compose.ui.unit.dp
import dev.jackderganove.resona.desktop.system.AppIcons
import dev.jackderganove.resona.desktop.system.Platform
import dev.jackderganove.resona.desktop.system.UpdateCheck

/** Banner at the top of the window when a newer desktop release exists (never forced). */
@Composable
fun UpdateBanner(model: AppModel) {
    val u = model.update ?: return
    val s = model.strings
    Surface(color = MaterialTheme.colorScheme.primaryContainer, modifier = Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 16.dp, vertical = 6.dp), verticalAlignment = Alignment.CenterVertically) {
            Icon(Icons.Filled.SystemUpdate, null)
            Spacer(Modifier.width(10.dp))
            Text(s.t("Resona Desktop ${u.version} ist da.", "Resona Desktop ${u.version} is available."), Modifier.weight(1f))
            TextButton(onClick = { UpdateCheck.openInBrowser(u.url) }) { Text(s.t("Ansehen", "View")) }
            TextButton(onClick = model::dismissUpdate) { Text(s.t("Später", "Later")) }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class, androidx.compose.foundation.ExperimentalFoundationApi::class)
@Composable
fun AppSection(model: AppModel) {
    val s = model.strings
    Column {
        SectionTitle(s.t("Darstellung", "Appearance"), Modifier.padding(top = 16.dp))
        Text(
            s.t("App-Icon (Startmenü, Dock, Fenster)", "App icon (launcher, dock, window)"),
            style = MaterialTheme.typography.titleSmall,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 6.dp),
        )
        FlowRow(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            for (icon in AppIcons.all) {
                val bmp = remember(icon.Id) { AppIcons.svg(icon.Id)?.let { org.jetbrains.skia.Image.makeFromEncoded(AppIcons.renderPng(it, 96)).toComposeImageBitmap() } }
                val selected = model.appIcon == icon.Id
                TooltipArea(tooltip = { Surface(shape = RoundedCornerShape(6.dp), tonalElevation = 4.dp) { Text(icon.Name, Modifier.padding(6.dp)) } }) {
                    if (bmp != null) {
                        Image(
                            bmp,
                            icon.Name,
                            Modifier
                                .size(56.dp)
                                .clip(RoundedCornerShape(14.dp))
                                .then(if (selected) Modifier.border(BorderStroke(3.dp, MaterialTheme.colorScheme.primary), RoundedCornerShape(14.dp)) else Modifier)
                                .clickable { model.changeAppIcon(icon.Id) },
                        )
                    }
                }
            }
        }
        Text(
            if (Platform.isMac) s.t("Gilt für das Dock, solange Resona läuft.", "Applies to the Dock while Resona is running.") else s.t("Unter Linux gilt das Icon für deinen Benutzer (~/.local/share/icons).", "On Linux the icon applies to your user (~/.local/share/icons)."),
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
        )
        if (!Platform.isMac) {
            Text(s.t("Skalierung (HiDPI)", "Scaling (HiDPI)"), style = MaterialTheme.typography.titleSmall, modifier = Modifier.padding(start = 16.dp, top = 12.dp))
            Row(Modifier.padding(horizontal = 16.dp), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                for (v in listOf("auto", "1", "1.25", "1.5", "1.75", "2")) {
                    FilterChip(selected = model.scaleSetting == v, onClick = { model.changeScale(v) }, label = { Text(if (v == "auto") s.t("Automatisch", "Automatic") else "${v}×") })
                }
            }
            Text(
                s.t("Wirkt beim nächsten Start. Automatisch: GDK_SCALE bzw. Hyprland-Monitor (mit xwayland:force_zero_scaling).", "Applies on next start. Automatic: GDK_SCALE or the Hyprland monitor (with xwayland:force_zero_scaling)."),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(horizontal = 16.dp, vertical = 4.dp),
            )
        }
        ListItem(
            headlineContent = { Text(s.t("Nach Updates suchen", "Check for updates")) },
            supportingContent = { Text(s.t("Zeigt einen Hinweis, wenn auf GitHub eine neue Version liegt. Installiert nichts von selbst.", "Shows a hint when GitHub has a new version. Never installs anything by itself.")) },
            trailingContent = { Switch(checked = model.updateCheck, onCheckedChange = model::changeUpdateCheck) },
        )
    }
}
