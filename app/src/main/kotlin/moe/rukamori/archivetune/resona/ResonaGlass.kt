/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona

import android.content.Context
import android.os.Build
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Box
import androidx.compose.material3.AlertDialogDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.AlertDialog as MaterialAlertDialog
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.window.DialogProperties
import androidx.compose.ui.window.DialogWindowProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.RectangleShape
import androidx.compose.ui.graphics.Shape
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.graphics.takeOrElse
import androidx.compose.ui.unit.dp
import androidx.compose.foundation.shape.RoundedCornerShape
import dev.chrisbanes.haze.ExperimentalHazeApi
import dev.chrisbanes.haze.HazeInput
import dev.chrisbanes.haze.HazeSourceSelection
import dev.chrisbanes.haze.HazePerformanceMode
import dev.chrisbanes.haze.glass.GlassStyle
import dev.chrisbanes.haze.glass.hazeGlass
import dev.chrisbanes.haze.HazeState
import dev.chrisbanes.haze.blur.HazeBlurStyle
import dev.chrisbanes.haze.blur.HazeColorEffect
import dev.chrisbanes.haze.blur.hazeBlur

/**
 * The app's one glass surface — same values as the iPad's ResonaGlass:
 * tint = surfaceContainerHighest mixed 50 % with the cover colour at 0.45,
 * saturation 1.4 for what shows through, 1 dp white edge at 0.12, blur
 * ≈ the iPad's ultra-thin material, no noise. Blur via Haze (RenderEffect)
 * on Android 12+; below that the tint alone, nearly opaque.
 */
object ResonaGlass {
    const val COVER_MIX = 0.5f
    const val TINT_OPACITY = 0.45f
    const val FALLBACK_OPACITY = 0.94f
    /** Liquid Glass is clearer than the frosted tint: refraction does the work. */
    const val LIQUID_TINT_OPACITY = 0.26f
    const val SATURATION = 1.4f
    const val EDGE_OPACITY = 0.12f
    val EDGE_WIDTH = 1.dp
    val BLUR_RADIUS = 28.dp

    /**
     * Colour of the current song's cover (or the user's own theme colour),
     * published by MainActivity. Null without either: no tint then — the theme's
     * built-in default seed (a red) must never colour the glass.
     */
    var coverColor by mutableStateOf<Color?>(null)

    /**
     * All main colours of the cover when "All cover colours" is on (published by
     * MainActivity), else empty. Glass surfaces lay a soft gradient of them on top.
     */
    var coverColors by mutableStateOf<List<Color>>(emptyList())

    /**
     * Glass style chosen in Settings > Appearance (published by MainActivity):
     * false = flat, matte frosted glass; true = Liquid Glass (refraction,
     * specular edge) via haze-glass's runtime shader on Android 13+.
     */
    var liquid by mutableStateOf(false)

    val liquidAvailable: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU

    fun tint(surface: Color, cover: Color?): Color = if (cover == null) surface else lerp(surface, cover, COVER_MIX)

    val blurAvailable: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
}

/** Colour that tints the glass here: the cover's, or the pastel one while the Kawaii theme is on. */
@Composable
internal fun resonaGlassCoverColor(): Color? =
    if (LocalKawaiiTheme.current) MaterialTheme.colorScheme.primaryContainer else ResonaGlass.coverColor

@Composable
fun resonaGlassTint(): Color =
    // Opaque on purpose: inside a glass menu the theme's container colours are see-through.
    ResonaGlass.tint(MaterialTheme.colorScheme.surfaceContainerHighest.copy(alpha = 1f), resonaGlassCoverColor())

/**
 * Fill for small glass controls inside content (chips, filter buttons, menus):
 * the cover-tinted glass colour, translucent like the frosted surfaces.
 */
@Composable
fun resonaGlassFill(): Color = resonaGlassTint().copy(alpha = ResonaGlass.TINT_OPACITY)

/**
 * Edge of every glass surface. With Liquid Glass chosen, surfaces that can't
 * refract (sheets, dialogs and popups are own windows; chips and banners sit
 * on flat content) get Liquid Glass's light rim: bright top-left, fading, a
 * second glint bottom-right. Frosted keeps the quiet 1 dp edge.
 */
@Composable
fun resonaGlassEdge(): androidx.compose.foundation.BorderStroke =
    if (ResonaGlass.liquid && ResonaGlass.liquidAvailable) {
        androidx.compose.foundation.BorderStroke(
            1.2.dp,
            androidx.compose.ui.graphics.Brush.linearGradient(
                listOf(Color.White.copy(alpha = 0.5f), Color.White.copy(alpha = 0.06f), Color.White.copy(alpha = 0.26f)),
            ),
        )
    } else {
        androidx.compose.foundation.BorderStroke(ResonaGlass.EDGE_WIDTH, Color.White.copy(alpha = ResonaGlass.EDGE_OPACITY))
    }

/** Popups (dropdown menus) are own windows without blur: glass tint, nearly opaque. */
@Composable
fun resonaGlassPopupColor(): Color = resonaGlassTint().copy(alpha = ResonaGlass.FALLBACK_OPACITY)

