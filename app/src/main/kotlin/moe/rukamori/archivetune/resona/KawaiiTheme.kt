/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona

import androidx.annotation.DrawableRes
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.height
import androidx.compose.material3.ColorScheme
import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.SwitchColors
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.getValue
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.datastore.preferences.core.MutablePreferences
import androidx.datastore.preferences.core.Preferences
import moe.rukamori.archivetune.LocalAnimationsDisabled
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.constants.ResonaKawaiiThemeFromIconKey
import moe.rukamori.archivetune.constants.ResonaKawaiiThemeKey
import moe.rukamori.archivetune.constants.ResonaViceThemeFromIconKey
import moe.rukamori.archivetune.constants.ResonaViceThemeKey

/**
 * Resona "Kawaii" theme: fixed pastel colours (pink, baby blue, mint) and sleeping animals next to
 * the headings and on empty pages. Emil, 28.12.2026, for his sister: only colours and animals, the
 * layout and the player stay as they are ([PlayerColors]).
 */
object KawaiiTheme {
    /** App icon id that turns the theme on when chosen ("Hündchen"). */
    const val ICON_ID = "theme-dog"

    private val light =
        lightColorScheme(
            primary = Color(0xFFA6447B),
            onPrimary = Color.White,
            primaryContainer = Color(0xFFFFD3E6),
            onPrimaryContainer = Color(0xFF5A1E42),
            inversePrimary = Color(0xFFFFB7D5),
            secondary = Color(0xFF52659F),
            onSecondary = Color.White,
            secondaryContainer = Color(0xFFD6E6FF),
            onSecondaryContainer = Color(0xFF26375F),
            tertiary = Color(0xFF2F7560),
            onTertiary = Color.White,
            tertiaryContainer = Color(0xFFCBF3E2),
            onTertiaryContainer = Color(0xFF11493A),
            background = Color(0xFFFFF6FA),
            onBackground = Color(0xFF4A3348),
            surface = Color(0xFFFFF6FA),
            onSurface = Color(0xFF4A3348),
            surfaceVariant = Color(0xFFF5DFEB),
            onSurfaceVariant = Color(0xFF75566D),
            surfaceTint = Color(0xFFA6447B),
            inverseSurface = Color(0xFF4A3348),
            inverseOnSurface = Color(0xFFFFEDF5),
            outline = Color(0xFFA5859B),
            outlineVariant = Color(0xFFEBCFDF),
            surfaceBright = Color(0xFFFFF6FA),
            surfaceDim = Color(0xFFEFD9E5),
            surfaceContainerLowest = Color.White,
            surfaceContainerLow = Color(0xFFFFEFF6),
            surfaceContainer = Color(0xFFFCE8F2),
            surfaceContainerHigh = Color(0xFFF8E2EE),
            surfaceContainerHighest = Color(0xFFF3DAE8),
        )

    /** Not white pastel at night: a soft violet dusk with the same pastels on top. */
    private val dark =
        darkColorScheme(
            primary = Color(0xFFFFB7D5),
            onPrimary = Color(0xFF55203D),
            primaryContainer = Color(0xFF6E3A57),
            onPrimaryContainer = Color(0xFFFFD9E9),
            inversePrimary = Color(0xFFA6447B),
            secondary = Color(0xFFBBD3FF),
            onSecondary = Color(0xFF25365E),
            secondaryContainer = Color(0xFF3E4C77),
            onSecondaryContainer = Color(0xFFDCE7FF),
            tertiary = Color(0xFFB2EBD5),
            onTertiary = Color(0xFF11493A),
            tertiaryContainer = Color(0xFF31594C),
            onTertiaryContainer = Color(0xFFCBF3E2),
            background = Color(0xFF241F33),
            onBackground = Color(0xFFF9ECF5),
            surface = Color(0xFF241F33),
            onSurface = Color(0xFFF9ECF5),
            surfaceVariant = Color(0xFF453B5C),
            onSurfaceVariant = Color(0xFFDCC8DC),
            surfaceTint = Color(0xFFFFB7D5),
            inverseSurface = Color(0xFFF9ECF5),
            inverseOnSurface = Color(0xFF3A3150),
            outline = Color(0xFF9C8AA8),
            outlineVariant = Color(0xFF51466A),
            surfaceBright = Color(0xFF4A4063),
            surfaceDim = Color(0xFF1E192B),
            surfaceContainerLowest = Color(0xFF1E192B),
            surfaceContainerLow = Color(0xFF2A243B),
            surfaceContainer = Color(0xFF302944),
            surfaceContainerHigh = Color(0xFF39314F),
            surfaceContainerHighest = Color(0xFF433A5B),
        )

    fun colorScheme(isDark: Boolean): ColorScheme = if (isDark) dark else light

