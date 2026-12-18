package org.cinemabaptist.kiosk

import android.app.Activity
import android.content.Intent
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Color
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.Gravity
import android.view.KeyEvent
import android.view.View
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.WindowManager
import android.widget.FrameLayout
import android.widget.ImageView
import android.widget.TextView
import android.widget.Toast
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.MainScope
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.videolan.libvlc.util.VLCVideoLayout
import java.io.File
import java.text.DateFormat
import java.time.ZonedDateTime
import java.util.Date

/**
 * The only screen. No visible UI: it rotates signage + announcements, and during
 * the scheduled service window it shows the live stream instead.
 *
 * Remote shortcuts (for staff):
 *   Back x5 quickly  -> leave the kiosk for 15 minutes (to use the TV normally)
 *   Menu / Info      -> show or hide a small status box (name, server, last sync)
 */
class KioskActivity : Activity() {
    private enum class Mode { SIGNAGE, STREAM }

    private lateinit var app: KioskApp
    private val scope = MainScope()
    private val main = Handler(Looper.getMainLooper())

    private lateinit var videoLayout: VLCVideoLayout
    private lateinit var slideLayer: FrameLayout
    private lateinit var signageView: SignageView
    private lateinit var imageA: ImageView
    private lateinit var imageB: ImageView
    private lateinit var status: TextView

    private var player: StreamPlayer? = null
    private var manifest: Manifest = Manifest.DEFAULT
    private var mode: Mode? = null
    private var videoOnScreen = false

