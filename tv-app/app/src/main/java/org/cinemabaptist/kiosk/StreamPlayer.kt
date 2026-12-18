package org.cinemabaptist.kiosk

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.util.Log
import org.videolan.libvlc.LibVLC
import org.videolan.libvlc.Media
import org.videolan.libvlc.MediaPlayer
import org.videolan.libvlc.util.VLCVideoLayout

/**
 * Plays the church's local stream (e.g. http://192.168.8.164:8090/cbc.ts) with libVLC,
 * the same engine as the VLC app the TVs use today.
 *
 * It reports [onVideo] true only once real frames are on screen, so the caller can
 * keep signage up until then: nobody sees a black screen while it connects. Any error,
 * end of stream or 15s without progress triggers a quiet reconnect.
 */
class StreamPlayer(
    context: Context,
    private val layout: VLCVideoLayout,
    private val onVideo: (Boolean) -> Unit,
) {
    private val main = Handler(Looper.getMainLooper())
    private val libVlc = LibVLC(
        context.applicationContext,
        arrayListOf(
            "--network-caching=$CACHE_MS",
            "--http-reconnect",
            "--drop-late-frames",
            "--skip-frames",
            "--no-sub-autodetect-file",
        ),
    )
    private val player = MediaPlayer(libVlc)

    private var url: String? = null
    private var wanted = false
    private var videoShown = false
    private var lastProgressAt = 0L
    private var attached = false
    // set_media() stops the previous media, which fires a Stopped event of its own;
    // only treat Stopped as a dropped stream once this attempt actually played.
    private var playedSinceOpen = false

    init {
        player.setEventListener { e -> main.post { onEvent(e) } }
    }

    val isPlayingUrl: String? get() = if (wanted) url else null

    fun play(streamUrl: String) {
        if (wanted && streamUrl == url) return
        url = streamUrl
        wanted = true
        if (!attached) {
            player.attachViews(layout, null, false, false)
            player.videoScale = MediaPlayer.ScaleType.SURFACE_BEST_FIT
            attached = true
        }
        open()
        main.removeCallbacks(stallCheck)
        main.postDelayed(stallCheck, STALL_CHECK_MS)
    }

    fun stop() {
        wanted = false
        main.removeCallbacks(stallCheck)
        main.removeCallbacks(retry)
        player.stop()
        setVideoShown(false)
    }

    fun release() {
        stop()
        if (attached) player.detachViews()
        attached = false
        player.release()
        libVlc.release()
    }

    private fun open() {
        val u = url ?: return
        Log.i(TAG, "opening $u")
        lastProgressAt = SystemClock.elapsedRealtime()
        playedSinceOpen = false
        val media = Media(libVlc, Uri.parse(u)).apply {
            setHWDecoderEnabled(true, false)
            addOption(":network-caching=$CACHE_MS")
        }
        player.media = media
        media.release()
        player.play()
    }

    private fun onEvent(e: MediaPlayer.Event) {
        if (!wanted) return
        when (e.type) {
            MediaPlayer.Event.Playing -> {
                playedSinceOpen = true
                lastProgressAt = SystemClock.elapsedRealtime()
            }
            MediaPlayer.Event.TimeChanged,
            MediaPlayer.Event.PositionChanged -> lastProgressAt = SystemClock.elapsedRealtime()
            MediaPlayer.Event.Vout -> {
                lastProgressAt = SystemClock.elapsedRealtime()
                setVideoShown(e.voutCount > 0)
            }
            MediaPlayer.Event.EncounteredError -> scheduleRetry("error")
            MediaPlayer.Event.EndReached -> scheduleRetry("stream ended")
            MediaPlayer.Event.Stopped -> if (playedSinceOpen) scheduleRetry("stopped")
        }
    }

    private fun setVideoShown(shown: Boolean) {
        if (shown == videoShown) return
        videoShown = shown
        onVideo(shown)
    }

    private val retry = Runnable { if (wanted) open() }

    private fun scheduleRetry(reason: String) {
        Log.w(TAG, "stream dropped ($reason); retrying")
        setVideoShown(false)
        main.removeCallbacks(retry)
        main.postDelayed(retry, RETRY_MS)
    }

    private val stallCheck = object : Runnable {
        override fun run() {
            if (!wanted) return
            if (SystemClock.elapsedRealtime() - lastProgressAt > STALL_MS) {
                player.stop()
                scheduleRetry("stalled")
                lastProgressAt = SystemClock.elapsedRealtime() + RETRY_MS
            }
            main.postDelayed(this, STALL_CHECK_MS)
        }
    }

    companion object {
        private const val TAG = "CBCKiosk"
        private const val CACHE_MS = 1500
        private const val RETRY_MS = 3000L
        private const val STALL_MS = 15_000L
        private const val STALL_CHECK_MS = 5000L
    }
}
