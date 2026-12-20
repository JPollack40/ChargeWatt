package com.serena.chargewatt

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.Intent
import android.graphics.Typeface
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.view.View
import android.widget.Button
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.concurrent.thread

/** Shared bits for the charger screens. */
private object Ui {
    const val WARN = 0xFFC62828.toInt()
    val dayFmt = SimpleDateFormat("EEE d MMM", Locale.getDefault())
    val timeFmt = SimpleDateFormat("h:mm a", Locale.getDefault())
    val shortFmt = SimpleDateFormat("d MMM", Locale.getDefault())

    fun w(v: Double?) = v?.let { "%.1f W".format(it) } ?: "–"

    fun column(a: Activity): Pair<ScrollView, LinearLayout> {
        val pad = (16 * a.resources.displayMetrics.density).toInt()
        val col = LinearLayout(a).apply { orientation = LinearLayout.VERTICAL; setPadding(pad, pad, pad, pad) }
        val sv = ScrollView(a).apply { fitsSystemWindows = true; setBackgroundColor(ChartColors.SURFACE); addView(col) }
        return sv to col
    }

    fun text(c: Context, s: CharSequence, size: Float = 14f, color: Int = ChartColors.TEXT, bold: Boolean = false) =
        TextView(c).apply {
            text = s; textSize = size; setTextColor(color)
            if (bold) setTypeface(typeface, Typeface.BOLD)
        }

    fun row(c: Context, s: CharSequence, onTap: (() -> Unit)?): TextView = text(c, s).apply {
        val p = (10 * resources.displayMetrics.density).toInt()
        setPadding(0, p, 0, p)
        onTap?.let { f ->
            isClickable = true
            val tv = android.util.TypedValue()
            context.theme.resolveAttribute(android.R.attr.selectableItemBackground, tv, true)
            setBackgroundResource(tv.resourceId)
            setOnClickListener { f() }
        }
    }

    /** One charge, for the charger detail list. */
    fun sessionText(s: HistoryDb.Session) = buildString {
        append("${dayFmt.format(Date(s.start))}, ${timeFmt.format(Date(s.start))} · ${BatteryReader.sourceName(s.plugged)}\n")
        append("${s.startLevel}→${s.endLevel}% · below 50% ${w(s.lowAvgW)} · peak ${w(s.peakW)} · avg ${w(s.avgW)}\n")
        append("max ${"%.1f".format(s.maxTemp)}°C · tap to retag")
    }
}

/** One row per charger, fastest below 50% first. */
class ChargersActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var list: LinearLayout

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        title = "Chargers"
        val (sv, col) = Ui.column(this)
        col.addView(Ui.text(this,
            "Name your chargers and cables, then tag charges with them (from the notification while " +
            "charging, or by tapping a charge in Charging history). Sorted by average watts below 50%: " +
            "above that every charger slows down as the battery fills, so it isn't a fair comparison.",
            13f, ChartColors.TEXT_2))
        col.addView(Button(this).apply {
            text = "+ Add charger"
            setOnClickListener {
                Chargers.askName(this@ChargersActivity, "New charger", "", "e.g. Desk 45W brick") { name ->
                    thread { HistoryDb.get(this@ChargersActivity).addCharger(name); main.post { load() } }
                }
            }
        })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list)
        setContentView(sv)
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun load() = thread {
        val db = HistoryDb.get(this)
        val sums = runCatching { Chargers.summaries(db) }.getOrDefault(emptyList())
        main.post { if (!isDestroyed) show(sums) }
    }

    private fun show(sums: List<Chargers.Summary>) {
        list.removeAllViews()
        if (sums.isEmpty()) {
            list.addView(Ui.text(this, "\nNo chargers yet. Add one above, or tag a charge from the notification.", 14f, ChartColors.TEXT_2))
            return
        }
        for (s in sums) {
            val body = buildString {
                append(s.charger.name)
                append("\n${s.sessions.size} charge${if (s.sessions.size == 1) "" else "s"}")
                append(" · below 50% ${Ui.w(s.typicalLowW)} · peak ${Ui.w(s.typicalPeakW)}")
                s.lastUsed?.let { append("\nLast used ${Ui.shortFmt.format(Date(it))}") }
                s.warning?.let { append("\n⚠ $it") }
            }
            val ss = android.text.SpannableString(body)
            ss.setSpan(android.text.style.StyleSpan(Typeface.BOLD), 0, s.charger.name.length, 0)
            ss.setSpan(android.text.style.RelativeSizeSpan(1.1f), 0, s.charger.name.length, 0)
            s.warning?.let {
                val i = body.indexOf("⚠")
                ss.setSpan(android.text.style.ForegroundColorSpan(Ui.WARN), i, body.length, 0)
            }
            list.addView(Ui.row(this, ss) {
                startActivity(Intent(this, ChargerActivity::class.java).putExtra("charger", s.charger.id))
            })
        }
        list.addView(Ui.text(this,
            "\n“Peak” and “below 50%” are typical values (the median of the charger's charges). " +
            "⚠ means its last 3 charges ran over 20% slower than its earlier ones.",
            12f, ChartColors.TEXT_2))
    }
}