    private var slideIndex = 0
    private var slideToken = 0
    private var visibleSlide: View? = null
    private var rotating = false
    private val backPresses = ArrayDeque<Long>()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        app = KioskApp.get(this)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON or WindowManager.LayoutParams.FLAG_FULLSCREEN)
        buildViews()
        handleLaunchIntent(intent)
        KioskApp.startService(this)

        scope.launch {
            app.repo.manifest.collect { onManifest(it) }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        handleLaunchIntent(intent)
    }

    /** Opening the app by hand from the Fire TV apps row ends a pause. */
    private fun handleLaunchIntent(intent: Intent?) {
        if (intent?.action == Intent.ACTION_MAIN) app.config.pausedUntil = 0
    }

    private fun buildViews() {
        val root = FrameLayout(this).apply {
            setBackgroundColor(Color.BLACK)
            keepScreenOn = true
        }
        // Video sits underneath; slides cover it until real frames arrive.
        videoLayout = VLCVideoLayout(this)
        root.addView(videoLayout, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        slideLayer = FrameLayout(this).apply { setBackgroundColor(Color.BLACK) }
        signageView = SignageView(this)
        imageA = slideImage()
        imageB = slideImage()
        slideLayer.addView(imageA, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        slideLayer.addView(imageB, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        slideLayer.addView(signageView, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))
        visibleSlide = signageView
        root.addView(slideLayer, FrameLayout.LayoutParams(MATCH_PARENT, MATCH_PARENT))

        status = TextView(this).apply {
            setTextColor(Color.WHITE)
            textSize = 16f
            setBackgroundColor(Color.argb(200, 0, 0, 0))
            setPadding(32, 24, 32, 24)
            visibility = View.GONE
        }
        root.addView(status, FrameLayout.LayoutParams(WRAP_CONTENT, WRAP_CONTENT, Gravity.TOP or Gravity.START).apply {
            setMargins(48, 48, 48, 48)
        })
        setContentView(root)
    }

    private fun slideImage() = ImageView(this).apply {
        scaleType = ImageView.ScaleType.CENTER_CROP
        setBackgroundColor(Color.BLACK)
        visibility = View.INVISIBLE
    }

    // ---------------- lifecycle ----------------

    override fun onStart() {
        super.onStart()
        main.post(tick)
        if (!videoOnScreen) startRotation()
    }

    override fun onResume() {
        super.onResume()
        app.activityVisible = true
        @Suppress("DEPRECATION")
        window.decorView.systemUiVisibility = (View.SYSTEM_UI_FLAG_FULLSCREEN
            or View.SYSTEM_UI_FLAG_HIDE_NAVIGATION
            or View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY
            or View.SYSTEM_UI_FLAG_LAYOUT_STABLE)
    }

    override fun onPause() {
        app.activityVisible = false
        super.onPause()
    }

    override fun onStop() {
        // Something else is on screen: stop pulling the stream until we're back.
        main.removeCallbacks(tick)
        releasePlayer() // (this can restart rotation via onVideo(false), so stop rotation after)
        stopRotation()
        mode = null
        super.onStop()
    }

    override fun onDestroy() {
        scope.cancel()
        main.removeCallbacksAndMessages(null)
        releasePlayer()
        super.onDestroy()
    }

    // ---------------- content ----------------

    private fun onManifest(m: Manifest) {
        manifest = m
        signageView.content = m.signage
        val bgFile = m.signage.backgroundUrl?.let { app.repo.localFile(it) }
        scope.launch {
            signageView.background = bgFile?.let { decode(it) }
        }
        main.removeCallbacks(tick)
        main.post(tick)
    }

    private val tick = object : Runnable {
        override fun run() {
            applyMode(desiredMode())
            if (status.visibility == View.VISIBLE) updateStatus()
            main.postDelayed(this, 1000)
        }
    }

    private fun desiredMode(): Mode {
        val m = manifest
        if (app.config.deviceId in m.signageOnlyDevices) return Mode.SIGNAGE
        return if (Schedule.isStreamTime(ZonedDateTime.now(m.zone), m.windows)) Mode.STREAM else Mode.SIGNAGE
    }

    private fun applyMode(target: Mode) {
        when (target) {
            Mode.STREAM -> {
                val p = player ?: StreamPlayer(this, videoLayout) { shown -> onVideo(shown) }.also { player = it }
                p.play(manifest.streamUrl) // no-op if already playing this URL
                app.currentMode = if (videoOnScreen) "stream" else "connecting"
            }
            Mode.SIGNAGE -> {
                if (mode == Mode.STREAM || player != null) releasePlayer()
                app.currentMode = "signage"
            }
        }
        mode = target
    }

    private fun releasePlayer() {
        player?.release()
        player = null
        if (videoOnScreen) onVideo(false)
    }

    /** Called by the player once video frames are (or stop being) on screen. */
    private fun onVideo(shown: Boolean) {
        videoOnScreen = shown
        if (shown) {
            stopRotation()
            slideLayer.animate().alpha(0f).setDuration(700).withEndAction {
                if (videoOnScreen) slideLayer.visibility = View.GONE
            }.start()
            app.currentMode = "stream"
        } else {
            slideLayer.animate().cancel()
            slideLayer.alpha = 1f
            slideLayer.visibility = View.VISIBLE
            startRotation()
        }
    }

    // ---------------- rotation ----------------

    private val advance = Runnable { showSlide(slideIndex + 1) }

    private fun startRotation() {
        if (rotating) return
        rotating = true
        showSlide(0) // always start with the directions
    }

    private fun stopRotation() {
        rotating = false
        slideToken++
        main.removeCallbacks(advance)
    }

    private fun showSlide(index: Int) {
        if (!rotating) return
        main.removeCallbacks(advance)
        val token = ++slideToken
        val playable = manifest.announcements.filter { app.repo.localFile(it.url) != null }
        val list = Schedule.playlist(playable)
        slideIndex = Math.floorMod(index, list.size)

        when (val slide = list[slideIndex]) {
            is Slide.Signage -> {
                crossfadeTo(signageView)
                main.postDelayed(advance, manifest.signageMillis)
            }
            is Slide.Announcement -> scope.launch {
                val bmp = app.repo.localFile(slide.url)?.let { decode(it) }
                if (token != slideToken) return@launch
                if (bmp == null) {
                    main.postDelayed(advance, 500)
                    return@launch
                }
                val target = if (visibleSlide === imageA) imageB else imageA
                target.setImageBitmap(bmp)
                crossfadeTo(target)
                main.postDelayed(advance, manifest.announcementMillis)
            }
        }
    }

    private fun crossfadeTo(view: View) {
        val previous = visibleSlide
        if (previous === view) return
        visibleSlide = view
        view.animate().cancel()
        view.alpha = 0f
        view.visibility = View.VISIBLE
        view.bringToFront()
        view.animate().alpha(1f).setDuration(600).withEndAction {
            if (previous != null && previous !== visibleSlide) {
                previous.visibility = View.INVISIBLE
                (previous as? ImageView)?.setImageDrawable(null) // free the old bitmap
            }
        }.start()
    }

    /** Decodes an image no bigger than the screen, off the main thread. */
    private suspend fun decode(file: File): Bitmap? = withContext(Dispatchers.IO) {
        try {
            val dm = resources.displayMetrics
            val reqW = maxOf(dm.widthPixels, 1280)
            val reqH = maxOf(dm.heightPixels, 720)
            val bounds = BitmapFactory.Options().apply { inJustDecodeBounds = true }
            BitmapFactory.decodeFile(file.path, bounds)
            var sample = 1
            while (bounds.outWidth / (sample * 2) >= reqW && bounds.outHeight / (sample * 2) >= reqH) sample *= 2
            BitmapFactory.decodeFile(file.path, BitmapFactory.Options().apply { inSampleSize = sample })
        } catch (_: Throwable) {
            null
        }
    }

    // ---------------- remote ----------------

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (event.action != KeyEvent.ACTION_DOWN) {
            return if (event.keyCode == KeyEvent.KEYCODE_BACK) true else super.dispatchKeyEvent(event)
        }
        when (event.keyCode) {
            KeyEvent.KEYCODE_BACK -> {
                onBackPressCounted()
                return true
            }
            KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_INFO -> {
                status.visibility = if (status.visibility == View.VISIBLE) View.GONE else View.VISIBLE
                if (status.visibility == View.VISIBLE) updateStatus()
                return true
            }
        }
        return super.dispatchKeyEvent(event)
    }

    private fun onBackPressCounted() {
        val now = System.currentTimeMillis()
        backPresses.addLast(now)
        while (backPresses.isNotEmpty() && now - backPresses.first() > 4000) backPresses.removeFirst()
        if (backPresses.size >= 5) {
            backPresses.clear()
            app.config.pausedUntil = now + PAUSE_MS
            Toast.makeText(this, "Kiosk paused for 15 minutes. Open CBC Kiosk to come back sooner.", Toast.LENGTH_LONG).show()
            finish()
        }
    }

    private fun updateStatus() {
        val cfg = app.config
        val repo = app.repo
        val fmt = DateFormat.getDateTimeInstance(DateFormat.SHORT, DateFormat.MEDIUM)
        status.text = buildString {
            appendLine("CBC Kiosk ${BuildConfig.VERSION_NAME}")
            appendLine("TV name: ${cfg.deviceName}   (id ${cfg.deviceId})")
            appendLine("Server: ${cfg.serverUrl.ifBlank { "(not set)" }}")
            appendLine("Showing: ${app.currentMode}")
            appendLine("Stream: ${manifest.streamUrl}")
            appendLine("Content version: ${manifest.version}, ${manifest.announcements.size} announcement(s)")
            appendLine("Last sync: ${if (repo.lastSyncAt == 0L) "never" else fmt.format(Date(repo.lastSyncAt))}")
            repo.lastError?.let { appendLine("Problem: $it") }
            append("Clock: ${fmt.format(Date())}  zone ${manifest.zone}")
        }
    }

    companion object {
        private const val PAUSE_MS = 15 * 60 * 1000L
    }
}
