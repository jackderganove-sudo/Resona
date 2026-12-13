/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.livelyrics

import android.util.Log
import android.content.Context
import android.content.Intent
import android.graphics.PixelFormat
import android.os.Build
import android.provider.Settings
import android.view.Gravity
import android.view.WindowManager
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.datastore.preferences.core.booleanPreferencesKey
import androidx.datastore.preferences.core.edit
import androidx.datastore.preferences.core.floatPreferencesKey
import androidx.datastore.preferences.core.intPreferencesKey
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleOwner
import androidx.lifecycle.LifecycleRegistry
import androidx.lifecycle.ProcessLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.setViewTreeLifecycleOwner
import androidx.savedstate.SavedStateRegistry
import androidx.savedstate.SavedStateRegistryController
import androidx.savedstate.SavedStateRegistryOwner
import androidx.savedstate.setViewTreeSavedStateRegistryOwner
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.MainActivity
import moe.rukamori.archivetune.utils.dataStore
import kotlin.math.abs
import kotlin.math.roundToInt

/** Settings (round 16): floating lyrics on/off, size (text scale) and opacity, last position. */
val ResonaFloatingLyricsKey = booleanPreferencesKey("resona_floating_lyrics")
val ResonaFloatingLyricsSizeKey = floatPreferencesKey("resona_floating_lyrics_size")
val ResonaFloatingLyricsOpacityKey = floatPreferencesKey("resona_floating_lyrics_opacity")
private val FloatingXKey = intPreferencesKey("resona_floating_lyrics_x")
private val FloatingYKey = intPreferencesKey("resona_floating_lyrics_y")

/**
 * Round 16: floating lyrics over other apps (overlay permission): current and next line
 * in a movable bar. Drag moves it, tap opens Resona, a sideways swipe hides it until the
 * next song. Shown only while music plays and Resona itself is not in front.
 */
class FloatingLyrics(
    private val context: Context,
    private val scope: CoroutineScope,
) : LifecycleOwner,
    SavedStateRegistryOwner {
    private val lifecycleRegistry = LifecycleRegistry(this)
    private val savedStateController = SavedStateRegistryController.create(this)
    override val lifecycle: Lifecycle get() = lifecycleRegistry
    override val savedStateRegistry: SavedStateRegistry get() = savedStateController.savedStateRegistry

    private val windowManager = context.getSystemService(WindowManager::class.java)
    private var view: ComposeView? = null
    private var params: WindowManager.LayoutParams? = null
    private var job: Job? = null
    private var leased = false

    /** Song id the user swiped the bar away for. */
    private val dismissedFor = MutableStateFlow<String?>(null)
    private val appInFront = MutableStateFlow(false)
    private val processObserver =
        object : androidx.lifecycle.DefaultLifecycleObserver {
            override fun onStart(owner: LifecycleOwner) {
                appInFront.value = true
            }

            override fun onStop(owner: LifecycleOwner) {
                appInFront.value = false
            }
        }

    /** Screen on and unlocked: over the lock screen or with the screen off nobody sees the bar. */
    private val screenUsable = MutableStateFlow(true)
    private val screenReceiver =
        object : android.content.BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: android.content.Intent,
            ) {
                screenUsable.value = currentScreenUsable()
            }
        }

    private fun currentScreenUsable(): Boolean {
        val interactive = context.getSystemService(android.os.PowerManager::class.java)?.isInteractive != false
        val locked = context.getSystemService(android.app.KeyguardManager::class.java)?.isKeyguardLocked == true
        return interactive && !locked
    }

    fun start() {
        screenUsable.value = currentScreenUsable()
        context.registerReceiver(
            screenReceiver,
            android.content.IntentFilter().apply {
                addAction(android.content.Intent.ACTION_SCREEN_ON)
                addAction(android.content.Intent.ACTION_SCREEN_OFF)
                addAction(android.content.Intent.ACTION_USER_PRESENT)
            },
        )
        savedStateController.performRestore(null)
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_CREATE)
        ProcessLifecycleOwner.get().lifecycle.addObserver(processObserver)
        val enabled =
            combine(context.dataStore.data.map { it[ResonaFloatingLyricsKey] ?: false }.distinctUntilChanged(), screenUsable) { on, usable ->
                on && usable
            }.distinctUntilChanged()
        job =
            scope.launch {
                combine(enabled, appInFront, ResonaLiveLyrics.lines, ResonaLiveLyrics.state, dismissedFor) { on, front, lines, state, dismissed ->
                    // Lease while it could show, so the engine produces a state at all.
                    val wanted = on && lines.isNotEmpty() && !front && canDraw()
                    if (wanted != leased) {
                        leased = wanted
                        if (wanted) ResonaLiveLyrics.acquire() else ResonaLiveLyrics.release()
                    }
                    wanted && state != null && state.playing && state.songId != dismissed
                }.distinctUntilChanged().collect { show ->
                    Log.i("ResonaLiveLyrics", "floating bar ${if (show) "show" else "hide"}")
                    if (show) show() else hide()
                }
            }
    }

    fun stop() {
        job?.cancel()
        runCatching { context.unregisterReceiver(screenReceiver) }
        ProcessLifecycleOwner.get().lifecycle.removeObserver(processObserver)
        hide()
        if (leased) ResonaLiveLyrics.release()
        leased = false
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_DESTROY)
    }

    private fun canDraw(): Boolean = Settings.canDrawOverlays(context)

    private suspend fun show() {
        if (view != null || !canDraw()) return
        val prefs = runCatching { context.dataStore.data.first() }.getOrNull()
        val p =
            WindowManager
                .LayoutParams(
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.WRAP_CONTENT,
                    WindowManager.LayoutParams.TYPE_APPLICATION_OVERLAY,
                    WindowManager.LayoutParams.FLAG_NOT_FOCUSABLE or WindowManager.LayoutParams.FLAG_LAYOUT_NO_LIMITS,
                    PixelFormat.TRANSLUCENT,
                ).apply {
                    gravity = Gravity.TOP or Gravity.START
                    x = prefs?.get(FloatingXKey) ?: 40
                    y = prefs?.get(FloatingYKey) ?: 300
                }
        val compose =
            ComposeView(context).apply {
                setViewTreeLifecycleOwner(this@FloatingLyrics)
                setViewTreeSavedStateRegistryOwner(this@FloatingLyrics)
                setContent {
                    val state by ResonaLiveLyrics.state.collectAsStateWithLifecycle()
                    val size by context.dataStore.data
                        .map { it[ResonaFloatingLyricsSizeKey] ?: 1f }
                        .collectAsStateWithLifecycle(1f)
                    val opacity by context.dataStore.data
                        .map { it[ResonaFloatingLyricsOpacityKey] ?: 0.85f }
                        .collectAsStateWithLifecycle(0.85f)
                    FloatingBar(
                        state = state,
                        scale = size,
                        opacity = opacity,
                        onDrag = ::moveBy,
                        onDragEnd = ::savePosition,
                        onSwipeAway = { dismissedFor.value = state?.songId },
                        onTap = ::openApp,
                    )
                }
            }
        lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_RESUME)
        runCatching { windowManager.addView(compose, p) }.onSuccess {
            view = compose
            params = p
        }
    }

    private fun hide() {
        view?.let { runCatching { windowManager.removeView(it) } }
        view = null
        if (lifecycleRegistry.currentState.isAtLeast(Lifecycle.State.STARTED)) {
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_PAUSE)
            lifecycleRegistry.handleLifecycleEvent(Lifecycle.Event.ON_STOP)
        }
    }

    private fun moveBy(
        dx: Float,
        dy: Float,
    ) {
        val p = params ?: return
        val v = view ?: return
        p.x += dx.roundToInt()
        p.y += dy.roundToInt()
        runCatching { windowManager.updateViewLayout(v, p) }
    }

    private fun savePosition() {
        val p = params ?: return
        scope.launch {
            context.dataStore.edit {
                it[FloatingXKey] = p.x
                it[FloatingYKey] = p.y
            }
        }
    }

    private fun openApp() {
        val intent =
            Intent(context, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
        runCatching { context.startActivity(intent) }
    }

    companion object {
        fun permissionIntent(context: Context): Intent =
            Intent(Settings.ACTION_MANAGE_OVERLAY_PERMISSION, android.net.Uri.parse("package:${context.packageName}"))

        val supported: Boolean get() = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
    }
}