@Composable
fun ResonaGlassBackground(
    hazeState: HazeState?,
    shape: Shape = RectangleShape,
    modifier: Modifier = Modifier,
    edge: Boolean = true,
    /**
     * Blur every source of [hazeState], not only those "behind" this layer.
     * Needed for top bars on screens inside the app's NavHost: the NavHost is
     * itself a blur source, and Haze's default selection then finds nothing
     * behind the bar (it showed the opaque tint only).
     */
    allSources: Boolean = false,
    /**
     * Allow the refracting Liquid Glass. Off for glass that lives in its own popup window
     * (overflow menu): there the lens sampled the page at the wrong place and showed the
     * home chips sharp and magnified across the menu items (Pixel test 20.12.2026).
     * It then gets the frosted blur plus the Liquid rim.
     */
    liquid: Boolean = true,
) {
    val tint = resonaGlassTint()
    val blurred = hazeState != null && ResonaGlass.blurAvailable
    val style = remember(tint) {
        HazeBlurStyle {
            backgroundColor(tint)
            blurRadius(ResonaGlass.BLUR_RADIUS)
            noiseFactor(0f)
            colorEffects(
                listOf(
                    HazeColorEffect.colorFilter(ColorFilter.colorMatrix(ColorMatrix().apply { setToSaturation(ResonaGlass.SATURATION) })),
                    HazeColorEffect.tint(tint.copy(alpha = ResonaGlass.TINT_OPACITY)),
                ),
            )
            fallbackColorEffect(HazeColorEffect.tint(tint.copy(alpha = ResonaGlass.FALLBACK_OPACITY)))
        }
    }
    val input = remember(hazeState, allSources) {
        hazeState?.let { if (allSources) HazeInput.Sources(it, selection = HazeSourceSelection.All) else HazeInput.Sources(it) }
    }
    if (liquid && blurred && input != null && ResonaGlass.liquid && ResonaGlass.liquidAvailable) {
        ResonaLiquidGlass(input = input, tint = tint, shape = shape, modifier = modifier, edge = edge)
        return
    }
    Box(
        modifier = modifier
            .clip(shape)
            .then(
                if (blurred && input != null) {
                    Modifier.hazeBlur(input = input, style = style, expandLayerBounds = true)
                } else {
                    Modifier.background(tint.copy(alpha = ResonaGlass.FALLBACK_OPACITY))
                },
            )
            .then(if (edge) Modifier.border(ResonaGlass.EDGE_WIDTH, Color.White.copy(alpha = ResonaGlass.EDGE_OPACITY), shape) else Modifier),
    ) {
        ResonaCoverWash(shape)
    }
}

/**
 * Liquid Glass variant of the glass surface: content behind is refracted at
 * the edges and gets a soft specular rim (haze-glass, Android 13+). Same
 * cover tint as the frosted glass so both styles carry the song's colour.
 */
@OptIn(ExperimentalHazeApi::class)
@Composable
private fun ResonaLiquidGlass(
    input: HazeInput,
    tint: Color,
    shape: Shape,
    modifier: Modifier,
    edge: Boolean,
) {
    val glassShape = (shape as? RoundedCornerShape) ?: RoundedCornerShape(0.dp)
    val style = remember(tint, glassShape, edge) {
        GlassStyle.clear.then {
            shape(glassShape)
            backgroundColor(tint)
            tint(tint.copy(alpha = ResonaGlass.LIQUID_TINT_OPACITY))
            whitePoint(-0.04f)
            contrast(0f)
            chromaMultiplier(ResonaGlass.SATURATION)
            specularIntensity(if (edge) 0.42f else 0.22f)
            edgeShadow(Color.Black.copy(alpha = 0.10f))
            ambientResponse(0.2f)
        }
    }
    Box(
        modifier = modifier.hazeGlass(
            input = input,
            style = style,
            performanceMode = HazePerformanceMode.Default,
            expandLayerBounds = true,
        ),
    ) {
        ResonaCoverWash(shape)
    }
}

/**
 * Sheets and dialogs are their own windows: Compose can't blur what lies
 * behind them, but Android 12+ can (cross-window blur). Where it's on, the
 * glass tint sits at 0.45 over the blurred app like on the iPad; otherwise
 * it stays nearly opaque.
 */
@Composable
fun rememberCrossWindowBlur(): Boolean {
    val context = LocalContext.current
    return remember(context) {
        Build.VERSION.SDK_INT >= Build.VERSION_CODES.S &&
            (context.getSystemService(Context.WINDOW_SERVICE) as? WindowManager)?.isCrossWindowBlurEnabled == true
    }
}

@Composable
fun resonaSheetColor(blur: Boolean): Color =
    resonaGlassTint().copy(alpha = if (blur) ResonaGlass.TINT_OPACITY else ResonaGlass.FALLBACK_OPACITY)

private fun contrast(a: Color, b: Color): Float {
    val la = a.luminance() + 0.05f
    val lb = b.luminance() + 0.05f
    return if (la > lb) la / lb else lb / la
}

