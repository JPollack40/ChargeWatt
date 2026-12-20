package com.serena.chargewatt

import android.annotation.SuppressLint
import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.util.TypedValue
import android.view.MotionEvent
import android.view.View
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.log10
import kotlin.math.pow

/**
 * Small, dependency-free charts for the history screen. Shared rules: one y-axis, light
 * gridlines, 2dp lines, text in text colours (series colour only on the marks), a legend
 * when there are two series, and touch-and-drag to read exact values.
 */
object ChartColors {
    const val SERIES_1 = 0xFF257DE0.toInt() // blue
    const val SERIES_2 = 0xFFF47230.toInt() // orange
    const val TEXT = 0xFF191919.toInt()
    const val TEXT_2 = 0xFF666666.toInt()
    const val GRID = 0xFFE6E6E6.toInt()
    const val SURFACE = 0xFFFFFFFF.toInt()
    const val TIP_BG = 0xFF2B2B2B.toInt()
}

abstract class ChartView(c: Context) : View(c) {
    protected val d = resources.displayMetrics.density
    protected fun dp(v: Float) = v * d
    private fun sp(v: Float) = TypedValue.applyDimension(TypedValue.COMPLEX_UNIT_SP, v, resources.displayMetrics)

    protected val label = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ChartColors.TEXT_2; textSize = sp(11f) }
    private val legendText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ChartColors.TEXT; textSize = sp(12f) }
    private val grid = Paint().apply { color = ChartColors.GRID; strokeWidth = dp(1f) }
    private val tipBg = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = ChartColors.TIP_BG }
    private val tipText = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = 0xFFFFFFFF.toInt(); textSize = sp(12f) }
    private val cross = Paint().apply { color = 0xFF9E9E9E.toInt(); strokeWidth = dp(1f) }
    protected val mark = Paint(Paint.ANTI_ALIAS_FLAG)

    /** Legend entries (name to colour); drawn only when there are two or more. */
    var legend: List<Pair<String, Int>> = emptyList()
    var emptyText = "No charges recorded yet"
    var xTitle = ""
    var yUnit = "W"

    protected val plot = RectF()
    protected var x0 = 0f; protected var x1 = 1f
    protected var y0 = 0f; protected var y1 = 1f
    private var yTicks = listOf(0f)
    private var touchX: Float? = null

    protected abstract fun hasData(): Boolean
    /** Sets x0/x1 and the data's max y. */
    protected abstract fun bounds(): Pair<Float, Float>
    protected abstract fun drawData(cv: Canvas)
    protected abstract fun xLabels(): List<Pair<Float, String>>
    /** Lines for the tooltip at data x nearest the finger, and the x to draw the guide at. */
    protected abstract fun tooltip(x: Float): Pair<Float, List<String>>?

    protected fun px(x: Float) = plot.left + (x - x0) / (x1 - x0).coerceAtLeast(1e-6f) * plot.width()
    protected fun py(y: Float) = plot.bottom - (y - y0) / (y1 - y0).coerceAtLeast(1e-6f) * plot.height()
    private fun dataX(px: Float) = x0 + (px - plot.left) / plot.width() * (x1 - x0)

    override fun onMeasure(w: Int, h: Int) {
        setMeasuredDimension(MeasureSpec.getSize(w), dp(230f).toInt())
    }

    override fun onDraw(cv: Canvas) {
        cv.drawColor(ChartColors.SURFACE)
        if (!hasData()) {
            label.textAlign = Paint.Align.CENTER
            cv.drawText(emptyText, width / 2f, height / 2f, label)
            label.textAlign = Paint.Align.LEFT
            return
        }
        val (_, maxY) = bounds()
        yTicks = niceTicks(maxY)
        y0 = 0f; y1 = yTicks.last()

        val legendH = if (legend.size >= 2) dp(22f) else 0f
        val yLabelW = yTicks.withIndex().maxOf { (i, t) -> label.measureText(yLabel(i, t)) } + dp(8f)
        plot.set(yLabelW, legendH + dp(10f), width - dp(10f), height - dp(if (xTitle.isEmpty()) 22f else 36f))

        // Legend: a short line of the series colour, then the name in text colour.
        if (legend.size >= 2) {
            var lx = plot.left
            val ly = dp(14f)
            for ((name, col) in legend) {
                mark.color = col; mark.strokeWidth = dp(3f); mark.style = Paint.Style.STROKE
                mark.strokeCap = Paint.Cap.ROUND
                cv.drawLine(lx, ly - dp(4f), lx + dp(14f), ly - dp(4f), mark)
                cv.drawText(name, lx + dp(20f), ly, legendText)
                lx += dp(20f) + legendText.measureText(name) + dp(16f)
            }
        }

        // Gridlines and y labels (unit on the top label only).
        label.textAlign = Paint.Align.RIGHT
        for ((i, t) in yTicks.withIndex()) {
            val y = py(t)
            cv.drawLine(plot.left, y, plot.right, y, grid)
            cv.drawText(yLabel(i, t), plot.left - dp(6f), y + dp(4f), label)
        }
        label.textAlign = Paint.Align.CENTER
        for ((x, s) in xLabels()) {
            // Keep edge labels (0%, 100%) fully on screen.
            val half = label.measureText(s) / 2
            cv.drawText(s, px(x).coerceIn(half + dp(1f), width - half - dp(1f)), plot.bottom + dp(15f), label)
        }
        if (xTitle.isNotEmpty()) cv.drawText(xTitle, plot.centerX(), plot.bottom + dp(30f), label)
        label.textAlign = Paint.Align.LEFT

        cv.save()
        cv.clipRect(plot.left - dp(6f), plot.top - dp(6f), plot.right + dp(6f), plot.bottom + dp(1f))
        drawData(cv)
        cv.restore()

        touchX?.let { tx -> tooltip(dataX(tx))?.let { (gx, lines) -> drawTip(cv, px(gx), lines) } }
    }

    private fun drawTip(cv: Canvas, gx: Float, lines: List<String>) {
        cv.drawLine(gx, plot.top, gx, plot.bottom, cross)
        val pad = dp(8f)
        val lh = tipText.textSize * 1.3f
        val w = lines.maxOf { tipText.measureText(it) } + pad * 2
        val h = lh * lines.size + pad * 1.4f
        var left = gx + dp(10f)
        if (left + w > width) left = gx - dp(10f) - w
        val r = RectF(left.coerceAtLeast(0f), plot.top, left.coerceAtLeast(0f) + w, plot.top + h)
        cv.drawRoundRect(r, dp(6f), dp(6f), tipBg)
        lines.forEachIndexed { i, s -> cv.drawText(s, r.left + pad, r.top + pad + lh * i + tipText.textSize * 0.8f, tipText) }
    }

    private fun yLabel(i: Int, t: Float) = fmtTick(t) + if (i == yTicks.lastIndex) " $yUnit" else ""

    private val slop = android.view.ViewConfiguration.get(c).scaledTouchSlop
    private var downX = 0f
    private var downY = 0f
    private var dragging = false

    /**
     * Tap to show values at that point (they stay until the next touch); drag sideways to
     * move along the chart. A vertical swipe is left to the page so it still scrolls.
     */
    @SuppressLint("ClickableViewAccessibility")
    override fun onTouchEvent(e: MotionEvent): Boolean {
        if (!hasData()) return false
        when (e.actionMasked) {
            MotionEvent.ACTION_DOWN -> {
                downX = e.x; downY = e.y; dragging = false
            }
            MotionEvent.ACTION_MOVE -> {
                val dx = abs(e.x - downX); val dy = abs(e.y - downY)
                if (!dragging && dx > slop && dx > dy) {
                    dragging = true
                    parent?.requestDisallowInterceptTouchEvent(true)
                }
                if (dragging) { touchX = e.x.coerceIn(plot.left, plot.right); invalidate() }
            }
            MotionEvent.ACTION_UP -> {
                if (!dragging) { touchX = e.x.coerceIn(plot.left, plot.right); invalidate() }
                dragging = false
            }
            MotionEvent.ACTION_CANCEL -> dragging = false
        }
        return true
    }

    private fun niceTicks(max: Float): List<Float> {
        val m = if (max <= 0f) 1f else max
        val raw = m / 4f
        val mag = 10f.pow(floor(log10(raw)))
        val step = listOf(1f, 2f, 2.5f, 5f, 10f).map { it * mag }.first { it >= raw }
        val top = ceil(m / step) * step
        return generateSequence(0f) { it + step }.takeWhile { it <= top + step / 2 }.toList()
    }

    private fun fmtTick(v: Float) = if (abs(v - Math.round(v)) < 0.01f) Math.round(v).toString() else "%.1f".format(v)
}

