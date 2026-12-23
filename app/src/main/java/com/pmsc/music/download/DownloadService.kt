package com.pmsc.music.download

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.lifecycle.LifecycleService
import androidx.lifecycle.lifecycleScope
import com.pmsc.music.MainActivity
import com.pmsc.music.PMscApp
import com.pmsc.music.R
import com.pmsc.music.util.NetworkPolicy
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch

/**
 * Servicio en primer plano que vacía la cola de descargas respetando el número de descargas
 * paralelas configurado (1 a 5).
 */
class DownloadService : LifecycleService() {

    private var loop: Job? = null
    private val running = mutableSetOf<Job>()

    override fun onCreate() {
        super.onCreate()
        val nm = getSystemService(NotificationManager::class.java)
        nm.createNotificationChannel(
            NotificationChannel(CHANNEL, getString(R.string.channel_downloads), NotificationManager.IMPORTANCE_LOW)
        )
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        super.onStartCommand(intent, flags, startId)
        ServiceCompat.startForeground(
            this, NOTIFICATION_ID, notification("Preparando descargas…", 0, 0),
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC else 0,
        )
        if (loop?.isActive != true) loop = lifecycleScope.launch { runQueue() }
        return START_STICKY
    }

    private suspend fun runQueue() {
        val c = (application as PMscApp).container
        val dao = c.db.downloadDao()
        dao.requeueInterrupted()
        var done = 0
        while (lifecycleScope.isActive) {
            running.removeAll { !it.isActive }
            val settings = c.settings.current()

            // Red no permitida (p. ej. "solo Wi-Fi" y se cambió a datos): pausar y esperar.
            if (!NetworkPolicy.allows(this, settings.downloadNetwork)) {
                if (running.isNotEmpty()) {
                    running.forEach { it.cancel() }
                    running.forEach { it.join() }
                    running.clear()
                    // Las canciones interrumpidas vuelven a la cola y se reintentan desde el inicio.
                    dao.requeueInterrupted()
                }
                val pending = dao.pendingCount()
                if (pending == 0) break
                updateNotification(
                    "${NetworkPolicy.waitingReason(this, settings.downloadNetwork)} · en cola $pending",
                    done, done + pending,
                )
                delay(2000)
                continue
            }

            val limit = settings.parallelDownloads
            while (running.size < limit) {
                val task = dao.claimNext() ?: break
                running += lifecycleScope.launch {
                    c.downloads.process(task)
                    done++
                }
            }
            val pending = dao.pendingCount()
            if (pending == 0 && running.isEmpty()) break
            updateNotification("Descargando ${running.size} · en cola ${pending - running.size}", done, done + pending)
            delay(700)
        }
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    /**
     * Android 15+ limita los servicios "dataSync" a 6 h por día. Al agotarse se detiene el servicio;
     * la cola sigue guardada en Room y se reanuda la próxima vez que se inicien descargas.
     */
    override fun onTimeout(startId: Int, fgsType: Int) {
        loop?.cancel()
        ServiceCompat.stopForeground(this, ServiceCompat.STOP_FOREGROUND_REMOVE)
        stopSelf()
    }

    private fun updateNotification(text: String, progress: Int, max: Int) {
        getSystemService(NotificationManager::class.java).notify(NOTIFICATION_ID, notification(text, progress, max))
    }

    private fun notification(text: String, progress: Int, max: Int) =
        NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle("PMsc")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setProgress(max, progress, max == 0)
            .setContentIntent(
                PendingIntent.getActivity(
                    this, 0, Intent(this, MainActivity::class.java),
                    PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
                )
            )
            .build()

    companion object {
        private const val CHANNEL = "downloads"
        private const val NOTIFICATION_ID = 2001
    }
}
