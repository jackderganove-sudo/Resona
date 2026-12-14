package dev.jackderganove.resona.desktop.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** Dark Resona palette (violet like the default app icon). */
private val ResonaDark =
    darkColorScheme(
        primary = Color(0xFFB9A3FF),
        onPrimary = Color(0xFF2A1260),
        primaryContainer = Color(0xFF4A2D8F),
        onPrimaryContainer = Color(0xFFE9DDFF),
        secondary = Color(0xFFCBC2DB),
        background = Color(0xFF16121F),
        onBackground = Color(0xFFE7E0EC),
        surface = Color(0xFF16121F),
        onSurface = Color(0xFFE7E0EC),
        surfaceVariant = Color(0xFF2B2537),
        onSurfaceVariant = Color(0xFFCAC4D0),
        surfaceContainer = Color(0xFF1F1A2A),
        surfaceContainerHigh = Color(0xFF282233),
        surfaceContainerHighest = Color(0xFF332C3F),
        outline = Color(0xFF938F99),
        error = Color(0xFFFFB4AB),
    )

@Composable
fun ResonaTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = ResonaDark, content = content)
}