    private val sleepers =
        listOf(
            R.drawable.resona_kawaii_dog,
            R.drawable.resona_kawaii_cat,
            R.drawable.resona_kawaii_bunny,
            R.drawable.resona_kawaii_bear,
            R.drawable.resona_kawaii_fox,
            R.drawable.resona_kawaii_panda,
        )

    /** The same place always has the same animal. */
    @DrawableRes
    internal fun sleeper(seed: String): Int = sleepers[seed.hashCode().mod(sleepers.size)]
}

/** True where the Kawaii theme applies: the whole app except the player. */
val LocalKawaiiTheme = staticCompositionLocalOf { false }

/** The colours without the Kawaii theme, for the player. */
internal val LocalPlayerColorScheme = staticCompositionLocalOf<ColorScheme?> { null }

/** Height of the animal on empty pages. */
internal val KawaiiEmptyHeight = 112.dp

private const val SLEEPER_RATIO = 246f / 160f
private const val BREATH_MILLIS = 2_200
private const val BREATH_SCALE = 1.035f

/**
 * A small sleeping animal, only while the Kawaii theme is on. [seed] (the heading beside it) picks
 * the animal. [breathing] is for single large ones: many small ones moving would cost battery.
 */
@Composable
fun KawaiiSleeper(
    seed: String,
    modifier: Modifier = Modifier,
    height: Dp = 40.dp,
    breathing: Boolean = false,
) {
    if (!LocalKawaiiTheme.current) return
    val breath =
        if (breathing && !LocalAnimationsDisabled.current) {
            rememberInfiniteTransition(label = "kawaiiBreath").animateFloat(
                initialValue = 1f,
                targetValue = BREATH_SCALE,
                animationSpec = infiniteRepeatable(tween(BREATH_MILLIS), RepeatMode.Reverse),
                label = "kawaiiBreathScale",
            )
        } else {
            null
        }
    Image(
        painter = painterResource(KawaiiTheme.sleeper(seed)),
        contentDescription = null,
        modifier =
            modifier
                .height(height)
                .aspectRatio(SLEEPER_RATIO, matchHeightConstraintsFirst = true)
                .graphicsLayer {
                    transformOrigin = TransformOrigin(0.5f, 1f)
                    scaleY = breath?.value ?: 1f
                },
    )
}

/** The animal beside a heading. Headings longer than [maxLength] need the room for themselves. */
@Composable
fun KawaiiHeadingSleeper(
    title: String,
    maxLength: Int,
    modifier: Modifier = Modifier,
) {
    if (title.length <= maxLength) KawaiiSleeper(seed = title, modifier = modifier)
}

/** Switches with a pastel track; the light theme's primary colour is made for text and too strong there. */
@Composable
fun kawaiiSwitchColors(): SwitchColors {
    val colors = MaterialTheme.colorScheme
    if (!LocalKawaiiTheme.current || colors.background.luminance() < 0.5f) return SwitchDefaults.colors()
    return SwitchDefaults.colors(
        checkedTrackColor = colors.inversePrimary,
        checkedThumbColor = Color.White,
        checkedIconColor = colors.primary,
    )
}

/** Wraps the player: in here everything looks as it does without the Kawaii theme. */
@Composable
fun PlayerColors(content: @Composable () -> Unit) {
    val colorScheme = LocalPlayerColorScheme.current ?: MaterialTheme.colorScheme
    val contentColor = if (LocalKawaiiTheme.current) colorScheme.onBackground else LocalContentColor.current
    MaterialTheme(colorScheme = colorScheme) {
        CompositionLocalProvider(
            LocalKawaiiTheme provides false,
            LocalContentColor provides contentColor,
            content = content,
        )
    }
}

/**
 * The Vice icon turns the Vice theme on, the puppy icon the Kawaii theme. Any other icon only
 * undoes what an icon switched on, never a theme chosen in the settings.
 */
internal fun applyIconTheme(
    prefs: MutablePreferences,
    iconId: String,
) {
    fun sync(
        iconOfTheme: String,
        theme: Preferences.Key<Boolean>,
        fromIcon: Preferences.Key<Boolean>,
    ) {
        if (iconId == iconOfTheme) {
            prefs[theme] = true
            prefs[fromIcon] = true
        } else if (prefs[fromIcon] == true) {
            prefs[theme] = false
            prefs[fromIcon] = false
        }
    }
    sync(ViceTheme.ICON_ID, ResonaViceThemeKey, ResonaViceThemeFromIconKey)
    sync(KawaiiTheme.ICON_ID, ResonaKawaiiThemeKey, ResonaKawaiiThemeFromIconKey)
    // Two fixed themes can't be on together: the icon chosen last decides.
    if (iconId == ViceTheme.ICON_ID) prefs[ResonaKawaiiThemeKey] = false
    if (iconId == KawaiiTheme.ICON_ID) prefs[ResonaViceThemeKey] = false
}
