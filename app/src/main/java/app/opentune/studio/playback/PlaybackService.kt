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
import android.os.IBinder
import android.util.Log
import androidx.core.app.NotificationCompat
import app.opentune.studio.App

/**
 * Ongoing "Playback" notification while [app.opentune.studio.audio.engine.AndroidAudioEngine.play]
 * is running. Stop calls [App.engine] stopPlayback, which also stops this service.
 * No androidx.media session — a plain foreground notification only.
 *
 * AUDIOFOCUS_LOSS_TRANSIENT_CAN_DUCK is handled in the engine by lowering
 * AudioTrack volume to 0.2 rather than stopping.
 */
class PlaybackService : Service() {

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        ensureChannel(this)
    }

    override fun onDestroy() {
        runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
        super.onDestroy()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            // stopPlayback stops this service; onDestroy removes the notification.
            runCatching { App.engine(this).stopPlayback() }
            runCatching { stopForeground(STOP_FOREGROUND_REMOVE) }
            stopSelf()
            return START_NOT_STICKY
        }
        val title = intent?.getStringExtra(EXTRA_TITLE)?.ifBlank { null } ?: "Playback"
        val notification = buildNotification(title)
        try {
            if (Build.VERSION.SDK_INT >= 29) {
                startForeground(
                    NOTIF_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK,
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

    private fun buildNotification(title: String): Notification {
        val stop = Intent(this, PlaybackService::class.java).setAction(ACTION_STOP)
        val stopPi = PendingIntent.getService(
            this,
            1,
            stop,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setContentTitle(title)
            .setContentText("Playing")
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_TRANSPORT)
            .addAction(android.R.drawable.ic_media_pause, "Stop", stopPi)
            .build()
    }

    companion object {
        const val ACTION_START = "app.opentune.studio.playback.PLAYBACK_START"
        const val ACTION_STOP = "app.opentune.studio.playback.PLAYBACK_STOP"
        const val EXTRA_TITLE = "title"
        const val CHANNEL_ID = "opentune_playback"
        const val CHANNEL_NAME = "Playback"
        private const val NOTIF_ID = 41
        private const val TAG = "OpenTunePlayback"

        fun start(context: Context, title: String) {
            val app = context.applicationContext
            val intent = Intent(app, PlaybackService::class.java)
                .setAction(ACTION_START)
                .putExtra(EXTRA_TITLE, title)
            try {
                app.startForegroundService(intent)
            } catch (t: RuntimeException) {
                // Playback still works if the service cannot start (background
                // restriction, or POST_NOTIFICATIONS denied on some builds).
                Log.w(TAG, "startForegroundService failed: ${t.message}")
            }
        }

        fun stop(context: Context) {
            val app = context.applicationContext
            try {
                app.stopService(Intent(app, PlaybackService::class.java))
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
                description = "Shows the file currently playing"
                setShowBadge(false)
            }
            nm.createNotificationChannel(channel)
        }
    }
}
