package org.cinemabaptist.kiosk

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RadialGradient
import android.graphics.Rect
import android.graphics.RectF
import android.graphics.Shader
import android.graphics.Typeface
import android.text.Layout
import android.text.StaticLayout
import android.text.TextPaint
import android.text.TextUtils
import android.view.View
import kotlin.math.max
import kotlin.math.min

/**
 * The directions screen: the uploaded template as background, with a darkened
 * panel holding the subtitle, title and room list. Sizes are percentages of the
 * screen width, matching the admin preview (.tv-preview in admin.css).
 */
class SignageView(context: Context) : View(context) {
    var content: SignageContent = Manifest.DEFAULT.signage
        set(v) { field = v; invalidate() }

    var background: Bitmap? = null
        set(v) { field = v; invalidate() }

    private val bgPaint = Paint(Paint.ANTI_ALIAS_FLAG or Paint.FILTER_BITMAP_FLAG)
    private val panelPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val linePaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val dotPaint = Paint(Paint.ANTI_ALIAS_FLAG)
    private val subtitlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply {
        typeface = Typeface.DEFAULT_BOLD
        letterSpacing = 0.25f
    }
    private val titlePaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private val labelPaint = TextPaint(Paint.ANTI_ALIAS_FLAG).apply { typeface = Typeface.DEFAULT_BOLD }
    private val locationPaint = TextPaint(Paint.ANTI_ALIAS_FLAG)
    private val src = Rect()
    private val dst = RectF()

    override fun onDraw(canvas: Canvas) {
        val w = width.toFloat()
        val h = height.toFloat()
        if (w <= 0f || h <= 0f) return
        val cq = w / 100f
        val c = content

        drawBackground(canvas, w, h)

        // Panel
        val left = 0.06f * w
        val right = 0.94f * w
        val top = 0.09f * h
        val bottom = 0.91f * h
        panelPaint.color = Color.argb((c.panelOpacity * 255).toInt(), 0, 0, 0)
        dst.set(left, top, right, bottom)
        canvas.drawRoundRect(dst, 1.2f * cq, 1.2f * cq, panelPaint)

        val x0 = left + 5 * cq
        val x1 = right - 5 * cq
        val textWidth = (x1 - x0).toInt()
        var y = top + 4 * cq

        // Subtitle (small caps line in the accent color)
        if (c.subtitle.isNotBlank()) {
            subtitlePaint.textSize = 1.9f * cq
            subtitlePaint.color = c.accentColor
            val fm = subtitlePaint.fontMetrics
            val text = TextUtils.ellipsize(c.subtitle.uppercase(), subtitlePaint, textWidth.toFloat(), TextUtils.TruncateAt.END)
            canvas.drawText(text, 0, text.length, x0, y - fm.ascent, subtitlePaint)
            y += fm.descent - fm.ascent + 0.6f * cq
        }

        // Title (up to two lines)
        if (c.title.isNotBlank()) {
            titlePaint.textSize = 4.6f * cq
            titlePaint.color = c.textColor
            val layout = StaticLayout.Builder.obtain(c.title, 0, c.title.length, titlePaint, textWidth)
                .setAlignment(Layout.Alignment.ALIGN_NORMAL)
                .setLineSpacing(0f, 1.0f)
                .setIncludePad(false)
                .setMaxLines(2)
                .setEllipsize(TextUtils.TruncateAt.END)
                .build()
            canvas.save()
            canvas.translate(x0, y)
            layout.draw(canvas)
            canvas.restore()
            y += layout.height + 2.4f * cq
        }

        // Room rows, spaced evenly in what's left of the panel
        val items = c.items.filter { it.label.isNotBlank() || it.location.isNotBlank() }
        if (items.isEmpty()) return
        val size = min(2.9f, 22f / items.size) * cq
        labelPaint.textSize = size
        labelPaint.color = c.textColor
        locationPaint.textSize = size
        locationPaint.color = c.textColor
        locationPaint.alpha = (0.85f * Color.alpha(c.textColor)).toInt()
        dotPaint.color = c.accentColor
        linePaint.color = Color.argb(38, 255, 255, 255)
        linePaint.strokeWidth = max(1f, 0.08f * cq)

        val rowH = size * 1.45f + 1f * cq
        val areaBottom = bottom - 4 * cq
        val gap = max(0f, (areaBottom - y - rowH * items.size) / (items.size + 1))
        val fm = labelPaint.fontMetrics
        val dotR = 0.45f * cq
        val labelX = x0 + 2 * dotR + 2 * cq

        items.forEachIndexed { i, item ->
            val rowTop = y + gap * (i + 1) + rowH * i
            val mid = rowTop + rowH / 2
            val baseline = mid - (fm.ascent + fm.descent) / 2

            canvas.drawCircle(x0 + dotR, mid, dotR, dotPaint)

            val locWidth = min(locationPaint.measureText(item.location), (x1 - labelX) * 0.5f)
            val loc = TextUtils.ellipsize(item.location, locationPaint, locWidth, TextUtils.TruncateAt.END)
            val locDrawn = locationPaint.measureText(loc, 0, loc.length)
            canvas.drawText(loc, 0, loc.length, x1 - locDrawn, baseline, locationPaint)

            val labelRoom = x1 - labelX - locDrawn - 2 * cq
            val label = TextUtils.ellipsize(item.label, labelPaint, labelRoom, TextUtils.TruncateAt.END)
            canvas.drawText(label, 0, label.length, labelX, baseline, labelPaint)

            if (i < items.lastIndex) {
                val ly = rowTop + rowH
                canvas.drawLine(x0, ly, x1, ly, linePaint)
            }
        }
    }

    private fun drawBackground(canvas: Canvas, w: Float, h: Float) {
        val bmp = background
        if (bmp != null && !bmp.isRecycled) {
            // center-crop, like CSS background-size: cover
            val scale = max(w / bmp.width, h / bmp.height)
            val sw = (w / scale).toInt()
            val sh = (h / scale).toInt()
            val sx = (bmp.width - sw) / 2
            val sy = (bmp.height - sh) / 2
            src.set(sx, sy, sx + sw, sy + sh)
            dst.set(0f, 0f, w, h)
            canvas.drawBitmap(bmp, src, dst, bgPaint)
        } else {
            bgPaint.shader = RadialGradient(
                0.3f * w, 0.2f * h, max(w, h),
                Color.parseColor("#2B3340"), Color.parseColor("#0B0D10"), Shader.TileMode.CLAMP,
            )
            canvas.drawRect(0f, 0f, w, h, bgPaint)
            bgPaint.shader = null
        }
    }
}
