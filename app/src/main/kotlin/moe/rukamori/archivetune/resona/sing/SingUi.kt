/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.sing

import android.Manifest
import android.content.pm.PackageManager
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.scaleIn
import androidx.compose.animation.scaleOut
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.clipRect
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.LiveRegionMode
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.liveRegion
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.repeatOnLifecycle
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.resona.extras.SingModeKey
import moe.rukamori.archivetune.resona.karaoke.KaraokeStatus
import moe.rukamori.archivetune.utils.rememberPreference
import java.text.NumberFormat
import kotlin.math.max
import kotlin.math.min
import kotlin.math.roundToInt

private val VoiceColor = Color(0xFF34C98A)
private const val PAST_MS = 2_000f
private const val SHOWN_MS = 6_500f

/** "Sing along" under the vocal level, with the points so far. */
@Composable
fun SingToggle(status: KaraokeStatus, foregroundColor: Color, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val wanted by rememberPreference(SingModeKey, true)
    val active by SingMode.active.collectAsStateWithLifecycle()
    val hasMicrophone = remember { context.packageManager.hasSystemFeature(PackageManager.FEATURE_MICROPHONE) }
    var denied by remember { mutableStateOf(false) }
    val askForMicrophone =
        rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
            denied = !granted
            if (granted) SingMode.start(context)
        }
    val possible = status != KaraokeStatus.Unsupported && status != KaraokeStatus.BitPerfect
    if (!wanted || !hasMicrophone || (!possible && !active)) return

    val run by SingMode.run.collectAsStateWithLifecycle()
    val stand by produceState<SingStand?>(null, run) {
        value = null
        val current = run ?: return@produceState
        while (true) {
            value = withContext(Dispatchers.Default) { current.score.stand(current.notes) }
            delay(500)
        }
    }
    Column(modifier = modifier.fillMaxWidth()) {
        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
            val content = if (!active) foregroundColor else if (foregroundColor.luminance() > 0.5f) Color.Black else Color.White
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(6.dp),
                modifier =
                    Modifier
                        .clip(CircleShape)
                        .background(foregroundColor.copy(alpha = if (active) 0.92f else 0.16f))
                        .toggleable(value = active, role = Role.Switch) { on ->
                            denied = false
                            when {
                                !on -> SingMode.stop()
                                ContextCompat.checkSelfPermission(context, Manifest.permission.RECORD_AUDIO) ==
                                    PackageManager.PERMISSION_GRANTED -> SingMode.start(context)
                                else -> askForMicrophone.launch(Manifest.permission.RECORD_AUDIO)
                            }
                        }.padding(horizontal = 14.dp, vertical = 8.dp)
                        .testTag("singToggle"),
            ) {
                Icon(painterResource(R.drawable.star), contentDescription = null, tint = content, modifier = Modifier.size(18.dp))
                Text(stringResource(R.string.resona_sing_toggle), style = MaterialTheme.typography.labelLarge, color = content)
            }
            Spacer(Modifier.weight(1f))
            if (active) {
                Text(
                    text = stringResource(R.string.resona_sing_points, formatted(stand?.points ?: 0)),
                    style = MaterialTheme.typography.titleMedium.copy(fontWeight = FontWeight.SemiBold),
                    color = foregroundColor,
                )
            }
        }
        if (denied) {
            Text(
                text = stringResource(R.string.resona_sing_denied),
                style = MaterialTheme.typography.bodySmall,
                color = foregroundColor.copy(alpha = 0.7f),
                modifier = Modifier.padding(top = 4.dp),
            )
        }
    }
}

/**
 * The notes of the song as bars and the own voice as a line. Listens only while it is really on
 * screen ([shown]) and the song plays.
 */
@Composable
fun SingStage(foregroundColor: Color, shown: Boolean, isPlaying: Boolean, modifier: Modifier = Modifier) {
    val context = LocalContext.current
    val lifecycleOwner = LocalLifecycleOwner.current
    val wanted by rememberPreference(SingModeKey, true)
    val active by SingMode.active.collectAsStateWithLifecycle()
    var microphoneFailed by remember { mutableStateOf(false) }
    var headphones by remember { mutableStateOf(true) }
    LaunchedEffect(wanted) { if (!wanted) SingMode.stop() }
    LaunchedEffect(active, shown) { if (active && shown) SingMode.readNotes() }
    LaunchedEffect(active, shown, isPlaying, lifecycleOwner) {
        if (!active || !shown || !isPlaying) return@LaunchedEffect
        lifecycleOwner.lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            headphones = SingMic.headphonesConnected(context)
            microphoneFailed = false
            microphoneFailed = !SingMic.listen(context, SingMode.timeline)
        }
    }
    AnimatedVisibility(visible = active, modifier = modifier) {
        Column(Modifier.fillMaxWidth().padding(vertical = 6.dp).testTag("singStage")) {
            NoteLane(
                foregroundColor = foregroundColor,
                isPlaying = isPlaying,
                modifier =
                    Modifier
                        .fillMaxWidth()
                        .height(96.dp)
                        .clip(RoundedCornerShape(16.dp))
                        .background(foregroundColor.copy(alpha = 0.08f)),
            )
            val hint = when {
                microphoneFailed -> R.string.resona_sing_no_microphone
                !headphones -> R.string.resona_sing_headphones
                else -> null
            }
            if (hint != null) {
                Text(
                    text = stringResource(hint),
                    style = MaterialTheme.typography.bodySmall,
                    color = foregroundColor.copy(alpha = 0.7f),
                    modifier = Modifier.padding(top = 4.dp, start = 4.dp),
                )
            }
        }
    }
}

