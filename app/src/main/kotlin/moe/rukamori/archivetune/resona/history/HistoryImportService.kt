package moe.rukamori.archivetune.resona.history

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.net.Uri
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import moe.rukamori.archivetune.MainActivity
import moe.rukamori.archivetune.R
import moe.rukamori.archivetune.db.MusicDatabase
import javax.inject.Inject

/**
 * Round 18 point 3: foreground service for the history import, so reading, the Last.fm
 * download and the song search continue when the app is left. Shows the progress as a
 * notification and stops itself as soon as the preview (or the result) is ready.
 */
@AndroidEntryPoint
class HistoryImportService : Service() {
    @Inject lateinit var database: MusicDatabase

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private var work: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(
        intent: Intent?,
        flags: Int,
        startId: Int,
    ): Int {
        if (intent?.action == ACTION_CANCEL) {
            work?.cancel()
            HistoryImporter.reset()
            stopSelf()
            return START_NOT_STICKY
        }
        createChannel(this)
        val notification = notification(getString(R.string.resona_history_import_running), 0, 0)
        ServiceCompat.startForeground(
            this,
            NOTIFICATION_ID,
            notification,
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        if (work?.isActive == true) return START_NOT_STICKY
        val action = intent?.action
        val uris =
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                intent?.getParcelableArrayListExtra(EXTRA_URIS, Uri::class.java)
            } else {
                @Suppress("DEPRECATION")
                intent?.getParcelableArrayListExtra(EXTRA_URIS)
            }.orEmpty()
        val user = intent?.getStringExtra(EXTRA_LASTFM_USER)
        work =
            scope.launch {
                val progress = launch { showProgress() }
                try {
                    when (action) {
                        ACTION_COMMIT -> HistoryImporter.commit(database)
                        else -> HistoryImporter.analyze(this@HistoryImportService, database, uris, user)
                    }
                } finally {
                    progress.cancel()
                    ServiceCompat.stopForeground(this@HistoryImportService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                    showResult()
                    stopSelf()
                }
            }
        return START_NOT_STICKY
    }

    private suspend fun showProgress() {
        val manager = getSystemService(NotificationManager::class.java)
        HistoryImporter.state.collectLatest { state ->
            val text =
                when (state) {
                    is HistoryImporter.State.Running -> HistoryImportTexts.phase(this, state)
                    HistoryImporter.State.Importing -> getString(R.string.resona_history_import_writing)
                    else -> return@collectLatest
                }
            val running = state as? HistoryImporter.State.Running
            manager?.notify(NOTIFICATION_ID, notification(text, running?.done ?: 0, running?.total ?: 0))
        }
    }

    /** After leaving the app: a normal notification that the preview / result is ready. */
    private fun showResult() {
        val text =
            when (val state = HistoryImporter.state.value) {
                is HistoryImporter.State.Preview -> getString(R.string.resona_history_import_preview_ready)
                is HistoryImporter.State.Done -> getString(R.string.resona_history_import_done, state.events + state.skips)
                is HistoryImporter.State.Failed -> HistoryImportTexts.failure(this, state.reason)
                else -> return
            }
        getSystemService(NotificationManager::class.java)?.notify(
            NOTIFICATION_ID + 1,
            NotificationCompat
                .Builder(this, CHANNEL_ID)
                .setSmallIcon(R.drawable.history)
                .setContentTitle(getString(R.string.resona_history_import_title))
                .setContentText(text)
                .setAutoCancel(true)
                .setContentIntent(
                    PendingIntent.getActivity(
                        this,
                        0,
                        Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                        PendingIntent.FLAG_IMMUTABLE,
                    ),
                ).build(),
        )
    }

    private fun notification(
        text: String,
        done: Int,
        total: Int,
    ) = NotificationCompat
        .Builder(this, CHANNEL_ID)
        .setSmallIcon(R.drawable.history)
        .setContentTitle(getString(R.string.resona_history_import_title))
        .setContentText(text)
        .setOnlyAlertOnce(true)
        .setOngoing(true)
        .setProgress(total, done, total == 0)
        .setContentIntent(
            PendingIntent.getActivity(
                this,
                0,
                Intent(this, MainActivity::class.java).addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP),
                PendingIntent.FLAG_IMMUTABLE,
            ),
        ).addAction(
            0,
            getString(R.string.cancel),
            PendingIntent.getService(
                this,
                1,
                Intent(this, HistoryImportService::class.java).setAction(ACTION_CANCEL),
                PendingIntent.FLAG_IMMUTABLE,
            ),
        ).build()

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    companion object {
        private const val CHANNEL_ID = "history_import"
        private const val NOTIFICATION_ID = 0x5218
        private const val ACTION_ANALYZE = "dev.jackderganove.resona.HISTORY_IMPORT_ANALYZE"
        private const val ACTION_COMMIT = "dev.jackderganove.resona.HISTORY_IMPORT_COMMIT"
        private const val ACTION_CANCEL = "dev.jackderganove.resona.HISTORY_IMPORT_CANCEL"
        private const val EXTRA_URIS = "uris"
        private const val EXTRA_LASTFM_USER = "lastfm_user"

        private fun createChannel(context: Context) {
            if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
            context.getSystemService(NotificationManager::class.java)?.createNotificationChannel(
                NotificationChannel(CHANNEL_ID, context.getString(R.string.resona_history_import_title), NotificationManager.IMPORTANCE_LOW),
            )
        }

        fun analyzeFiles(
            context: Context,
            uris: List<Uri>,
        ) = ContextCompat.startForegroundService(
            context,
            Intent(context, HistoryImportService::class.java)
                .setAction(ACTION_ANALYZE)
                .putParcelableArrayListExtra(EXTRA_URIS, ArrayList(uris))
                .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
        )

        fun analyzeLastFm(
            context: Context,
            user: String,
        ) = ContextCompat.startForegroundService(
            context,
            Intent(context, HistoryImportService::class.java).setAction(ACTION_ANALYZE).putExtra(EXTRA_LASTFM_USER, user),
        )

        fun commit(context: Context) =
            ContextCompat.startForegroundService(context, Intent(context, HistoryImportService::class.java).setAction(ACTION_COMMIT))

        fun cancel(context: Context) = context.startService(Intent(context, HistoryImportService::class.java).setAction(ACTION_CANCEL))
    }
}
