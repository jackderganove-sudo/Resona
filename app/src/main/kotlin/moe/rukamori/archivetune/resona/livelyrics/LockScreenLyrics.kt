/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.livelyrics

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.os.Build
import android.provider.Settings
import android.util.Log
import androidx.core.app.NotificationCompat
import androidx.core.net.toUri
import androidx.datastore.preferences.core.booleanPreferencesKey
import moe.rukamori.archivetune.R

/** Setting: lyrics on the lock screen while music plays (round 16, off by default). */
val ResonaLockScreenLyricsKey = booleanPreferencesKey("resona_lock_screen_lyrics")

/**
 * Starts [LockScreenLyricsActivity] when the screen goes off. Android blocks activity
 * starts from the background; a full-screen notification is the allowed way (like an
 * alarm clock). Since Android 14 the user grants that per app ("Full-screen
 * notifications"); without it Resona tries a direct start (allowed e.g. while the
 * floating lyrics are shown) and otherwise does nothing.
 */
object LockScreenLyrics {
    const val NOTIFICATION_ID = 0x5E50
    private const val CHANNEL_ID = "resona_lock_screen_lyrics"

    fun canUseFullScreen(context: Context): Boolean =
        Build.VERSION.SDK_INT < 34 ||
            context.getSystemService(NotificationManager::class.java)?.canUseFullScreenIntent() == true

    /** Settings page where the user allows full-screen notifications for Resona. */
    fun fullScreenSettingsIntent(context: Context): Intent =
        if (Build.VERSION.SDK_INT >= 34) {
            Intent(Settings.ACTION_MANAGE_APP_USE_FULL_SCREEN_INTENT, "package:${context.packageName}".toUri())
        } else {
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, context.packageName)
        }

    fun onScreenOff(context: Context) {
        val intent =
            Intent(context, LockScreenLyricsActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_NO_USER_ACTION)
        if (canUseFullScreen(context)) {
            val manager = context.getSystemService(NotificationManager::class.java) ?: return
            manager.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.resona_lock_screen_lyrics), NotificationManager.IMPORTANCE_HIGH).apply {
                    setSound(null, null)
                    enableVibration(false)
                    setShowBadge(false)
                },
            )
            val pending =
                PendingIntent.getActivity(context, 0, intent, PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT)
            val notification =
                NotificationCompat
                    .Builder(context, CHANNEL_ID)
                    .setSmallIcon(R.drawable.small_icon)
                    .setContentTitle(context.getString(R.string.resona_lock_screen_lyrics))
                    .setCategory(NotificationCompat.CATEGORY_STATUS)
                    .setPriority(NotificationCompat.PRIORITY_HIGH)
                    // No setSilent(): it groups the notification with "alert only the summary",
                    // and SystemUI then drops the full-screen intent. The channel has no sound.
                    .setTimeoutAfter(10_000)
                    .setFullScreenIntent(pending, true)
                    .build()
            runCatching { manager.notify(NOTIFICATION_ID, notification) }
                .onFailure { Log.w("ResonaLiveLyrics", "lock screen notification failed", it) }
            // Do Not Disturb hides full-screen intents while the screen is off. Then also try a
            // direct start (allowed e.g. with "display over other apps"); Android ignores it
            // otherwise, the singleInstance activity never opens twice.
            val filter = manager.currentInterruptionFilter
            if (filter != NotificationManager.INTERRUPTION_FILTER_ALL && filter != NotificationManager.INTERRUPTION_FILTER_UNKNOWN) {
                Log.i("ResonaLiveLyrics", "lock screen: do not disturb on (filter=$filter), direct start too")
                runCatching { context.startActivity(intent) }
                    .onFailure { Log.i("ResonaLiveLyrics", "lock screen start not allowed: ${it.javaClass.simpleName}") }
            }
        } else {
            runCatching { context.startActivity(intent) }
                .onFailure { Log.i("ResonaLiveLyrics", "lock screen start not allowed: ${it.javaClass.simpleName}") }
        }
    }
}
