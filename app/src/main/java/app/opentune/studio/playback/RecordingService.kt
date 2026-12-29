package app.opentune.studio.playback

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager
import android.util.Log
import androidx.core.app.NotificationCompat

/**
 * Foreground microphone service for an in-progress capture. Started only once
 * [app.opentune.studio.audio.engine.AndroidAudioEngine.startRecording] succeeds
 * (after count-in), stopped when capture stops. Stop action uses
 * [RecordingController.stopAndSave] so a backgrounded app still saves one take.
 */
class RecordingService : Service() {

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
        acquireWakeLock()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // Save off the main thread (stopRecording joins the capture thread).
            // stopRecording also stopService's this service; onDestroy drops the notification.
            val app = applicationContext
            Thread({
                runCatching { RecordingController.stopAndSave(app) }
                Handler(Looper.getMainLooper()).post {
                    runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
                    stopSelf()
                }
            }, "opentune-rec-stop").apply { isDaemon = true }.start()
            return START_NOT_STICKY
        }
        val notification = buildNotification()
        try {
            if (Build.VERSION.SDK_INT >= 30) {
                startForeground(
                    NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE,
                )
            } else {
                startForeground(NOTIF_ID, notification)
            }
        } catch (t: RuntimeException) {
            Log.w(TAG, "startForeground failed: ${t.message}")
            stopSelf()
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        releaseWakeLock()
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val stop = Intent(this, RecordingService::class.java).setAction(ACTION_STOP)
        val stopPi = PendingIntent.getService(
            this,
            2,
            stop,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_btn_speak_now)
            .setContentTitle("Recording")
            .setContentText("Microphone")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setUsesChronometer(true)
            .setWhen(System.currentTimeMillis())
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopPi)
            .build()
    }

    private fun acquireWakeLock() {
        if (wakeLock != null) return
        val pm = getSystemService(PowerManager::class.java) ?: return
        wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "opentune:recording").apply {
            setReferenceCounted(false)
            acquire(4 * 60 * 60 * 1000L)
        }
    }

    private fun releaseWakeLock() {
        try {
            wakeLock?.let { if (it.isHeld) it.release() }
        } catch (_: RuntimeException) {
        }
        wakeLock = null
    }

    companion object {
        const val ACTION_START = "app.opentune.studio.playback.RECORD_START"
        const val ACTION_STOP = "app.opentune.studio.playback.RECORD_STOP"
        const val CHANNEL_ID = "opentune_recording"
        const val CHANNEL_NAME = "Recording"
        private const val NOTIF_ID = 42
        private const val TAG = "OpenTuneRecording"

        fun start(context: Context) {
            val app = context.applicationContext
            val intent = Intent(app, RecordingService::class.java).setAction(ACTION_START)
            try {
                app.startForegroundService(intent)
            } catch (t: RuntimeException) {
                Log.w(TAG, "startForegroundService failed: ${t.message}")
            }
        }

        fun stop(context: Context) {
            val app = context.applicationContext
            try {
                app.stopService(Intent(app, RecordingService::class.java))
            } catch (t: RuntimeException) {
                Log.w(TAG, "stopService failed: ${t.message}")
            }
        }

        fun ensureChannel(context: Context) {
            if (Build.VERSION.SDK_INT < 26) return
            val nm = context.getSystemService(NotificationManager::class.java) ?: return
            if (nm.getNotificationChannel(CHANNEL_ID) != null) return
            val channel = NotificationChannel(
                CHANNEL_ID,
                CHANNEL_NAME,
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Shows an in-progress microphone recording"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }
}
