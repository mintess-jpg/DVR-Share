package com.mintess.dvr

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.net.wifi.WifiManager
import android.os.Build
import android.os.IBinder
import android.os.PowerManager
import androidx.core.app.NotificationCompat

/** Foreground service that keeps the HTTP server alive while the app is in the background. */
class ServerService : Service() {

    companion object {
        const val ACTION_STOP = "com.mintess.dvr.action.STOP"
        const val ACTION_RESTART = "com.mintess.dvr.action.RESTART"
        private const val CHANNEL = "dvr_share"
        private const val NOTIF_ID = 1

        @Volatile
        var server: DvrServer? = null

        @Volatile
        var lastError: String? = null

        @Volatile
        var activePort: Int = 0

        fun isRunning(): Boolean = server != null

        fun start(ctx: Context) {
            val intent = Intent(ctx, ServerService::class.java)
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
        }

        fun restart(ctx: Context) {
            val intent = Intent(ctx, ServerService::class.java).setAction(ACTION_RESTART)
            if (Build.VERSION.SDK_INT >= 26) {
                ctx.startForegroundService(intent)
            } else {
                ctx.startService(intent)
            }
        }

        fun stop(ctx: Context) {
            ctx.stopService(Intent(ctx, ServerService::class.java))
        }
    }

    private var wifiLock: WifiManager.WifiLock? = null
    private var wakeLock: PowerManager.WakeLock? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (intent?.action == ACTION_STOP) {
            stopSelf()
            return START_NOT_STICKY
        }
        startForeground(NOTIF_ID, buildNotification())
        if (intent?.action == ACTION_RESTART) {
            stopServer()
        }
        startServer()
        return START_STICKY
    }

    private fun startServer() {
        if (server != null) return
        val port = Prefs(this).port
        try {
            val s = DvrServer(applicationContext, port)
            s.start()
            server = s
            activePort = port
            lastError = null
            acquireLocks()
        } catch (e: Exception) {
            lastError = e.message ?: "Could not start the server"
            stopSelf()
        }
    }

    private fun stopServer() {
        try {
            server?.stop()
        } catch (_: Exception) {
        }
        server = null
        releaseLocks()
    }

    private fun acquireLocks() {
        try {
            val wm = applicationContext.getSystemService(Context.WIFI_SERVICE) as? WifiManager
            val lock = wm?.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "dvrshare:wifi")
            lock?.setReferenceCounted(false)
            lock?.acquire()
            wifiLock = lock
        } catch (_: Exception) {
        }
        try {
            val pm = applicationContext.getSystemService(Context.POWER_SERVICE) as? PowerManager
            val wl = pm?.newWakeLock(PowerManager.PARTIAL_WAKE_LOCK, "dvrshare:cpu")
            wl?.setReferenceCounted(false)
            wl?.acquire()
            wakeLock = wl
        } catch (_: Exception) {
        }
    }

    private fun releaseLocks() {
        try {
            if (wifiLock?.isHeld == true) wifiLock?.release()
        } catch (_: Exception) {
        }
        wifiLock = null
        try {
            if (wakeLock?.isHeld == true) wakeLock?.release()
        } catch (_: Exception) {
        }
        wakeLock = null
    }

    override fun onDestroy() {
        stopServer()
        super.onDestroy()
    }

    private fun buildNotification(): Notification {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        if (Build.VERSION.SDK_INT >= 26) {
            val channel = NotificationChannel(
                CHANNEL, getString(R.string.notif_channel), NotificationManager.IMPORTANCE_LOW
            )
            nm.createNotificationChannel(channel)
        }
        val flags = PendingIntent.FLAG_UPDATE_CURRENT or
            (if (Build.VERSION.SDK_INT >= 23) PendingIntent.FLAG_IMMUTABLE else 0)
        val open = PendingIntent.getActivity(this, 0, Intent(this, MainActivity::class.java), flags)
        val stop = PendingIntent.getService(
            this, 1, Intent(this, ServerService::class.java).setAction(ACTION_STOP), flags
        )
        return NotificationCompat.Builder(this, CHANNEL)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notif_text, Prefs(this).port))
            .setContentIntent(open)
            .addAction(0, getString(R.string.btn_stop_short), stop)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .build()
    }
}