/** Lines over a numeric x (battery %). Gaps in x (missing %s) break the line. */
class LineChart(c: Context) : ChartView(c) {
    class Series(val name: String, val color: Int, val pts: List<Pair<Float, Float>>)
    var series: List<Series> = emptyList()
        set(v) { field = v; invalidate() }
    var xFormat: (Float) -> String = { "${it.toInt()}%" }
    var xRange: Pair<Float, Float>? = null

    override fun hasData() = series.any { it.pts.isNotEmpty() }
    override fun bounds(): Pair<Float, Float> {
        val all = series.flatMap { it.pts }
        val r = xRange
        x0 = r?.first ?: all.minOf { it.first }
        x1 = r?.second ?: all.maxOf { it.first }
        if (x1 - x0 < 1f) { x0 -= 1f; x1 += 1f }
        return 0f to all.maxOf { it.second }
    }

    override fun drawData(cv: Canvas) {
        for (s in series) {
            mark.color = s.color; mark.style = Paint.Style.STROKE; mark.strokeWidth = dp(2f)
            mark.strokeJoin = Paint.Join.ROUND; mark.strokeCap = Paint.Cap.ROUND
            val p = Path()
            var prev: Float? = null
            for ((x, y) in s.pts) {
                if (prev == null || x - prev > 1.5f) p.moveTo(px(x), py(y)) else p.lineTo(px(x), py(y))
                prev = x
            }
            cv.drawPath(p, mark)
            // Lone points (no neighbour within 1%) would be invisible as a path: dot them.
            mark.style = Paint.Style.FILL
            s.pts.forEachIndexed { i, (x, y) ->
                val l = s.pts.getOrNull(i - 1)?.first; val r = s.pts.getOrNull(i + 1)?.first
                if ((l == null || x - l > 1.5f) && (r == null || r - x > 1.5f)) cv.drawCircle(px(x), py(y), dp(3f), mark)
            }
        }
    }

