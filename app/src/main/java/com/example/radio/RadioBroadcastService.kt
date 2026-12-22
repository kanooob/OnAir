package com.example.radio

import android.Manifest
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.content.pm.ServiceInfo
import android.net.wifi.WifiManager
import android.os.Binder
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat
import androidx.core.content.ContextCompat
import com.example.MainActivity
import fr.galaxie.radio.R

/**
 * Foreground service owning live radio broadcast & microphone lifecycle in background.
 * Complies with Android 14+ foregroundServiceType declarations, never claims "EN DIRECT"
 * without an actual active stream/mic, and handles the Stop notification button directly.
 */
class RadioBroadcastService : Service() {

    inner class LocalBinder : Binder() {
        val engines: BroadcastEngines
            get() = serviceEngines
    }

    private val binder = LocalBinder()
    private lateinit var serviceEngines: BroadcastEngines
    private var wakeLock: PowerManager.WakeLock? = null
    private var wifiLock: WifiManager.WifiLock? = null

    companion object {
        const val CHANNEL_ID = "galaxie_radio_broadcast"
        const val NOTIFICATION_ID = 1001
        const val ACTION_START = "fr.galaxie.radio.action.START"
        const val ACTION_UPDATE = "fr.galaxie.radio.action.UPDATE"
        const val ACTION_STOP = "fr.galaxie.radio.action.STOP"

        const val EXTRA_TITLE = "extra_title"
        const val EXTRA_SUBTITLE = "extra_subtitle"
        const val EXTRA_MIC_ACTIVE = "extra_mic_active"

        @Volatile
        var onStopRequested: (() -> Unit)? = null

        fun startOrUpdate(
            context: Context,
            title: String,
            subtitle: String,
            micActive: Boolean
        ) {
            val intent = Intent(context, RadioBroadcastService::class.java).apply {
                action = ACTION_START
                putExtra(EXTRA_TITLE, title)
                putExtra(EXTRA_SUBTITLE, subtitle)
                putExtra(EXTRA_MIC_ACTIVE, micActive)
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                runCatching { context.startForegroundService(intent) }
            } else {
                runCatching { context.startService(intent) }
            }
        }

        fun stop(context: Context) {
            val intent = Intent(context, RadioBroadcastService::class.java).apply {
                action = ACTION_STOP
            }
            runCatching { context.startService(intent) }
        }
    }

    override fun onCreate() {
        super.onCreate()
        serviceEngines = BroadcastServiceHost.getOrCreate(applicationContext)
        createNotificationChannel()
    }

    override fun onBind(intent: Intent?): IBinder = binder

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        // Never show "EN DIRECT" if the OS restarted the service with a null intent and no real broadcast
        if (intent == null) {
            if (!serviceEngines.isActuallyBroadcasting()) {
                releaseLocks()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
        }

        when (intent?.action) {
            ACTION_STOP -> {
                serviceEngines.stopAllBroadcast()
                onStopRequested?.invoke()
                releaseLocks()
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            else -> {
                val actuallyLive = serviceEngines.isActuallyLive()
                val actuallyActive = serviceEngines.isActuallyBroadcasting()
                if (!actuallyActive && intent != null && intent.action != ACTION_START) {
                    stopForeground(STOP_FOREGROUND_REMOVE)
                    stopSelf()
                    return START_NOT_STICKY
                }

                val requestedTitle = intent?.getStringExtra(EXTRA_TITLE)
                val title = if (actuallyLive) {
                    requestedTitle ?: getString(R.string.notif_title_on_air)
                } else {
                    "OnAir — Connexion…"
                }
                val subtitle = intent?.getStringExtra(EXTRA_SUBTITLE)
                    ?: if (actuallyLive) "Diffusion active" else "En attente de flux"

                val hasMicPerm = ContextCompat.checkSelfPermission(
                    this,
                    Manifest.permission.RECORD_AUDIO
                ) == PackageManager.PERMISSION_GRANTED
                val notification = buildNotification(title, subtitle)

                startForegroundWithAppropriateTypes(notification, includeMic = hasMicPerm)
                acquireLocksIfNeeded()
            }
        }
        return START_NOT_STICKY
    }

    override fun onDestroy() {
        // Ensure no orphaned hardware/sockets or wake locks if the service itself is torn down
        releaseLocks()
        serviceEngines.stopAllBroadcast()
        super.onDestroy()
    }

    @Suppress("DEPRECATION")
    private fun acquireLocksIfNeeded() {
        runCatching {
            val pm = getSystemService(PowerManager::class.java)
            if (pm != null) {
                val wl = wakeLock ?: pm.newWakeLock(
                    PowerManager.PARTIAL_WAKE_LOCK,
                    "OnAir::BroadcastWakeLock"
                ).apply {
                    setReferenceCounted(false)
                    wakeLock = this
                }
                if (!wl.isHeld) {
                    wl.acquire()
                }
            }
        }
        runCatching {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            if (wm != null) {
                val mode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                    WifiManager.WIFI_MODE_FULL_LOW_LATENCY
                } else {
                    WifiManager.WIFI_MODE_FULL_HIGH_PERF
                }
                val wifi = wifiLock ?: wm.createWifiLock(mode, "OnAir::BroadcastWifiLock").apply {
                    setReferenceCounted(false)
                    wifiLock = this
                }
                if (!wifi.isHeld) {
                    wifi.acquire()
                }
            }
        }
    }

    private fun releaseLocks() {
        runCatching {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        }
        wakeLock = null
        runCatching {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        }
        wifiLock = null
    }

    private fun startForegroundWithAppropriateTypes(notification: Notification, includeMic: Boolean) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            val baseType = ServiceInfo.FOREGROUND_SERVICE_TYPE_MEDIA_PLAYBACK
            val desiredType = if (includeMic && Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                baseType or ServiceInfo.FOREGROUND_SERVICE_TYPE_MICROPHONE
            } else {
                baseType
            }
            val started = runCatching {
                startForeground(NOTIFICATION_ID, notification, desiredType)
            }.isSuccess
            if (!started) {
                // Fallback to mediaPlayback only if the OS denies microphone FGS type in current state
                runCatching {
                    startForeground(NOTIFICATION_ID, notification, baseType)
                }
            }
        } else {
            runCatching { startForeground(NOTIFICATION_ID, notification) }
        }
    }

    private fun buildNotification(title: String, subtitle: String): Notification {
        val openIntent = Intent(this, MainActivity::class.java).apply {
            flags = Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP
        }
        val openPending = PendingIntent.getActivity(
            this, 0, openIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        val stopIntent = Intent(this, RadioBroadcastService::class.java).apply {
            action = ACTION_STOP
        }
        val stopPending = PendingIntent.getService(
            this, 1, stopIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setSmallIcon(R.drawable.ic_onair_tower)
            .setContentTitle(title)
            .setContentText(subtitle)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setContentIntent(openPending)
            .addAction(0, getString(R.string.notif_action_stop), stopPending)
            .build()
    }

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                getString(R.string.notif_channel_broadcast),
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = getString(R.string.notif_channel_broadcast_desc)
                setShowBadge(false)
            }
            val nm = getSystemService(NotificationManager::class.java)
            nm?.createNotificationChannel(channel)
        }
    }
}