/** One charger: rename, merge, delete, and its charges (tap to retag). */
class ChargerActivity : Activity() {
    private val main = Handler(Looper.getMainLooper())
    private lateinit var summary: TextView
    private lateinit var list: LinearLayout
    private var id = -1L
    private var current: Chargers.Summary? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        id = intent.getLongExtra("charger", -1)
        val (sv, col) = Ui.column(this)
        summary = Ui.text(this, "", 15f)
        col.addView(summary)
        val buttons = LinearLayout(this).apply { orientation = LinearLayout.HORIZONTAL }
        buttons.addView(Button(this).apply { text = "Rename"; setOnClickListener { rename() } })
        buttons.addView(Button(this).apply { text = "Merge"; setOnClickListener { merge() } })
        buttons.addView(Button(this).apply { text = "Delete"; setOnClickListener { delete() } })
        col.addView(buttons)
        col.addView(Ui.text(this, "Charges", 16f, bold = true).apply {
            setPadding(0, (16 * resources.displayMetrics.density).toInt(), 0, 0)
        })
        list = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        col.addView(list)
        setContentView(sv)
    }

    override fun onResume() {
        super.onResume()
        load()
    }

    private fun load() = thread {
        val db = HistoryDb.get(this)
        val c = runCatching { db.chargers().firstOrNull { it.id == id } }.getOrNull()
        val s = c?.let { Chargers.summarize(it, db.sessionsFor(it.id)) }
        main.post {
            if (isDestroyed) return@post
            if (s == null) { finish(); return@post }
            show(s)
        }
    }

    private fun show(s: Chargers.Summary) {
        current = s
        title = s.charger.name
        summary.text = buildString {
            append("${s.sessions.size} charge${if (s.sessions.size == 1) "" else "s"}")
            append(" · typical below 50% ${Ui.w(s.typicalLowW)} · typical peak ${Ui.w(s.typicalPeakW)}")
            s.warning?.let { append("\n\n⚠ $it") }
        }
        list.removeAllViews()
        if (s.sessions.isEmpty()) list.addView(Ui.text(this, "No charges tagged with this charger yet.", 14f, ChartColors.TEXT_2))
        for (x in s.sessions) list.addView(Ui.row(this, Ui.sessionText(x)) { Chargers.showPicker(this, x.id) { load() } })
    }

    private fun rename() {
        val c = current?.charger ?: return
        Chargers.askName(this, "Rename charger", c.name, "Name") { name ->
            thread { HistoryDb.get(this).renameCharger(c.id, name); Chargers.changed(this); main.post { load() } }
        }
    }

    private fun merge() {
        val s = current ?: return
        thread {
            val others = HistoryDb.get(this).chargers().filter { it.id != s.charger.id }
            main.post {
                if (others.isEmpty()) {
                    AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                        .setMessage("There's no other charger to merge into.").setPositiveButton("OK", null).show()
                    return@post
                }
                AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                    .setTitle("Merge “${s.charger.name}” into…")
                    .setItems(others.map { it.name }.toTypedArray()) { _, i ->
                        val into = others[i]
                        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                            .setMessage("Move all ${s.sessions.size} charges of “${s.charger.name}” to “${into.name}” and remove “${s.charger.name}”?")
                            .setPositiveButton("Merge") { _, _ ->
                                thread {
                                    HistoryDb.get(this).mergeCharger(s.charger.id, into.id)
                                    Chargers.changed(this)
                                    main.post {
                                        startActivity(Intent(this, ChargerActivity::class.java).putExtra("charger", into.id))
                                        finish()
                                    }
                                }
                            }
                            .setNegativeButton("Cancel", null).show()
                    }
                    .setNegativeButton("Cancel", null).show()
            }
        }
    }

    private fun delete() {
        val s = current ?: return
        AlertDialog.Builder(this, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
            .setMessage("Delete “${s.charger.name}”? Its ${s.sessions.size} charges stay in your history, untagged.")
            .setPositiveButton("Delete") { _, _ ->
                thread { HistoryDb.get(this).deleteCharger(s.charger.id); Chargers.changed(this); main.post { finish() } }
            }
            .setNegativeButton("Cancel", null).show()
    }
}
