package org.cinemabaptist.kiosk

import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.Service
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.Handler
import android.os.IBinder
import android.os.Looper
import android.os.PowerManager

/**
 * Runs in the background from boot. When the TV is switched on (screen on) or
 * someone leaves the kiosk, it brings the kiosk back to the front, unless staff
 * paused it from the remote (Back x5) or kiosk enforcement was turned off.
 */
class KioskService : Service() {
    private val handler = Handler(Looper.getMainLooper())
    private lateinit var power: PowerManager

    private val screenReceiver = object : BroadcastReceiver() {
        override fun onReceive(context: Context, intent: Intent) {
            if (intent.action == Intent.ACTION_SCREEN_ON || intent.action == Intent.ACTION_USER_PRESENT) {
                // Give the Fire TV home screen a moment to draw, then cover it.
                handler.postDelayed({ bringToFrontIfNeeded() }, 1500)
                KioskApp.get(context).repo.syncNow()
            }
        }
    }

    private val watchdog = object : Runnable {
        override fun run() {
            bringToFrontIfNeeded()
            handler.postDelayed(this, WATCHDOG_MS)
        }
    }

    override fun onCreate() {
        super.onCreate()
        power = getSystemService(POWER_SERVICE) as PowerManager
        startInForeground()
        val filter = IntentFilter().apply {
            addAction(Intent.ACTION_SCREEN_ON)
            addAction(Intent.ACTION_USER_PRESENT)
        }
        if (Build.VERSION.SDK_INT >= 33) registerReceiver(screenReceiver, filter, RECEIVER_NOT_EXPORTED)
        else registerReceiver(screenReceiver, filter)
        handler.postDelayed(watchdog, WATCHDOG_MS)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        bringToFrontIfNeeded()
        return START_STICKY
    }

    private fun bringToFrontIfNeeded() {
        val app = KioskApp.get(this)
        if (!app.config.enforceKiosk || app.config.isPaused()) return
        // Safety valve: if the app keeps crashing, leave the TV usable instead of looping.
        if (app.config.inCrashLoop()) return
        if (!power.isInteractive || app.activityVisible) return
        KioskApp.launchKiosk(this)
    }

    private fun startInForeground() {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        val builder = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            nm.createNotificationChannel(
                NotificationChannel(CHANNEL, getString(R.string.notification_channel), NotificationManager.IMPORTANCE_MIN),
            )
            Notification.Builder(this, CHANNEL)
        } else {
            @Suppress("DEPRECATION")
            Notification.Builder(this)
        }
        val n = builder
            .setContentTitle(getString(R.string.app_name))
            .setContentText(getString(R.string.notification_text))
            .setSmallIcon(android.R.drawable.ic_media_play)
            .setOngoing(true)
            .build()
        if (Build.VERSION.SDK_INT >= 34) {
            startForeground(NOTIFICATION_ID, n, ServiceInfo.FOREGROUND_SERVICE_TYPE_SPECIAL_USE)
        } else {
            startForeground(NOTIFICATION_ID, n)
        }
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        try { unregisterReceiver(screenReceiver) } catch (_: Exception) {}
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    companion object {
        private const val CHANNEL = "kiosk"
        private const val NOTIFICATION_ID = 1
        private const val WATCHDOG_MS = 15_000L
    }
}
