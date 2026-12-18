package org.cinemabaptist.kiosk

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.util.Log

/**
 * Lets provision.sh set up a TV from a laptop:
 *   adb shell am broadcast -a org.cinemabaptist.kiosk.CONFIGURE -n org.cinemabaptist.kiosk/.ConfigReceiver \
 *     --es server_url https://cbc-kiosk.fly.dev --es kiosk_key XXXX --es device_name "Lobby" --ez enforce true
 * Only the ADB shell can send this (the receiver requires the DUMP permission).
 */
class ConfigReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        val app = KioskApp.get(context)
        val cfg = app.config
        intent.getStringExtra("server_url")?.let { cfg.serverUrl = it }
        intent.getStringExtra("kiosk_key")?.let { cfg.kioskKey = it }
        intent.getStringExtra("device_name")?.let { cfg.deviceName = it }
        if (intent.hasExtra("enforce")) cfg.enforceKiosk = intent.getBooleanExtra("enforce", true)
        if (intent.getBooleanExtra("resume", false)) {
            cfg.pausedUntil = 0
            cfg.clearCrashes()
        }
        Log.i("CBCKiosk", "configured: server=${cfg.serverUrl} name=${cfg.deviceName} enforce=${cfg.enforceKiosk}")
        app.repo.syncNow()
        resultData = "ok device_id=${cfg.deviceId} name=${cfg.deviceName} server=${cfg.serverUrl}"
    }
}