/**
 * [resonaGlassTint] pulled towards the theme's surface until [text] reads on it (4.5:1).
 * With a bright cover the tint alone gets too light for the dark theme's text (Pixel test 23.12.2026).
 */
@Composable
fun resonaReadableGlassTint(text: Color = MaterialTheme.colorScheme.onSurface): Color {
    val tint = resonaGlassTint()
    val surface = MaterialTheme.colorScheme.surface
    return remember(tint, surface, text) { readableGlass(tint, surface, text, backdrop = null) }
}

/**
 * Sheet colour for a blurred sheet with its text straight on the glass (the queue): the
 * usual sheet glass where that is readable, denser and closer to the surface over covers
 * that would swallow the text.
 */
@Composable
fun resonaReadableSheetColor(): Color {
    val tint = resonaGlassTint()
    val surface = MaterialTheme.colorScheme.surface
    val text = MaterialTheme.colorScheme.onSurfaceVariant
    val cover = resonaGlassCoverColor()
    return remember(tint, surface, text, cover) {
        // What the blur shows is only known roughly: the cover colour, well on the way to the
        // unfavourable extreme (a white cover can have a dark main colour).
        val extreme = if (text.luminance() > surface.luminance()) Color.White else Color.Black
        val behind = SHEET_SCRIM.compositeOver(lerp(cover ?: extreme, extreme, 0.7f))
        readableGlass(tint, surface, text, behind)
    }
}

/** Material's scrim behind a modal sheet. */
private val SHEET_SCRIM = Color.Black.copy(alpha = 0.32f)
private const val READABLE_CONTRAST = 4.5f
private const val READABLE_STEPS = 10
private const val READABLE_MAX_OPACITY = 0.8f

/** Opaque colour without [backdrop], else a see-through one that is readable over it. */
internal fun readableGlass(tint: Color, surface: Color, text: Color, backdrop: Color?): Color {
    var color = tint
    for (step in 0..READABLE_STEPS) {
        val t = step / READABLE_STEPS.toFloat()
        color = lerp(tint, surface, t)
        if (backdrop != null) {
            color = color.copy(alpha = ResonaGlass.TINT_OPACITY + (READABLE_MAX_OPACITY - ResonaGlass.TINT_OPACITY) * t)
        }
        if (contrast(text, if (backdrop != null) color.compositeOver(backdrop) else color) >= READABLE_CONTRAST) break
    }
    return color
}

/** Call inside a sheet's / dialog's content: blurs the app behind that window (Android 12+). */
@Composable
fun ResonaWindowBlurBehind(enabled: Boolean) {
    if (!enabled || Build.VERSION.SDK_INT < Build.VERSION_CODES.S) return
    val window = (LocalView.current.parent as? DialogWindowProvider)?.window ?: return
    val radius = with(LocalDensity.current) { ResonaGlass.BLUR_RADIUS.roundToPx() }
    DisposableEffect(window, radius) {
        window.addFlags(WindowManager.LayoutParams.FLAG_BLUR_BEHIND)
        window.attributes = window.attributes.apply { blurBehindRadius = radius }
        onDispose { }
    }
}

/**
 * Material's AlertDialog with the app's glass (same signature, swapped in by
 * import): no dialog falls back to Material's default theming.
 */
@Composable
fun AlertDialog(
    onDismissRequest: () -> Unit,
    confirmButton: @Composable () -> Unit,
    modifier: Modifier = Modifier,
    dismissButton: @Composable (() -> Unit)? = null,
    icon: @Composable (() -> Unit)? = null,
    title: @Composable (() -> Unit)? = null,
    text: @Composable (() -> Unit)? = null,
    shape: Shape = AlertDialogDefaults.shape,
    containerColor: Color = Color.Unspecified,
    iconContentColor: Color = AlertDialogDefaults.iconContentColor,
    titleContentColor: Color = AlertDialogDefaults.titleContentColor,
    textContentColor: Color = AlertDialogDefaults.textContentColor,
    tonalElevation: Dp = AlertDialogDefaults.TonalElevation,
    properties: DialogProperties = DialogProperties(),
) {
    val windowBlur = rememberCrossWindowBlur()
    MaterialAlertDialog(
        onDismissRequest = onDismissRequest,
        confirmButton = {
            ResonaWindowBlurBehind(windowBlur)
            confirmButton()
        },
        modifier = modifier.border(resonaGlassEdge(), shape),
        dismissButton = dismissButton,
        icon = icon,
        title = title,
        text = text?.let { { moe.rukamori.archivetune.resona.liquid.ResonaGlassContent(windowBlur, it) } },
        shape = shape,
        containerColor = containerColor.takeOrElse { moe.rukamori.archivetune.resona.liquid.resonaMenuColor(windowBlur) },
        iconContentColor = iconContentColor,
        titleContentColor = titleContentColor,
        textContentColor = textContentColor,
        tonalElevation = tonalElevation,
        properties = properties,
    )
}
