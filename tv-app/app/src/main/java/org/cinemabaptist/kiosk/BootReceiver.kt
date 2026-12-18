package org.cinemabaptist.kiosk

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent

/** Starts the kiosk when the TV powers up (and after an app update). */
class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent) {
        KioskApp.startService(context)
        val app = KioskApp.get(context)
        if (intent.action == Intent.ACTION_MY_PACKAGE_REPLACED) app.config.clearCrashes() // new version: fresh start
        if (app.config.enforceKiosk && !app.config.inCrashLoop()) KioskApp.launchKiosk(context)
    }
}