@Composable
private fun FloatingBar(
    state: LiveLyricsState?,
    scale: Float,
    opacity: Float,
    onDrag: (Float, Float) -> Unit,
    onDragEnd: () -> Unit,
    onSwipeAway: () -> Unit,
    onTap: () -> Unit,
) {
    Column(
        modifier =
            Modifier
                .alpha(opacity.coerceIn(0.3f, 1f))
                .widthIn(max = (300 * scale).dp)
                .background(Color(0xE6101418), RoundedCornerShape(18.dp))
                .pointerInput(Unit) { detectTapGestures(onTap = { onTap() }) }
                .pointerInput(Unit) {
                    var dx = 0f
                    var dy = 0f
                    detectDragGestures(
                        onDragStart = {
                            dx = 0f
                            dy = 0f
                        },
                        onDragEnd = {
                            // A fast, mostly sideways swipe closes; anything else just moved it.
                            if (abs(dx) > 260f && abs(dx) > 2 * abs(dy)) onSwipeAway() else onDragEnd()
                        },
                    ) { change, amount ->
                        change.consume()
                        dx += amount.x
                        dy += amount.y
                        onDrag(amount.x, amount.y)
                    }
                }.padding(horizontal = (14 * scale).dp, vertical = (10 * scale).dp),
    ) {
        // No animations: one frame per word / line change (battery – a 200 ms colour tween per
        // word kept the bar drawing ~40 frames/s on the Pixel).
        val line = state?.line
        val wordIndex = state?.wordIndex ?: -1
        Text(
            text =
                buildAnnotatedString {
                    when {
                        line == null -> append("♪")
                        line.words.isEmpty() -> append(line.text)
                        else ->
                            line.words.forEachIndexed { i, w ->
                                withStyle(SpanStyle(color = if (i <= wordIndex) Color.White else Color.White.copy(alpha = 0.45f))) {
                                    append(w.text)
                                }
                            }
                    }
                },
            color = Color.White,
            fontSize = (17 * scale).sp,
            lineHeight = (22 * scale).sp,
            fontWeight = FontWeight.Bold,
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
        if (!state?.nextText.isNullOrEmpty()) {
            Text(
                text = state?.nextText.orEmpty(),
                color = Color.White.copy(alpha = 0.5f),
                fontSize = (13 * scale).sp,
                lineHeight = (17 * scale).sp,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
