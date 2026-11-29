package com.example.mobileobs.service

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
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import com.example.R
import com.example.mobileobs.MobileObsApplication
import com.example.mobileobs.data.model.RecordingStatus
import com.example.mobileobs.data.model.StreamConnectionState
import java.util.Locale

/**
 * Foreground Service keeping video playback, OpenGL compositing, hardware encoding,
 * RTMP/RTMPS broadcast, and local MP4 recording active when the app is minimized.
 */
class StreamingForegroundService : Service() {

    companion object {
        private const val CHANNEL_ID = "mobile_obs_broadcast_channel"
        private const val NOTIFICATION_ID = 4091

        private const val ACTION_START_OR_UPDATE = "com.mobileobs.studio.ACTION_START_OR_UPDATE"
        private const val ACTION_SYNC_NOTIFICATION = "com.mobileobs.studio.ACTION_SYNC_NOTIFICATION"
        private const val ACTION_STOP_ALL = "com.mobileobs.studio.ACTION_STOP_ALL"
        private const val ACTION_TOGGLE_PLAY_PAUSE = "com.mobileobs.studio.ACTION_TOGGLE_PLAY_PAUSE"

        private const val EXTRA_INCLUDE_MIC = "include_mic"
        private const val EXTRA_INCLUDE_CAMERA = "include_camera"
        private const val EXTRA_INCLUDE_SCREEN = "include_screen"

        @Volatile
        private var isRunning = false

        fun startOrUpdate(
            context: Context,
            includeMic: Boolean,
            includeCamera: Boolean,
            includeScreenCapture: Boolean
        ) {
            val intent = Intent(context, StreamingForegroundService::class.java).apply {
                action = ACTION_START_OR_UPDATE
                putExtra(EXTRA_INCLUDE_MIC, includeMic)
                putExtra(EXTRA_INCLUDE_CAMERA, includeCamera)
                putExtra(EXTRA_INCLUDE_SCREEN, includeScreenCapture)
            }
            runCatching {
                ContextCompat.startForegroundService(context, intent)
            }
        }

        fun syncNotification(context: Context) {
            if (!isRunning) return
            val intent = Intent(context, StreamingForegroundService::class.java).apply {
                action = ACTION_SYNC_NOTIFICATION
            }
            runCatching {
                context.startService(intent)
            }
        }

        fun stop(context: Context) {
            if (!isRunning) return
            runCatching {
                context.stopService(Intent(context, StreamingForegroundService::class.java))
            }
        }
    }

    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        isRunning = true
        createNotificationChannel()
        acquireWakeLock()
        (application as? MobileObsApplication)?.broadcastEngine?.markServiceForegroundState(true)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val engine = (application as? MobileObsApplication)?.broadcastEngine

        when (intent?.action) {
            ACTION_STOP_ALL -> {
                engine?.stopAllSafely()
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_TOGGLE_PLAY_PAUSE -> {
                engine?.togglePlayPause()
                updateNotificationOnly()
                return START_STICKY
            }
            ACTION_SYNC_NOTIFICATION -> {
                updateNotificationOnly()
                return START_STICKY
            }
            else -> {
                val includeMic = intent?.getBooleanExtra(EXTRA_INCLUDE_MIC, false) ?: false
                val includeCam = intent?.getBooleanExtra(EXTRA_INCLUDE_CAMERA, false) ?: false
                val includeScreen = intent?.getBooleanExtra(EXTRA_INCLUDE_SCREEN, false) ?: false
                promoteToForeground(includeMic, includeCam, includeScreen)
                return START_STICKY
            }
        }
    }

    override fun onDestroy() {
        isRunning = false
        releaseWakeLock()
        (application as? MobileObsApplication)?.broadcastEngine?.markServiceForegroundState(false)
        super.onDestroy()
    }