@Composable
private fun NoteLane(foregroundColor: Color, isPlaying: Boolean, modifier: Modifier) {
    val run by SingMode.run.collectAsStateWithLifecycle()
    var now by remember { mutableLongStateOf(System.nanoTime()) }
    var wantedMiddle by remember { mutableFloatStateOf(60f) }
    var wantedRange by remember { mutableFloatStateOf(14f) }
    var hasNotes by remember { mutableStateOf(false) }
    LaunchedEffect(isPlaying) {
        while (true) {
            withFrameNanos { now = System.nanoTime() }
            // Standing still: only new notes and jumps need a picture.
            if (!isPlaying) delay(200)
        }
    }
    LaunchedEffect(run) {
        while (true) {
            val position = SingMode.clock?.positionAt(System.nanoTime())
            val notes = run?.notes.orEmpty()
            hasNotes = notes.isNotEmpty()
            if (position != null) {
                val near = notes.near(position - PAST_MS, position + SHOWN_MS)
                if (near.isNotEmpty()) {
                    val low = near.minOf { it.pitch }
                    val high = near.maxOf { it.pitch }
                    wantedMiddle = (low + high) / 2
                    wantedRange = max(14f, high - low + 5)
                }
            }
            delay(250)
        }
    }
    val middle = animateFloatAsState(wantedMiddle, tween(600), label = "sing-middle")
    val range = animateFloatAsState(wantedRange, tween(600), label = "sing-range")
    Box(modifier, contentAlignment = Alignment.Center) {
        Canvas(Modifier.fillMaxSize()) {
            val current = run ?: return@Canvas
            val position = SingMode.clock?.positionAt(now) ?: return@Canvas
            drawNotes(current.notes, current.score, position, middle.value, range.value, foregroundColor)
        }
        if (!hasNotes) {
            Text(
                text = stringResource(R.string.resona_sing_waiting),
                style = MaterialTheme.typography.bodyMedium,
                color = foregroundColor.copy(alpha = 0.7f),
                textAlign = TextAlign.Center,
                modifier = Modifier.padding(horizontal = 16.dp),
            )
        }
    }
}

private fun SingClock.positionAt(nanos: Long): Float =
    (positionMs + if (playing) (nanos - this.nanos) / 1e6 * speed else 0.0).toFloat()

private fun List<SingNote>.near(fromMs: Float, toMs: Float): List<SingNote> =
    filter { it.end * FRAME_MS >= fromMs && it.start * FRAME_MS <= toMs }

