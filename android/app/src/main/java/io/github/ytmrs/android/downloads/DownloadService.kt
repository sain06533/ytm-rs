package io.github.ytmrs.android.downloads

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import io.github.ytmrs.android.R
import io.github.ytmrs.android.YtmApplication
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

/** Keeps the process alive, with a progress notification, while the download queue runs. */
class DownloadService : Service() {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var job: Job? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val manager = (application as YtmApplication).container.downloads
        ensureChannel()
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification(manager.queue.value),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC,
        )
        if (job?.isActive != true) {
            job = scope.launch {
                // Something may be queued just as the queue runs dry: go round again if so.
                do {
                    manager.runQueue(onChange = { update(manager.queue.value) })
                } while (manager.queue.value.any { it.status == DownloadManager.Status.QUEUED })
                ServiceCompat.stopForeground(this@DownloadService, ServiceCompat.STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
        }
        return START_NOT_STICKY
    }

    // Android 15 limits how long a data-sync service may run; stop cleanly when it says so.
    override fun onTimeout(startId: Int, fgsType: Int) {
        job?.cancel()
        stopSelf()
    }

    override fun onDestroy() {
        scope.cancel()
        super.onDestroy()
    }

    private fun update(queue: List<DownloadManager.Item>) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(queue))
    }

    private fun notification(queue: List<DownloadManager.Item>): Notification {
        val total = queue.size
        val finished = queue.count { it.status == DownloadManager.Status.DONE }
        val current = queue.firstOrNull { it.status == DownloadManager.Status.DOWNLOADING }
        val builder = NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_download)
            .setContentTitle(if (total > 1) "Downloading ${finished + 1} of $total" else "Downloading")
            .setContentText(current?.track?.title ?: "Getting ready")
            .setOnlyAlertOnce(true)
            .setOngoing(true)
        if (current != null && current.total > 0) {
            builder.setProgress(100, (current.done * 100 / current.total).toInt(), false)
        } else {
            builder.setProgress(0, 0, true)
        }
        return builder.build()
    }

    private fun ensureChannel() {
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(NotificationChannel(CHANNEL, "Downloads", NotificationManager.IMPORTANCE_LOW))
    }

    private companion object {
        const val CHANNEL = "downloads"
        const val NOTIFICATION_ID = 42
    }
}
