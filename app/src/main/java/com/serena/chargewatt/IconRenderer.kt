package com.serena.chargewatt

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import kotlin.math.roundToInt

/**
 * Draws the status-bar icon at runtime. Android tints small icons a single colour and only
 * uses the alpha channel, so tiers are shown by shape (number, bolt, bars), not by colour.
 */
object IconRenderer {
    private const val S = 96
    private const val SLOTS = 4

    private val textPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = 0xFFFFFFFF.toInt()
        typeface = Typeface.create(Typeface.DEFAULT, Typeface.BOLD)
        textAlign = Paint.Align.CENTER
    }
    private val fill = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt() }

    fun render(watts: Double?, tier: Tier?, mode: IconMode): Bitmap {
        val bmp = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val label = watts?.let { it.roundToInt().coerceAtMost(999).toString() } ?: "--"
        val bars = tier?.bars ?: 0
        when (mode) {
            IconMode.NUMBER -> drawText(cv, label, RectF(0f, 0f, S.toFloat(), S.toFloat()))
            IconMode.TIER -> {
                drawBolt(cv, RectF(S * 0.2f, 0f, S * 0.8f, S * 0.68f))
                drawBars(cv, bars, RectF(0f, S * 0.76f, S.toFloat(), S.toFloat()))
            }
            IconMode.BOTH -> {
                drawText(cv, label, RectF(0f, 0f, S.toFloat(), S * 0.72f))
                drawBars(cv, bars, RectF(0f, S * 0.8f, S.toFloat(), S.toFloat()))
            }
        }
        return bmp
    }

    fun idle(): Bitmap {
        val bmp = Bitmap.createBitmap(S, S, Bitmap.Config.ARGB_8888)
        drawBolt(Canvas(bmp), RectF(S * 0.2f, S * 0.05f, S * 0.8f, S * 0.95f))
        return bmp
    }

    private fun drawText(cv: Canvas, s: String, box: RectF) {
        textPaint.textSize = box.height()
        while (textPaint.textSize > 10f && textPaint.measureText(s) > box.width() * 0.98f) {
            textPaint.textSize -= 2f
        }
        val fm = textPaint.fontMetrics
        // Centre cap-height-ish text in the box.
        val baseline = box.centerY() - (fm.ascent + fm.descent) / 2f
        cv.drawText(s, box.centerX(), baseline, textPaint)
    }

    private fun drawBars(cv: Canvas, filled: Int, box: RectF) {
        val gap = box.width() * 0.06f
        val w = (box.width() - gap * (SLOTS - 1)) / SLOTS
        for (i in 0 until SLOTS) {
            val l = box.left + i * (w + gap)
            fill.alpha = if (i < filled) 255 else 70
            cv.drawRoundRect(RectF(l, box.top, l + w, box.bottom), 4f, 4f, fill)
        }
        fill.alpha = 255
    }

    private fun drawBolt(cv: Canvas, b: RectF) {
        val pts = floatArrayOf(
            0.62f, 0.00f, 0.10f, 0.58f, 0.45f, 0.58f, 0.32f, 1.00f,
            0.90f, 0.38f, 0.55f, 0.38f, 0.75f, 0.00f,
        )
        val p = Path()
        for (k in pts.indices step 2) {
            val x = b.left + pts[k] * b.width()
            val y = b.top + pts[k + 1] * b.height()
            if (k == 0) p.moveTo(x, y) else p.lineTo(x, y)
        }
        p.close()
        fill.alpha = 255
        cv.drawPath(p, fill)
    }
}