internal fun DrawScope.drawNotes(
    notes: List<SingNote>,
    score: SingScore,
    positionMs: Float,
    middle: Float,
    range: Float,
    foreground: Color,
) {
    val left = positionMs - PAST_MS
    val perMs = size.width / SHOWN_MS
    val thickness = 9.dp.toPx()
    val usable = size.height - thickness * 2
    fun x(ms: Float) = (ms - left) * perMs
    fun y(pitch: Float) = size.height / 2 - (pitch - middle) / range * usable
    val round = CornerRadius(thickness / 2)
    val visible = notes.near(left, left + SHOWN_MS)
    for (note in visible) {
        val from = x(note.start * FRAME_MS.toFloat())
        val to = max(from + thickness, x(note.end * FRAME_MS.toFloat()) - 1.dp.toPx())
        val top = y(note.pitch) - thickness / 2
        val bar = Size(to - from, thickness)
        drawRoundRect(foreground.copy(alpha = 0.3f), Offset(from, top), bar, round)
        // What was hit fills up, in pieces, but keeps the round ends of the bar.
        var frame = note.start
        while (frame < note.end) {
            if (!score.isCovered(frame) || score.credit(frame, note.pitch) == 0f) {
                frame++
                continue
            }
            val start = frame
            while (frame < note.end && score.isCovered(frame) && score.credit(frame, note.pitch) > 0f) frame++
            clipRect(left = x(start * FRAME_MS.toFloat()), right = if (frame == note.end) to else x(frame * FRAME_MS.toFloat())) {
                drawRoundRect(foreground.copy(alpha = 0.95f), Offset(from, top), bar, round)
            }
        }
    }
    val playhead = PAST_MS * perMs
    drawLine(foreground.copy(alpha = 0.35f), Offset(playhead, 0f), Offset(playhead, size.height), 1.dp.toPx())

    // The voice in the octave of the nearest note, so that the line can be compared with the bars.
    var before: Offset? = null
    var beforePitch = Float.NaN
    val firstFrame = (left / FRAME_MS).toInt()
    var index = 0
    for (frame in firstFrame..(positionMs / FRAME_MS).toInt()) {
        val sung = score.voiceAt(frame)
        if (sung.isNaN()) {
            before = null
            continue
        }
        while (index < visible.size - 1 && visible[index].end <= frame) index++
        val reference = visible.getOrNull(index)?.pitch ?: middle
        val pitch = nearestOctave(sung, reference)
        val here = Offset(x(frame * FRAME_MS.toFloat()), y(pitch).coerceIn(thickness / 4, size.height - thickness / 4))
        val last = before
        if (last != null && kotlin.math.abs(pitch - beforePitch) < 4f) {
            drawLine(VoiceColor, last, here, 3.dp.toPx(), StrokeCap.Round)
        } else {
            drawCircle(VoiceColor, 1.5.dp.toPx(), here)
        }
        before = here
        beforePitch = pitch
    }
}

/** The points at the end of a song; goes away by itself or with a tap. */
@Composable
fun SingResultCard(modifier: Modifier = Modifier) {
    val result by SingMode.result.collectAsStateWithLifecycle()
    // Kept for the way out, when the result is already gone.
    var last by remember { mutableStateOf<SingResult?>(null) }
    LaunchedEffect(result) {
        if (result == null) return@LaunchedEffect
        last = result
        delay(12_000)
        SingMode.dismissResult()
    }
    AnimatedVisibility(
        visible = result != null,
        enter = fadeIn() + scaleIn(initialScale = 0.9f),
        exit = fadeOut() + scaleOut(targetScale = 0.95f),
        modifier = modifier,
    ) {
        (result ?: last)?.let { SingResultContent(it) }
    }
}

@Composable
internal fun SingResultContent(result: SingResult) {
    val counted = remember(result) { Animatable(0f) }
    LaunchedEffect(result) { counted.animateTo(1f, tween(1_200, easing = FastOutSlowInEasing)) }
    Surface(
        onClick = SingMode::dismissResult,
        shape = RoundedCornerShape(28.dp),
        color = MaterialTheme.colorScheme.surfaceContainerHigh,
        contentColor = MaterialTheme.colorScheme.onSurface,
        shadowElevation = 12.dp,
        modifier = Modifier.widthIn(max = 340.dp).fillMaxWidth().testTag("singResult"),
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(6.dp),
            modifier = Modifier.padding(24.dp).semantics { liveRegion = LiveRegionMode.Polite },
        ) {
            Text(
                text = result.title,
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(4.dp), modifier = Modifier.padding(vertical = 4.dp)) {
                repeat(5) { index ->
                    Icon(
                        painter = painterResource(R.drawable.resona_star_filled),
                        contentDescription = null,
                        tint =
                            if (index < result.stars) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.16f)
                            },
                        modifier = Modifier.size(32.dp),
                    )
                }
            }
            Text(
                text = formatted((result.points * min(1f, counted.value)).roundToInt()),
                style = MaterialTheme.typography.displayMedium.copy(fontWeight = FontWeight.Bold),
            )
            Text(
                text = stringResource(praise(result.stars)),
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.primary,
            )
            Text(
                text = stringResource(R.string.resona_sing_hit, result.hitPercent),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                text = when {
                    result.previousBest == 0 -> stringResource(R.string.resona_sing_first)
                    result.points > result.previousBest ->
                        stringResource(R.string.resona_sing_record, formatted(result.previousBest))
                    else -> stringResource(R.string.resona_sing_best, formatted(result.previousBest))
                },
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
        }
    }
}

private fun praise(stars: Int): Int =
    when (stars) {
        5 -> R.string.resona_sing_praise_5
        4 -> R.string.resona_sing_praise_4
        3 -> R.string.resona_sing_praise_3
        2 -> R.string.resona_sing_praise_2
        else -> R.string.resona_sing_praise_1
    }

private fun formatted(number: Int): String = NumberFormat.getIntegerInstance().format(number)
