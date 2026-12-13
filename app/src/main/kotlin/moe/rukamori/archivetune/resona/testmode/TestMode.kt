/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.resona.testmode

import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flow
import moe.rukamori.archivetune.constants.DevTestModeUntilKey
import moe.rukamori.archivetune.constants.PauseListenHistoryKey
import moe.rukamori.archivetune.utils.get

/**
 * Resona test mode: while active, playback is not written to the local listen history /
 * statistics, not registered with YouTube (watch history, recommendations), not scrobbled
 * to Last.fm / ListenBrainz, and searches are not saved. Meant for automated test sessions
 * on the owner's own phone, so they don't distort history and recommendations.
 *
 * Stored as "active until" epoch ms in [DevTestModeUntilKey], so a test session that never
 * switches it off again (crash, timeout) cannot pause the history forever.
 */
object TestMode {
    /** Value for "on until switched off" (developer options switch). */
    const val FOREVER: Long = Long.MAX_VALUE

    /** Default duration when switched on via adb without an explicit duration. */
    const val DEFAULT_ADB_MINUTES: Int = 240

    fun isActive(
        until: Long?,
        now: Long = System.currentTimeMillis(),
    ): Boolean = until != null && until > now

    /** Emits every minute, so flows that depend on [isActive] notice the expiry. */
    val expiryTicker: Flow<Unit> =
        flow {
            while (true) {
                emit(Unit)
                delay(60_000L)
            }
        }
}

fun Preferences.listenHistoryPaused(): Boolean =
    this[PauseListenHistoryKey] == true || TestMode.isActive(this[DevTestModeUntilKey])

fun DataStore<Preferences>.listenHistoryPaused(): Boolean =
    get(PauseListenHistoryKey, false) || TestMode.isActive(get(DevTestModeUntilKey, 0L))
