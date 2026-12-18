package org.cinemabaptist.kiosk

import android.content.Context
import android.util.Log
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONObject
import java.io.File
import java.net.HttpURLConnection
import java.net.URL

/**
 * Keeps a local copy of the manifest and every image it references.
 * The TVs only touch the internet for these small downloads; once cached,
 * signage keeps working even if the church's WAN goes down.
 */
class ContentRepository(context: Context, private val config: KioskConfig) {
    private val root = File(context.filesDir, "content").apply { mkdirs() }
    private val mediaDir = File(root, "media").apply { mkdirs() }
    private val manifestFile = File(root, "manifest.json")

    private val _manifest = MutableStateFlow(loadCached() ?: Manifest.DEFAULT)
    val manifest: StateFlow<Manifest> = _manifest

    @Volatile var lastSyncAt: Long = 0; private set
    @Volatile var lastError: String? = null; private set

    private var loop: Job? = null
    private val wake = MutableStateFlow(0)

    /** The cached file for a media path from the manifest, or null if it isn't downloaded yet. */
    fun localFile(url: String): File? = mediaName(url)?.let { File(mediaDir, it) }?.takeIf { it.exists() }

    fun start(scope: CoroutineScope, currentMode: () -> String) {
        if (loop?.isActive == true) return
        loop = scope.launch(Dispatchers.IO) {
            while (isActive) {
                val ok = syncOnce()
                heartbeat(currentMode())
                // Retry sooner after a failure, but never hammer the server.
                val wait = if (ok) _manifest.value.refreshSeconds * 1000L else 30_000L
                val before = wake.value
                var waited = 0L
                while (waited < wait && wake.value == before) {
                    delay(1000); waited += 1000
                }
            }
        }
    }

    /** Ask the loop to sync right away (e.g. after provision.sh changes the server). */
    fun syncNow() {
        wake.value = wake.value + 1
    }

    private fun loadCached(): Manifest? = try {
        if (manifestFile.exists()) Manifest.parse(manifestFile.readText()) else null
    } catch (e: Exception) {
        Log.w(TAG, "cached manifest unreadable", e)
        null
    }

    suspend fun syncOnce(): Boolean = withContext(Dispatchers.IO) {
        val base = config.serverUrl
        if (base.isBlank()) {
            lastError = "No server set. Run provision.sh for this TV."
            return@withContext false
        }
        try {
            val text = request("$base/api/manifest").use { it.inputStream.bufferedReader().readText() }
            val fresh = Manifest.parse(text)

            // Download anything new before switching over, so the screen never shows a missing image.
            val failed = mutableSetOf<String>()
            for (url in fresh.mediaUrls()) {
                if (!download(base, url)) failed += url
            }
            val usable = fresh.copy(
                announcements = fresh.announcements.filter { it.url !in failed },
                signage = if (fresh.signage.backgroundUrl?.let { it in failed } == true) {
                    // keep the old background rather than flashing the gradient
                    fresh.signage.copy(backgroundUrl = _manifest.value.signage.backgroundUrl?.takeIf { localFile(it) != null })
                } else fresh.signage,
            )

            if (failed.isEmpty()) {
                manifestFile.writeText(text)
                prune(fresh)
            }
            _manifest.value = usable
            lastSyncAt = System.currentTimeMillis()
            lastError = if (failed.isEmpty()) null else "Could not download ${failed.size} image(s)"
            failed.isEmpty()
        } catch (e: Exception) {
            Log.w(TAG, "sync failed", e)
            lastError = "${e.javaClass.simpleName}: ${e.message}"
            false
        }
    }

    private fun download(base: String, url: String): Boolean {
        val name = mediaName(url) ?: return false
        val dest = File(mediaDir, name)
        if (dest.exists() && dest.length() > 0) return true // names are content hashes: never stale
        val tmp = File(mediaDir, "$name.part")
        return try {
            request(base + url).use { conn ->
                conn.inputStream.use { input -> tmp.outputStream().use { input.copyTo(it) } }
            }
            tmp.renameTo(dest)
        } catch (e: Exception) {
            Log.w(TAG, "download failed: $url", e)
            tmp.delete()
            false
        }
    }

    private fun prune(m: Manifest) {
        val keep = m.mediaUrls().mapNotNull { mediaName(it) }.toSet()
        mediaDir.listFiles()?.forEach { if (it.name !in keep) it.delete() }
    }

    private fun heartbeat(mode: String) {
        val base = config.serverUrl
        if (base.isBlank()) return
        try {
            val body = JSONObject()
                .put("deviceId", config.deviceId)
                .put("name", config.deviceName)
                .put("mode", mode)
                .put("appVersion", BuildConfig.VERSION_NAME)
                .put("manifestVersion", _manifest.value.version)
                .toString()
            request("$base/api/heartbeat", body).use { it.inputStream.close() }
        } catch (e: Exception) {
            Log.d(TAG, "heartbeat failed: ${e.message}")
        }
    }

    /** Small wrapper so every call sends the kiosk key and has sane timeouts. */
    private fun request(url: String, jsonBody: String? = null): Conn {
        val c = URL(url).openConnection() as HttpURLConnection
        c.connectTimeout = 10_000
        c.readTimeout = 30_000
        c.setRequestProperty("X-Kiosk-Key", config.kioskKey)
        c.setRequestProperty("User-Agent", "CBCKiosk/${BuildConfig.VERSION_NAME}")
        if (jsonBody != null) {
            c.requestMethod = "POST"
            c.doOutput = true
            c.setRequestProperty("Content-Type", "application/json")
            c.outputStream.use { it.write(jsonBody.toByteArray()) }
        }
        val code = c.responseCode
        if (code !in 200..299) {
            c.disconnect()
            throw IllegalStateException("HTTP $code from ${URL(url).path}")
        }
        return Conn(c)
    }

    private class Conn(val c: HttpURLConnection) : AutoCloseable {
        val inputStream get() = c.inputStream
        override fun close() = c.disconnect()
    }

    companion object {
        private const val TAG = "CBCKiosk"
        fun mediaName(url: String): String? = MediaNames.fromUrl(url)
    }
}
