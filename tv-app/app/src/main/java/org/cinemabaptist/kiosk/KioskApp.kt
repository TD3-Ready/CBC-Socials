package org.cinemabaptist.kiosk

import android.app.Application
import android.content.Context
import android.content.Intent
import android.os.Build
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob

class KioskApp : Application() {
    val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    lateinit var config: KioskConfig private set
    lateinit var repo: ContentRepository private set

    /** What the screen is showing right now; reported to the admin "TVs" page. */
    @Volatile var currentMode: String = "starting"

    /** True while KioskActivity is in front. The service uses it to decide whether to relaunch. */
    @Volatile var activityVisible: Boolean = false

    override fun onCreate() {
        super.onCreate()
        config = KioskConfig(this)
        val previous = Thread.getDefaultUncaughtExceptionHandler()
        Thread.setDefaultUncaughtExceptionHandler { t, e ->
            try { config.recordCrash() } catch (_: Throwable) {}
            previous?.uncaughtException(t, e)
        }
        repo = ContentRepository(this, config)
        repo.start(scope) { currentMode }
    }

    companion object {
        fun get(context: Context) = context.applicationContext as KioskApp

        fun startService(context: Context) {
            val intent = Intent(context, KioskService::class.java)
            try {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) context.startForegroundService(intent)
                else context.startService(intent)
            } catch (e: Exception) {
                android.util.Log.w("CBCKiosk", "could not start service", e)
            }
        }

        fun launchKiosk(context: Context) {
            val intent = Intent(context, KioskActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_REORDER_TO_FRONT)
            try {
                context.startActivity(intent)
            } catch (e: Exception) {
                android.util.Log.w("CBCKiosk", "could not launch kiosk", e)
            }
        }
    }
}
