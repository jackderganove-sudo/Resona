/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.livelyrics

import android.app.KeyguardManager
import android.app.NotificationManager
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectVerticalDragGestures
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
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.SpanStyle
import androidx.compose.ui.text.buildAnnotatedString
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.withStyle
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import kotlinx.coroutines.delay
import moe.rukamori.archivetune.R

/**
 * Round 16: lyrics on the lock screen (showWhenLocked, never turns the screen on).
 * Started by MusicService when the screen goes off while a song with synced lyrics
 * plays. Closes on unlock, swipe up, when playback stays paused for a minute, or when
 * the song has no synced lyrics. Redraws only when the line or word changes.
 */
class LockScreenLyricsActivity : ComponentActivity() {
    private val unlockReceiver =
        object : BroadcastReceiver() {
            override fun onReceive(
                context: Context,
                intent: Intent,
            ) {
                if (intent.action == Intent.ACTION_USER_PRESENT) finish()
            }
        }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setShowWhenLocked(true)
        setTurnScreenOn(false)
        getSystemService(NotificationManager::class.java)?.cancel(LockScreenLyrics.NOTIFICATION_ID)
        android.util.Log.i("ResonaLiveLyrics", "lock screen view created")
        registerReceiver(unlockReceiver, IntentFilter(Intent.ACTION_USER_PRESENT))
        ResonaLiveLyrics.acquire()
        setContent {
            val state by ResonaLiveLyrics.state.collectAsStateWithLifecycle()
            val lines by ResonaLiveLyrics.lines.collectAsStateWithLifecycle()
            LaunchedEffect(lines.isEmpty()) {
                if (lines.isEmpty()) {
                    delay(3_000)
                    finish()
                }
            }
            LaunchedEffect(state?.playing) {
                if (state?.playing == false) {
                    delay(60_000)
                    finish()
                }
            }
            LockScreenLyricsContent(state = state, onClose = ::closeToLockScreen)
        }
    }

    /** Back to the normal lock screen (the user still has to unlock as usual). */
    private fun closeToLockScreen() {
        finish()
    }

    override fun onDestroy() {
        ResonaLiveLyrics.release()
        runCatching { unregisterReceiver(unlockReceiver) }
        super.onDestroy()
    }

    override fun onResume() {
        super.onResume()
        // Opened while unlocked (e.g. from recents): not a lock-screen view. Only with the
        // screen on – right after "screen off" the keyguard locks with a delay.
        val interactive = getSystemService(android.os.PowerManager::class.java)?.isInteractive == true
        if (interactive && getSystemService(KeyguardManager::class.java)?.isKeyguardLocked == false) finish()
    }
}

@Composable
private fun LockScreenLyricsContent(
    state: LiveLyricsState?,
    onClose: () -> Unit,
) {
    Box(
        modifier =
            Modifier
                .fillMaxSize()
                .background(Brush.verticalGradient(listOf(Color(0xFF101418), Color(0xFF000000))))
                .pointerInput(Unit) {
                    var total = 0f
                    detectVerticalDragGestures(
                        onDragStart = { total = 0f },
                        onDragEnd = { if (total < -200f) onClose() },
                    ) { _, dragAmount -> total += dragAmount }
                }.systemBarsPadding()
                .padding(horizontal = 28.dp, vertical = 24.dp),
    ) {
        Column(modifier = Modifier.fillMaxSize(), verticalArrangement = Arrangement.Center) {
            // No slide between lines: on the 120 Hz Pixel a 320 ms transition per line made
            // ~460 frames in 30 s; now one frame per line / word change.
            LineText(line = state?.line, wordIndex = state?.wordIndex ?: -1)
            Spacer(Modifier.height(20.dp))
            Text(
                text = state?.nextText.orEmpty(),
                color = Color.White.copy(alpha = 0.45f),
                fontSize = 22.sp,
                lineHeight = 28.sp,
                fontWeight = FontWeight.SemiBold,
            )
        }
        Row(
            modifier = Modifier.align(Alignment.BottomCenter).fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceEvenly,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            ControlButton(R.drawable.skip_previous, R.string.resona_live_lyrics_previous) {
                ResonaLiveLyrics.controls?.invoke(ResonaLiveLyrics.Control.PREVIOUS)
            }
            ControlButton(
                if (state?.playing == false) R.drawable.play else R.drawable.pause,
                if (state?.playing == false) R.string.play else R.string.resona_live_lyrics_pause,
                big = true,
            ) { ResonaLiveLyrics.controls?.invoke(ResonaLiveLyrics.Control.PLAY_PAUSE) }
            ControlButton(R.drawable.skip_next, R.string.resona_live_lyrics_next) {
                ResonaLiveLyrics.controls?.invoke(ResonaLiveLyrics.Control.NEXT)
            }
        }
        Text(
            text = stringResource(R.string.resona_live_lyrics_swipe_hint),
            color = Color.White.copy(alpha = 0.35f),
            fontSize = 12.sp,
            textAlign = TextAlign.Center,
            modifier = Modifier.align(Alignment.TopCenter).fillMaxWidth(),
        )
    }
}

/** Sung words bright, the rest dim; each word fades in when it starts (no frame loop). */
@Composable
private fun LineText(
    line: LiveLine?,
    wordIndex: Int,
) {
    if (line == null) {
        Text("♪", color = Color.White.copy(alpha = 0.6f), fontSize = 34.sp)
        return
    }
    // Word highlight in one step: one frame per word instead of a 220 ms tween each (a tween
    // per word kept the screen drawing almost continuously). Line changes still slide.
    val colors =
        line.words.mapIndexed { index, _ ->
            if (index <= wordIndex) Color.White else Color.White.copy(alpha = 0.38f)
        }
    Text(
        text =
            buildAnnotatedString {
                if (line.words.isEmpty()) {
                    withStyle(SpanStyle(color = Color.White)) { append(line.text) }
                } else {
                    line.words.forEachIndexed { index, word ->
                        withStyle(SpanStyle(color = colors[index])) { append(word.text) }
                    }
                }
            },
        fontSize = 34.sp,
        lineHeight = 42.sp,
        fontWeight = FontWeight.Bold,
    )
}

@Composable
private fun ControlButton(
    icon: Int,
    label: Int,
    big: Boolean = false,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(if (big) 72.dp else 56.dp)) {
        Icon(
            painter = painterResource(icon),
            contentDescription = stringResource(label),
            tint = Color.White,
            modifier = Modifier.size(if (big) 40.dp else 30.dp),
        )
    }
}
