package com.musicconverter.app

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch

/**
 * Keeps the process alive (and the CPU awake) while a playlist is converting,
 * and shows progress in a notification. The actual work is done by [Converter].
 */
class ConversionService : Service() {

    private data class Snapshot(val phase: Phase, val text: String, val done: Int, val total: Int)

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Main)
    private var watcher: Job? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            Converter.cancel()
            // The watcher below stops the service once the converter reports it is idle.
            // If nothing is running, make sure we still go away.
            if (!Converter.state.value.busy) stopSelf()
            return START_NOT_STICKY
        }

        createChannel()
        startForeground(
            NOTIFICATION_ID,
            buildOngoing("Starting...", 0, 0),
            ServiceInfo.FOREGROUND_SERVICE_TYPE_DATA_SYNC
        )

        if (wakeLock == null) {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MusicConverter:convert").apply {
                acquire(6L * 60 * 60 * 1000)
            }
        }

        if (watcher == null) {
            watcher = scope.launch {
                Converter.state
                    .map { s ->
                        Snapshot(s.phase, s.progressLabel, s.doneCount, s.songs.size)
                    }
                    .distinctUntilChanged()
                    .collect { snap ->
                        if (snap.phase == Phase.CONVERTING) {
                            notificationManager().notify(
                                NOTIFICATION_ID,
                                buildOngoing(snap.text, snap.done, snap.total)
                            )
                        } else {
                            postFinished()
                            stopSelf()
                        }
                    }
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        watcher?.cancel()
        scope.cancel()
        wakeLock?.let { if (it.isHeld) it.release() }
        wakeLock = null
        super.onDestroy()
    }

    // ---- notifications ----------------------------------------------------

    private fun notificationManager() =
        getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager

    private fun createChannel() {
        val channel = NotificationChannel(
            CHANNEL_ID, "Playlist conversion", NotificationManager.IMPORTANCE_LOW
        )
        notificationManager().createNotificationChannel(channel)
    }

    private fun openAppIntent(): PendingIntent =
        PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

    private fun buildOngoing(text: String, done: Int, total: Int): Notification {
        val stop = PendingIntent.getService(
            this, 1,
            Intent(this, ConversionService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download)
            .setContentTitle("Converting playlist")
            .setContentText(text)
            .setProgress(total, done, total == 0)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(openAppIntent())
            .addAction(0, "Stop", stop)
            .build()
    }

    private fun postFinished() {
        val summary = Converter.state.value.summary ?: return
        val text = buildString {
            append("${summary.completed} converted")
            if (summary.failed > 0) append(", ${summary.failed} failed")
            if (summary.skipped > 0) append(", ${summary.skipped} skipped")
            if (summary.stopped) append(" (stopped)")
        }
        val n = NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.stat_sys_download_done)
            .setContentTitle("Conversion finished")
            .setContentText(text)
            .setAutoCancel(true)
            .setContentIntent(openAppIntent())
            .build()
        notificationManager().notify(RESULT_NOTIFICATION_ID, n)
    }

    companion object {
        private const val CHANNEL_ID = "conversion"
        private const val NOTIFICATION_ID = 1
        private const val RESULT_NOTIFICATION_ID = 2
        private const val ACTION_START = "com.musicconverter.app.START"
        private const val ACTION_STOP = "com.musicconverter.app.STOP"

        fun start(context: Context) {
            ContextCompat.startForegroundService(
                context,
                Intent(context, ConversionService::class.java).setAction(ACTION_START)
            )
        }
    }
}