    private fun promoteToForeground(
        includeMic: Boolean,
        includeCamera: Boolean,
        includeScreen: Boolean
    ) {
        val notification = buildNotification()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            var typeMask = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            if (includeMic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                typeMask = typeMask or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            }
            if (includeCamera && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                typeMask = typeMask or ServiceInfo.FOREGROUND_SERVICE_TYPE_CAMERA
            }
            if (includeScreen) {
                typeMask = typeMask or ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PROJECTION
            }
            runCatching {
                ServiceCompat.startForeground(this, NOTIFICATION_ID, notification, typeMask)
            }.onFailure {
                // Safe fallback to MEDIA_PLAYBACK if an optional hardware permission was revoked
                ServiceCompat.startForeground(
                    this,
                    NOTIFICATION_ID,
                    notification,
                    ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
                )
            }
        } else {
            startForeground(NOTIFICATION_ID, notification)
        }
    }

    private fun updateNotificationOnly() {
        val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification())
    }

    private fun buildNotification(): Notification {
        val engine = (application as? MobileObsApplication)?.broadcastEngine
        val telemetry = engine?.telemetry?.value
        val playback = engine?.playbackState?.value

        val isLive = telemetry?.connectionState == StreamConnectionState.LIVE
        val isConnecting = telemetry?.connectionState == StreamConnectionState.CONNECTING ||
            telemetry?.connectionState == StreamConnectionState.RECONNECTING
        val isRec = telemetry?.recordingStatus == RecordingStatus.RECORDING

        val title = buildString {
            when {
                isLive && isRec -> append("LIVE & REC • ${telemetry?.activeDestinationLabel}")
                isLive -> append("ON AIR • ${telemetry?.activeDestinationLabel}")
                isConnecting -> append("CONNECTING • ${telemetry?.activeDestinationLabel}")
                isRec -> append("RECORDING • Local MP4")
                else -> append("Mobile OBS Studio Active")
            }
        }

        val detail = buildString {
            if (isLive) {
                append(formatDuration(telemetry?.streamDurationMs ?: 0L))
                append(" • ")
                append("${telemetry?.currentBitrateKbps ?: 0} kbps")
                append(" • ${telemetry?.activeHeight ?: 720}p")
            } else if (isRec) {
                append(formatDuration(telemetry?.recordingDurationMs ?: 0L))
                append(" • ${(telemetry?.recordingFileSizeBytes ?: 0L) / (1024L * 1024L)} MB")
            } else {
                append(playback?.currentVideoTitle ?: "Studio standby")
            }
        }

        val openAppIntent = PendingIntent.getActivity(
            this,
            0,
            Intent(this, MainActivity::class.java).apply {
                flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
            },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopPendingIntent = PendingIntent.getService(
            this,
            1,
            Intent(this, StreamingForegroundService::class.java).apply { action = ACTION_STOP_ALL },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val playPausePendingIntent = PendingIntent.getService(
            this,
            2,
            Intent(this, StreamingForegroundService::class.java).apply { action = ACTION_TOGGLE_PLAY_PAUSE },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val playPauseLabel = if (playback?.isPlaying == true) {
            getString(R.string.notif_action_pause)
        } else {
            getString(R.string.notif_action_resume)
        }

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.mipmap.ic_launcher)
            .setContentTitle(title)
            .setContentText(detail)
            .setContentIntent(openAppIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .addAction(0, playPauseLabel, playPausePendingIntent)
            .addAction(0, getString(R.string.notif_action_stop), stopPendingIntent)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_stream_name),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_stream_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun acquireWakeLock() {
        runCatching {
            val pm = getSystemService(Context.POWER_SERVICE) as PowerManager
            wakeLock = pm.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "MobileObsStudio::BroadcastWakeLock").apply {
                setReferenceCounted(false)
                acquire(6 * 60 * 60 * 1000L) // Safe bounded 6h timeout; re-released cleanly in onDestroy
            }
        }
    }

    private fun releaseWakeLock() {
        runCatching {
            if (wakeLock?.isHeld == true) {
                wakeLock?.release()
            }
        }
        wakeLock = null
    }

    private fun formatDuration(ms: Long): String {
        val totalSeconds = (ms / 1000L).coerceAtLeast(0L)
        val hours = totalSeconds / 3600L
        val mins = (totalSeconds % 3600L) / 60L
        val secs = totalSeconds % 60L
        return String.format(Locale.US, "%02d:%02d:%02d", hours, mins, secs)
    }
}
