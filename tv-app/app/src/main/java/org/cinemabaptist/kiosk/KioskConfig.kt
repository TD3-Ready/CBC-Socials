package org.cinemabaptist.kiosk

import android.annotation.SuppressLint
import android.content.Context
import android.provider.Settings
import java.util.UUID

/** Per-TV settings, set once by provision.sh over ADB (or baked into the build). */
class KioskConfig(context: Context) {
    private val prefs = context.getSharedPreferences("kiosk", Context.MODE_PRIVATE)

    var serverUrl: String
        get() = prefs.getString("server_url", null)?.takeIf { it.isNotBlank() } ?: BuildConfig.DEFAULT_SERVER_URL
        set(v) = prefs.edit().putString("server_url", v.trim().trimEnd('/')).apply()

    var kioskKey: String
        get() = prefs.getString("kiosk_key", null) ?: BuildConfig.DEFAULT_KIOSK_KEY
        set(v) = prefs.edit().putString("kiosk_key", v.trim()).apply()

    var deviceName: String
        get() = prefs.getString("device_name", null) ?: "TV ${deviceId.takeLast(4)}"
        set(v) = prefs.edit().putString("device_name", v.trim()).apply()

    /** When false the app never pulls itself back to the front (handy while setting a TV up). */
    var enforceKiosk: Boolean
        get() = prefs.getBoolean("enforce", true)
        set(v) = prefs.edit().putBoolean("enforce", v).apply()

    /** Staff can step out of the kiosk for a while with the remote (Back x5). */
    var pausedUntil: Long
        get() = prefs.getLong("paused_until", 0)
        set(v) = prefs.edit().putLong("paused_until", v).apply()

    fun isPaused(now: Long = System.currentTimeMillis()) = now < pausedUntil

    @SuppressLint("HardwareIds")
    val deviceId: String = run {
        val androidId = Settings.Secure.getString(context.contentResolver, Settings.Secure.ANDROID_ID)
            ?.filter { it.isLetterOrDigit() }
        if (!androidId.isNullOrBlank() && androidId.length >= 4) {
            androidId
        } else {
            prefs.getString("device_id", null) ?: UUID.randomUUID().toString().also {
                prefs.edit().putString("device_id", it).apply()
            }
        }
    }
}
