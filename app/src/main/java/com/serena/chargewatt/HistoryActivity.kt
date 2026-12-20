package com.serena.chargewatt

import android.app.Activity
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.concurrent.Executors

/** Charging history: summary, three charts, and a list of recent charges. */
class HistoryActivity : Activity() {

    private val io = Executors.newSingleThreadExecutor()
    private val main = Handler(Looper.getMainLooper())

    private lateinit var summary: TextView
    private lateinit var curve: LineChart
    private lateinit var curveNote: TextView
    private lateinit var bars: SessionBars
    private lateinit var scatter: TempScatter
    private lateinit var list: LinearLayout

    private val dayFmt = SimpleDateFormat("EEE d MMM", Locale.getDefault())
    private val timeFmt = SimpleDateFormat("h:mm a", Locale.getDefault())
    private val shortFmt = SimpleDateFormat("d MMM", Locale.getDefault())

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Charging history"
        val pad = (16 * resources.displayMetrics.density).toInt()
        val col = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(pad, pad, pad, pad)
        }

        col.addView(android.widget.Button(this).apply {
            text = "Chargers"
            setOnClickListener { startActivity(android.content.Intent(this@HistoryActivity, ChargersActivity::class.java)) }
        })

        summary = TextView(this).apply { textSize = 15f; setTextColor(ChartColors.TEXT) }
        col.addView(summary)

        col.addView(header("Watts by battery %"))
        col.addView(note("How charging slows as the battery fills. Tap a chart or drag sideways to read values."))
        curve = LineChart(this).apply { xTitle = "Battery level"; xRange = 0f to 100f }
        col.addView(curve)
        curveNote = note("")
        col.addView(curveNote)

        col.addView(header("Average and peak watts per charge"))
        col.addView(note("Last 30 charges, oldest on the left. Bar = average, dot = peak."))
        bars = SessionBars(this).apply {
            legend = listOf("Average" to ChartColors.SERIES_1, "Peak" to ChartColors.SERIES_2)
        }
        col.addView(bars)

        col.addView(header("Watts by battery temperature"))
        col.addView(note("Every 10-second reading from the last ${HistoryDb.SAMPLE_DAYS} days. The phone slows charging when the battery gets warm."))
        scatter = TempScatter(this).apply { xTitle = "Battery temperature (°C)" }
        col.addView(scatter)

        col.addView(header("Recent charges"))
        col.addView(note("Tap a charge to tag (or change) the charger it used."))
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list)

        setContentView(ScrollView(this).apply {
            fitsSystemWindows = true
            setBackgroundColor(ChartColors.SURFACE)
            addView(col)
        })
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    override fun onDestroy() {
        io.shutdown()
        super.onDestroy()
    }

    private fun load() {
        io.execute {
            val db = HistoryDb.get(this)
            val now = System.currentTimeMillis()
            val sessions = runCatching { db.sessions(30) }.getOrDefault(emptyList())
            val avg30 = runCatching { db.levelAverages(now - 30 * 86_400_000L) }.getOrDefault(emptyList())
            val latest = sessions.firstOrNull()?.let { runCatching { db.levels(it.id) }.getOrDefault(emptyList()) }.orEmpty()
            val samples = runCatching { db.samples(now - HistoryDb.SAMPLE_DAYS * 86_400_000L) }.getOrDefault(emptyList())
            val perSession = sessions.associate { it.id to runCatching { db.levels(it.id) }.getOrDefault(emptyList()) }
            main.post { if (!isDestroyed) show(sessions, avg30, latest, samples, perSession) }
        }
    }

    private fun show(
        sessions: List<HistoryDb.Session>,
        avg30: List<HistoryDb.LevelPoint>,
        latest: List<HistoryDb.LevelPoint>,
        samples: List<HistoryDb.Sample>,
        perSession: Map<Long, List<HistoryDb.LevelPoint>>,
    ) {
        val recent = sessions.filter { it.start >= System.currentTimeMillis() - 30 * 86_400_000L }
        summary.text = if (sessions.isEmpty()) {
            "No charges recorded yet. ChargeWatt records every charge from now on while the monitor is on."
        } else {
            val avg = recent.map { it.avgW }.average().takeIf { !it.isNaN() }
            val best = recent.maxOfOrNull { it.peakW }
            val energy = recent.sumOf { it.energyWh }
            buildString {
                append("${recent.size} charge${if (recent.size == 1) "" else "s"} in the last 30 days")
                avg?.let { append(" · average ${"%.1f".format(it)} W") }
                best?.let { append(" · best peak ${"%.1f".format(it)} W") }
                append(" · ${"%.1f".format(energy)} Wh into the battery")
            }
        }

        val curveSeries = mutableListOf<LineChart.Series>()
        val pts30 = avg30.map { it.level.toFloat() to it.avgW.toFloat() }
        if (recent.size >= 2 && pts30.isNotEmpty()) {
            curveSeries += LineChart.Series("Last 30 days", ChartColors.SERIES_1, pts30)
        }
        if (latest.isNotEmpty()) {
            curveSeries += LineChart.Series("Latest charge", ChartColors.SERIES_2, latest.map { it.level.toFloat() to it.avgW.toFloat() })
        }
        curve.legend = if (curveSeries.size >= 2) curveSeries.map { it.name to it.color } else emptyList()
        curve.series = curveSeries
        curveNote.text = when {
            sessions.isEmpty() -> ""
            curveSeries.size == 1 -> "Showing the latest charge. A 30-day average line appears after a second charge."
            else -> ""
        }
        curveNote.visibility = if (curveNote.text.isEmpty()) View.GONE else View.VISIBLE

        bars.bars = sessions.take(30).reversed().map {
            SessionBars.Bar(shortFmt.format(Date(it.start)), "${dayFmt.format(Date(it.start))}, ${timeFmt.format(Date(it.start))}",
                it.avgW.toFloat(), it.peakW.toFloat())
        }
        scatter.pts = samples.map { it.temp.toFloat() to it.watts.toFloat() }

        list.removeAllViews()
        if (sessions.isEmpty()) list.addView(note("Nothing yet."))
        for (s in sessions) list.addView(sessionRow(s, perSession[s.id].orEmpty()))
    }

    private fun sessionRow(s: HistoryDb.Session, levels: List<HistoryDb.LevelPoint>): View {
        val mins = ((s.end - s.start) / 60_000).coerceAtLeast(1)
        val first = levels.associate { it.level to it.firstT }
        // "20→80%" time when this charge covered that span; otherwise minutes per 10%.
        val span = if (first.containsKey(20) && first.containsKey(80)) {
            "20→80% in ${(first.getValue(80) - first.getValue(20)) / 60_000} min"
        } else if (s.endLevel - s.startLevel >= 5) {
            "${"%.0f".format(mins * 10.0 / (s.endLevel - s.startLevel))} min per 10%"
        } else null
        return TextView(this).apply {
            textSize = 14f
            setTextColor(ChartColors.TEXT)
            val p = (8 * resources.displayMetrics.density).toInt()
            setPadding(0, p, 0, p)
            val charger = when {
                s.chargerName != null -> "🔌 ${s.chargerName}"
                s.suggestedName != null -> "Suggested: ${s.suggestedName}? Tap to confirm"
                else -> "No charger tagged"
            }
            text = buildString {
                append("${dayFmt.format(Date(s.start))}, ${timeFmt.format(Date(s.start))} · ${BatteryReader.sourceName(s.plugged)}\n")
                append("${s.startLevel}→${s.endLevel}% in ${fmtMins(mins)} · avg ${"%.1f".format(s.avgW)} W · peak ${"%.1f".format(s.peakW)} W")
                append("\n${"%.1f".format(s.energyWh)} Wh · max ${"%.1f".format(s.maxTemp)}°C")
                span?.let { append(" · $it") }
                s.lowAvgW?.let { append("\nBelow 50%: avg ${"%.1f".format(it)} W") }
                append("\n$charger")
            }
            isClickable = true
            val tv = android.util.TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
            setBackgroundResource(tv.resourceId)
            setOnClickListener { Chargers.showPicker(this@HistoryActivity, s.id) { load() } }
        }
    }

    private fun fmtMins(m: Long) = if (m < 60) "$m min" else "${m / 60} h ${m % 60} min"

    private fun header(s: String) = TextView(this).apply {
        text = s
        textSize = 16f
        setTextColor(ChartColors.TEXT)
        setTypeface(typeface, Typeface.BOLD)
        setPadding(0, (24 * resources.displayMetrics.density).toInt(), 0, 2)
    }

    private fun note(s: String) = TextView(this).apply {
        text = s
        textSize = 13f
        setTextColor(ChartColors.TEXT_2)
        setPadding(0, 0, 0, (6 * resources.displayMetrics.density).toInt())
    }
}
