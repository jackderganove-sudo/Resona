/*
 * ArchiveTune (2026)
 * © Rukamori — github.com/rukamori
 * GPL-3.0 License | Contributors: see git history
 * Do not remove or alter this notice. - Per GPL-3.0 Section 4 & Section 5
 */

package moe.rukamori.archivetune.resona.testmode

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import androidx.datastore.preferences.core.edit
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.constants.DevTestModeUntilKey
import moe.rukamori.archivetune.utils.dataStore
import timber.log.Timber
import java.time.Instant

/**
 * Switches the test mode from adb (protected by android.permission.DUMP, which only the
 * shell / root hold). Explicit component is required:
 *
 *   adb shell am broadcast -n <appId>/moe.rukamori.archivetune.resona.testmode.TestModeReceiver \
 *       -a dev.jackderganove.resona.TEST_MODE --ez enabled true [--ei minutes 240]
 *
 * enabled=false switches it off; without "enabled" the current state is only reported.
 * minutes<=0 means "until switched off". The result line (data=...) reports the state.
 */
class TestModeReceiver : BroadcastReceiver() {
    override fun onReceive(
        context: Context,
        intent: Intent,
    ) {
        if (intent.action != ACTION) return
        val pendingResult = goAsync()
        val dataStore = context.applicationContext.dataStore
        CoroutineScope(Dispatchers.IO).launch {
            try {
                if (intent.hasExtra(EXTRA_ENABLED)) {
                    val enabled = intent.getBooleanExtra(EXTRA_ENABLED, false)
                    val minutes = intent.getIntExtra(EXTRA_MINUTES, TestMode.DEFAULT_ADB_MINUTES)
                    val until =
                        when {
                            !enabled -> 0L
                            minutes <= 0 -> TestMode.FOREVER
                            else -> System.currentTimeMillis() + minutes * 60_000L
                        }
                    dataStore.edit { it[DevTestModeUntilKey] = until }
                }
                val until = dataStore.data.first()[DevTestModeUntilKey] ?: 0L
                val state =
                    when {
                        !TestMode.isActive(until) -> "testmode=off"
                        until == TestMode.FOREVER -> "testmode=on until=manual"
                        else -> "testmode=on until=${Instant.ofEpochMilli(until)}"
                    }
                Timber.tag(TAG).i(state)
                pendingResult.resultCode = 1
                pendingResult.resultData = state
            } catch (error: Exception) {
                Timber.tag(TAG).w(error, "test mode broadcast failed")
                pendingResult.resultData = "testmode=error ${error.message}"
            } finally {
                pendingResult.finish()
            }
        }
    }

    companion object {
        const val ACTION = "dev.jackderganove.resona.TEST_MODE"
        const val EXTRA_ENABLED = "enabled"
        const val EXTRA_MINUTES = "minutes"
        private const val TAG = "ResonaTestMode"
    }
}
