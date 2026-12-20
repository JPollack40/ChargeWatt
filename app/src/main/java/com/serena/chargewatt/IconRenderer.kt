package com.serena.chargewatt

import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF

/**
 * Draws the "bolt that fills up" symbol: an outlined lightning bolt whose inside fills from
 * the bottom as charging gets faster (empty for Trickle, solid for Super fast).
 *
 * The status bar tints small icons a single colour and only uses the alpha channel, so the
 * tier has to show through shape (how full the bolt is), not colour. The same drawing is
 * used in colour for the notification's large icon and the app's tier list.
 */
object IconRenderer {
    private const val S = 96

    // Bolt outline on a 24x24 grid (matches the design mock-up).
    private val PTS = floatArrayOf(
        13.5f, 1.5f, 4f, 13.5f, 11f, 13.5f, 9.5f, 22.5f, 20f, 9.5f, 13f, 9.5f,
    )

    /** How full the bolt is for a tier: 0, ¼, ½, ¾, full. Null (no reading yet) = empty. */
    fun fillFor(tier: Tier?): Float = (tier?.bars ?: 0) / 4f

    /** Status-bar icon (white; the system tints it). */
    fun statusIcon(tier: Tier?): Bitmap = bolt(S, fillFor(tier), 0xFFFFFFFF.toInt())

    /** Shown in the shade while waiting for a charger. */
    fun idle(): Bitmap = bolt(S, 0f, 0xFFFFFFFF.toInt())

    /** A bolt of any size and colour, [fill] from 0 (outline only) to 1 (solid). */
    fun bolt(size: Int, fill: Float, argb: Int): Bitmap {
        val bmp = Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888)
        val cv = Canvas(bmp)
        val k = size / 24f
        val path = Path().apply {
            for (i in PTS.indices step 2) {
                val x = PTS[i] * k
                val y = PTS[i + 1] * k
                if (i == 0) moveTo(x, y) else lineTo(x, y)
            }
            close()
        }

        val f = fill.coerceIn(0f, 1f)
        if (f > 0f) {
            // Fill from the bolt's bottom (y 22.5) up to its top (y 1.5).
            val top = (22.5f - 21f * f) * k
            cv.save()
            cv.clipRect(RectF(0f, top, size.toFloat(), size.toFloat()))
            cv.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
                this.color = argb
                style = Paint.Style.FILL
            })
            cv.restore()
        }
        cv.drawPath(path, Paint(Paint.ANTI_ALIAS_FLAG).apply {
            this.color = argb
            style = Paint.Style.STROKE
            strokeWidth = 1.8f * k
            strokeJoin = Paint.Join.ROUND
        })
        return bmp
    }
}
