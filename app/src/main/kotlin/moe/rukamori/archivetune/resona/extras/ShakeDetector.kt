/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.extras

import kotlin.math.sqrt

/**
 * Recognises shaking back and forth from the accelerometer (m/s², gravity included).
 *
 * One hard knock or putting the phone down is not enough: it takes [TURNS] strong pushes in
 * [WINDOW_MS], each against the one before. Walking and running do not count either, because
 * a falling body never gets faster than 9.8 m/s² downwards, which is below [PUSH].
 */
class ShakeDetector {
    private val gravity = FloatArray(3)
    private var hasGravity = false
    private var lastPush: FloatArray? = null
    private val turns = ArrayDeque<Long>()
    private var quietUntilMs = 0L

    /** True once per shake: the next one counts after [PAUSE_MS] and once the phone was still for [STILL_MS]. */
    fun onAcceleration(x: Float, y: Float, z: Float, atMs: Long): Boolean {
        val raw = floatArrayOf(x, y, z)
        if (!hasGravity) {
            raw.copyInto(gravity)
            hasGravity = true
            return false
        }
        val push = FloatArray(3)
        for (i in 0..2) {
            gravity[i] = GRAVITY_SMOOTHING * gravity[i] + (1 - GRAVITY_SMOOTHING) * raw[i]
        }
        // Only the direction is measured, the strength is known: otherwise strong movement would shift it.
        val strength = sqrt(dot(gravity, gravity))
        for (i in 0..2) {
            push[i] = raw[i] - if (strength > 0f) gravity[i] / strength * GRAVITY else 0f
        }
        if (sqrt(dot(push, push)) < PUSH) return false
        if (atMs < quietUntilMs) {
            // Still the same shaking.
            quietUntilMs = maxOf(quietUntilMs, atMs + STILL_MS)
            return false
        }

        val previous = lastPush
        if (previous != null && dot(push, previous) >= 0f) return false
        lastPush = push
        turns.addLast(atMs)
        while (turns.isNotEmpty() && atMs - turns.first() > WINDOW_MS) turns.removeFirst()
        if (turns.size < TURNS) return false

        turns.clear()
        lastPush = null
        quietUntilMs = atMs + PAUSE_MS
        return true
    }

    private fun dot(a: FloatArray, b: FloatArray): Float = a[0] * b[0] + a[1] * b[1] + a[2] * b[2]

    companion object {
        const val PUSH = 13f
        const val TURNS = 5
        const val WINDOW_MS = 1_200L
        const val PAUSE_MS = 2_500L
        const val STILL_MS = 700L
        private const val GRAVITY_SMOOTHING = 0.95f
        private const val GRAVITY = 9.81f
    }
}
