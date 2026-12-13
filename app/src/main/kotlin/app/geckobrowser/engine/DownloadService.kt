package app.geckobrowser.engine

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import app.geckobrowser.MainActivity
import app.geckobrowser.R
import app.geckobrowser.graph
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.sample
import kotlinx.coroutines.launch

/**
 * Keeps downloads running while the browser is in the background (Android may otherwise stop the app),
 * with one progress notification and a "Pause all" button.
 */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watcher: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    @OptIn(kotlinx.coroutines.FlowPreview::class)
    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_PAUSE_ALL) { graph.downloads.pauseAll(); return START_NOT_STICKY }
        val first = build(emptyMap())
        val type = if (Build.VERSION.SDK_INT >= 29) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0
        runCatching { ServiceCompat.startForeground(this, NOTIFICATION_ID, first, type) }.onFailure { stopSelf(); return START_NOT_STICKY }
        if (watcher == null) watcher = scope.launch {
            graph.downloads.active.sample(1000).collect { m ->
                if (m.isEmpty()) return@collect
                getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, build(m))
            }
        }
        return START_NOT_STICKY
    }

    private fun build(m: Map<String, Triple<String, Long, Long>>): Notification {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
        val done = m.values.sumOf { it.second }; val total = m.values.sumOf { it.third.coerceAtLeast(0) }
        val known = m.values.all { it.third > 0 }
        val title = when (m.size) { 0 -> "Preparing download…"; 1 -> "Downloading ${m.values.first().first}"; else -> "Downloading ${m.size} files" }
        val text = if (known && total > 0) "${mb(done)} of ${mb(total)}" else mb(done)
        val open = PendingIntent.getActivity(this, 1, Intent(this, MainActivity::class.java).setAction("app.geckobrowser.DOWNLOADS"), PendingIntent.FLAG_IMMUTABLE)
        val pause = PendingIntent.getService(this, 2, Intent(this, DownloadService::class.java).setAction(ACTION_PAUSE_ALL), PendingIntent.FLAG_IMMUTABLE)
        return NotificationCompat.Builder(this, CHANNEL).setSmallIcon(R.drawable.ic_stat_browser).setContentTitle(title).setContentText(text)
            .setOngoing(true).setOnlyAlertOnce(true).setContentIntent(open)
            .setProgress(100, if (known && total > 0) (done * 100 / total).toInt() else 0, !(known && total > 0))
            .addAction(0, "Pause all", pause).build()
    }

    private fun mb(b: Long) = if (b < 1024 * 1024) "${b / 1024} KB" else "%.1f MB".format(b / 1048576.0)

    override fun onDestroy() { scope.cancel(); super.onDestroy() }

    companion object {
        private const val CHANNEL = "downloads"
        private const val NOTIFICATION_ID = 4711
        const val ACTION_PAUSE_ALL = "app.geckobrowser.PAUSE_ALL_DOWNLOADS"

        fun start(context: Context) {
            // Starting from the background can be refused on Android 12+; the download still runs while the app lives.
            runCatching { ContextCompat.startForegroundService(context, Intent(context, DownloadService::class.java)) }
        }

        fun stop(context: Context) { runCatching { context.stopService(Intent(context, DownloadService::class.java)) } }
    }
}