    override fun xLabels(): List<Pair<Float, String>> {
        val step = if (x1 - x0 > 50) 20 else if (x1 - x0 > 20) 10 else 5
        val first = (ceil(x0 / step) * step).toInt()
        return (first..x1.toInt() step step).map { it.toFloat() to xFormat(it.toFloat()) }
    }

    override fun tooltip(x: Float): Pair<Float, List<String>>? {
        val near = series.flatMap { it.pts }.minByOrNull { abs(it.first - x) }?.first ?: return null
        val lines = mutableListOf(xFormat(near))
        for (s in series) s.pts.firstOrNull { it.first == near }?.let { lines += "${s.name}: ${"%.1f".format(it.second)} $yUnit" }
        return near to lines
    }
}

/** One bar per charge (average watts) with a dot for its peak. */
class SessionBars(c: Context) : ChartView(c) {
    class Bar(val label: String, val tip: String, val avg: Float, val peak: Float)
    var bars: List<Bar> = emptyList()
        set(v) { field = v; invalidate() }

    override fun hasData() = bars.isNotEmpty()
    override fun bounds(): Pair<Float, Float> {
        x0 = -0.5f; x1 = bars.size - 0.5f
        return 0f to bars.maxOf { maxOf(it.avg, it.peak) }
    }

    override fun drawData(cv: Canvas) {
        val slot = plot.width() / bars.size
        val w = (slot - dp(2f)).coerceIn(dp(2f), dp(18f))
        bars.forEachIndexed { i, b ->
            val cx = px(i.toFloat())
            mark.style = Paint.Style.FILL; mark.color = ChartColors.SERIES_1
            val top = py(b.avg)
            val rr = minOf(dp(4f), w / 2)
            // Rounded data end at the top, square at the baseline.
            cv.drawRoundRect(RectF(cx - w / 2, top, cx + w / 2, plot.bottom), rr, rr, mark)
            cv.drawRect(cx - w / 2, (top + rr).coerceAtMost(plot.bottom), cx + w / 2, plot.bottom, mark)
        }
        bars.forEachIndexed { i, b ->
            val cx = px(i.toFloat()); val cy = py(b.peak)
            mark.color = ChartColors.SURFACE
            cv.drawCircle(cx, cy, dp(5.5f), mark) // surface ring so the dot reads over the bar
            mark.color = ChartColors.SERIES_2
            cv.drawCircle(cx, cy, dp(4f), mark)
        }
    }

    override fun xLabels(): List<Pair<Float, String>> {
        if (bars.isEmpty()) return emptyList()
        val idx = if (bars.size <= 3) bars.indices.toList() else listOf(0, bars.size / 2, bars.lastIndex)
        return idx.distinct().map { it.toFloat() to bars[it].label }
    }

    override fun tooltip(x: Float): Pair<Float, List<String>>? {
        val i = Math.round(x).coerceIn(0, bars.lastIndex)
        val b = bars[i]
        return i.toFloat() to listOf(b.tip, "Average: ${"%.1f".format(b.avg)} W", "Peak: ${"%.1f".format(b.peak)} W")
    }
}

/** Readings as dots: x = battery temperature, y = watts. */
class TempScatter(c: Context) : ChartView(c) {
    var pts: List<Pair<Float, Float>> = emptyList()
        set(v) { field = v; invalidate() }

    override fun hasData() = pts.isNotEmpty()
    override fun bounds(): Pair<Float, Float> {
        x0 = floor(pts.minOf { it.first }) - 0.5f
        x1 = ceil(pts.maxOf { it.first }) + 0.5f
        return 0f to pts.maxOf { it.second }
    }

    override fun drawData(cv: Canvas) {
        mark.style = Paint.Style.FILL; mark.color = ChartColors.SERIES_1
        mark.alpha = if (pts.size > 300) 90 else 170
        for ((x, y) in pts) cv.drawCircle(px(x), py(y), dp(2.5f), mark)
        mark.alpha = 255
    }

    override fun xLabels(): List<Pair<Float, String>> {
        val span = x1 - x0
        val step = if (span > 12) 5 else if (span > 5) 2 else 1
        val first = ceil(x0 / step).toInt() * step
        return (first..floor(x1).toInt() step step).map { it.toFloat() to "$it°" }
    }

    override fun tooltip(x: Float): Pair<Float, List<String>>? {
        val near = pts.filter { abs(it.first - x) <= 0.25f }
        if (near.isEmpty()) return null
        val t = near.first().first
        return t to listOf("%.1f°C".format(t), "${near.size} readings", "Average: ${"%.1f".format(near.map { it.second }.average())} W")
    }
}
