/*
 * Resona for Android – fork of ArchiveTune (2026) by Rukamori and contributors.
 * GPL-3.0 License
 */

package moe.rukamori.archivetune.resona.radar

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dagger.hilt.EntryPoint
import dagger.hilt.InstallIn
import dagger.hilt.android.EntryPointAccessors
import dagger.hilt.components.SingletonComponent
import moe.rukamori.archivetune.MainActivity
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.resona.extras.ReleaseRadarKey
import moe.rukamori.archivetune.resona.extras.ReleaseRadarNotifyKey
import moe.rukamori.archivetune.utils.dataStore
import moe.rukamori.archivetune.utils.getAsync
import java.time.LocalDate
import java.util.concurrent.TimeUnit

/** Looks for new releases twice a day and announces all of them in one notification. */
class ReleaseRadarWorker(
    context: Context,
    params: WorkerParameters,
) : CoroutineWorker(context, params) {
    override suspend fun doWork(): Result {
        val dataStore = applicationContext.dataStore
        if (!dataStore.getAsync(ReleaseRadarKey, true)) return Result.success()
        val radar = EntryPointAccessors.fromApplication(applicationContext, ReleaseRadarEntryPoint::class.java).releaseRadar()
        // Nothing could be read: try again soon, then leave it to the next period.
        if (!radar.check()) return if (runAttemptCount < MAX_RETRIES) Result.retry() else Result.success()
        // Switched off while the check was running.
        if (!dataStore.getAsync(ReleaseRadarKey, true) || !dataStore.getAsync(ReleaseRadarNotifyKey, true)) return Result.success()
        val news = ReleaseRadar.toAnnounce(radar.state.value ?: return Result.success(), LocalDate.now())
        if (news.isNotEmpty() && ReleaseRadarNotification.show(applicationContext, news)) {
            radar.markNotified(news.map { it.id }.toSet())
        }
        return Result.success()
    }

    companion object {
        private const val WORK_NAME = "resona_release_radar"
        private const val MAX_RETRIES = 2

        fun schedule(
            context: Context,
            enabled: Boolean,
        ) {
            val workManager = WorkManager.getInstance(context)
            if (!enabled) {
                workManager.cancelUniqueWork(WORK_NAME)
                ReleaseRadarNotification.cancel(context)
                return
            }
            val request =
                PeriodicWorkRequestBuilder<ReleaseRadarWorker>(12, TimeUnit.HOURS)
                    .setConstraints(
                        Constraints
                            .Builder()
                            .setRequiredNetworkType(NetworkType.CONNECTED)
                            .setRequiresBatteryNotLow(true)
                            .build(),
                    ).build()
            workManager.enqueueUniquePeriodicWork(WORK_NAME, ExistingPeriodicWorkPolicy.KEEP, request)
        }

        suspend fun scheduleFromSettings(context: Context) = schedule(context, context.dataStore.getAsync(ReleaseRadarKey, true))
    }
}

@EntryPoint
@InstallIn(SingletonComponent::class)
interface ReleaseRadarEntryPoint {
    fun releaseRadar(): ReleaseRadarRepository
}

object ReleaseRadarNotification {
    private const val CHANNEL_ID = "resona_release_radar"
    private const val NOTIFICATION_ID = 9_871
    private const val MAX_LINES = 6

    /** False when notifications are not allowed. */
    fun show(
        context: Context,
        news: List<RadarRelease>,
    ): Boolean {
        val manager = NotificationManagerCompat.from(context)
        if (!manager.areNotificationsEnabled()) return false
        context
            .getSystemService(NotificationManager::class.java)
            .createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.resona_radar_title), NotificationManager.IMPORTANCE_DEFAULT),
            )
        val open =
            PendingIntent.getActivity(
                context,
                NOTIFICATION_ID,
                Intent(context, MainActivity::class.java)
                    .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_SINGLE_TOP)
                    .putExtra("navigate_to", RELEASE_RADAR_ROUTE),
                PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
            )
        val lines = news.map { context.getString(R.string.resona_radar_notification_line, it.artistName, it.title) }
        val style = NotificationCompat.InboxStyle()
        lines.take(MAX_LINES).forEach(style::addLine)
        if (lines.size > MAX_LINES) style.setSummaryText("+${lines.size - MAX_LINES}")
        val notification =
            NotificationCompat
                .Builder(context, CHANNEL_ID)
                .setSmallIcon(R.drawable.small_icon)
                .setContentTitle(context.resources.getQuantityString(title(news), news.size, news.size))
                .setContentText(lines.joinToString())
                .setStyle(style)
                .setContentIntent(open)
                .setAutoCancel(true)
                .build()
        return try {
            manager.notify(NOTIFICATION_ID, notification)
            true
        } catch (_: SecurityException) {
            false
        }
    }

    private fun title(news: List<RadarRelease>): Int =
        when {
            news.all { it.type == RadarReleaseType.ALBUM } -> R.plurals.resona_radar_notification_albums
            news.all { it.type == RadarReleaseType.SINGLE } -> R.plurals.resona_radar_notification_singles
            else -> R.plurals.resona_radar_notification_releases
        }

    fun cancel(context: Context) = NotificationManagerCompat.from(context).cancel(NOTIFICATION_ID)
}
