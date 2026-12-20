package com.serena.chargewatt

import android.app.Activity
import android.app.AlertDialog
import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.text.InputType
import android.widget.EditText
import android.widget.FrameLayout
import kotlin.concurrent.thread

/**
 * Chargers are names you give (Android can't tell one charger or cable from another). Each
 * charge can be tagged with one; the Chargers screen compares them.
 */

/** The charge in progress, as the notification shows it. Written by [Recorder] and tagging. */
object CurrentCharge {
    data class Snapshot(
        val sessionId: Long? = null,
        val chargerId: Long? = null, val chargerName: String? = null,
        val suggestedId: Long? = null, val suggestedName: String? = null,
    ) {
        val key get() = "$sessionId/$chargerId/$chargerName/$suggestedId/$suggestedName"
    }

    @Volatile private var current = Snapshot()

    fun snapshot() = current
    fun clear() { current = Snapshot() }

    /** Re-reads the current charge's tag and suggestion (after tagging, renaming, merging…). */
    fun reload(db: HistoryDb, sessionId: Long? = current.sessionId) {
        val s = sessionId?.let { db.session(it) } ?: return
        current = Snapshot(s.id, s.chargerId, s.chargerName, s.suggestedId, s.suggestedName)
    }

    fun forSession(sessionId: Long) = current.sessionId == sessionId
}

object Chargers {
    /** Call after any charger or tag change: refreshes the live notification. Background thread. */
    fun changed(c: Context) {
        val db = HistoryDb.get(c)
        runCatching { CurrentCharge.reload(db) }
        ChargeMonitorService.refresh(c)
    }

    data class Summary(
        val charger: HistoryDb.Charger,
        val sessions: List<HistoryDb.Session>, // newest first
        val typicalPeakW: Double?,
        val typicalLowW: Double?,
        val lastUsed: Long?,
        /** Set when recent charges run clearly slower than this charger's earlier ones. */
        val warning: String?,
    )

    fun summaries(db: HistoryDb): List<Summary> =
        db.chargers().map { summarize(it, db.sessionsFor(it.id)) }
            // Fastest below 50% first; chargers with no below-50% charges yet go last.
            .sortedWith(compareByDescending<Summary> { it.typicalLowW ?: -1.0 }
                .thenByDescending { it.typicalPeakW ?: -1.0 })

    fun summarize(c: HistoryDb.Charger, ss: List<HistoryDb.Session>) = Summary(
        c, ss,
        typicalPeakW = Stats.median(ss.map { it.peakW }.filter { it > 0 }),
        typicalLowW = Stats.median(ss.mapNotNull { it.lowAvgW }),
        lastUsed = ss.firstOrNull()?.start,
        warning = weakness(ss),
    )

    /**
     * A charger is flagged when the median of its last [RECENT] charges is under
     * [WEAK_RATIO] × the median of up to 10 charges before them. Uses the below-50% average
     * (fair across start levels); with too few of those, the early peak instead.
     */
    fun weakness(newestFirst: List<HistoryDb.Session>): String? {
        val chrono = newestFirst.reversed()
        fun check(values: List<Double>, what: String): String? {
            if (values.size < RECENT * 2) return null
            val recent = Stats.median(values.takeLast(RECENT)) ?: return null
            val earlier = Stats.median(values.dropLast(RECENT).takeLast(10)) ?: return null
            if (earlier <= 0 || recent >= earlier * WEAK_RATIO) return null
            val pct = ((1 - recent / earlier) * 100).toInt()
            return "Last $RECENT charges $pct% slower $what than before " +
                "(${"%.1f".format(recent)} W vs ${"%.1f".format(earlier)} W). Often a worn cable."
        }
        val low = chrono.mapNotNull { it.lowAvgW }
        return if (low.size >= RECENT * 2) check(low, "below 50%")
               else check(chrono.map { it.earlyPeakW }.filter { it > 0 }, "at peak")
    }

    private const val RECENT = 3
    private const val WEAK_RATIO = 0.8

    /**
     * Pick a charger for one charge. Choosing applies at once; the suggestion (if any) is
     * marked. "New charger…" asks for a name and tags with it.
     */
    fun showPicker(a: Activity, sessionId: Long, onDone: () -> Unit) {
        val main = Handler(Looper.getMainLooper())
        thread {
            val db = HistoryDb.get(a)
            val s = runCatching { db.session(sessionId) }.getOrNull()
            val list = runCatching { db.chargers() }.getOrDefault(emptyList())
            main.post {
                if (a.isFinishing || a.isDestroyed) return@post
                if (s == null) { onDone(); return@post }
                val labels = list.map { if (it.id == s.suggestedId && s.chargerId == null) "${it.name}  (suggested)" else it.name } +
                    "+ New charger…"
                val checked = list.indexOfFirst { it.id == s.chargerId }
                val d = AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
                    .setTitle("Which charger?")
                    .setSingleChoiceItems(labels.toTypedArray(), checked) { dlg, i ->
                        dlg.dismiss()
                        if (i < list.size) apply(a, sessionId, list[i].id, onDone)
                        else askName(a, "New charger", "", "e.g. Desk 45W brick", onCancel = onDone) { name ->
                            thread {
                                val id = HistoryDb.get(a).addCharger(name)
                                apply(a, sessionId, id, onDone, inThread = true)
                            }
                        }
                    }
                    .setNegativeButton("Cancel") { _, _ -> onDone() }
                    .setOnCancelListener { onDone() }
                if (s.chargerId != null) d.setNeutralButton("Untag") { _, _ -> apply(a, sessionId, null, onDone) }
                d.show()
            }
        }
    }

    private fun apply(a: Activity, sessionId: Long, chargerId: Long?, onDone: () -> Unit, inThread: Boolean = false) {
        val work = {
            HistoryDb.get(a).tag(sessionId, chargerId)
            changed(a)
            Handler(Looper.getMainLooper()).post(onDone)
        }
        if (inThread) work() else thread { work() }
    }

    /** A one-line name prompt. [onName] gets the trimmed, non-empty name. */
    fun askName(a: Activity, title: String, initial: String, hint: String, onCancel: () -> Unit = {}, onName: (String) -> Unit) {
        val pad = (20 * a.resources.displayMetrics.density).toInt()
        val input = EditText(a).apply {
            setText(initial)
            this.hint = hint
            inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_FLAG_CAP_SENTENCES
            setSingleLine()
            setSelection(initial.length)
        }
        val box = FrameLayout(a).apply { setPadding(pad, pad / 2, pad, 0); addView(input) }
        AlertDialog.Builder(a, android.R.style.Theme_DeviceDefault_Light_Dialog_Alert)
            .setTitle(title)
            .setView(box)
            .setPositiveButton("Save") { _, _ ->
                val name = input.text.toString().trim()
                if (name.isNotEmpty()) onName(name) else onCancel()
            }
            .setNegativeButton("Cancel") { _, _ -> onCancel() }
            .setOnCancelListener { onCancel() }
            .show()
        input.requestFocus()
    }
}

object Stats {
    fun median(xs: List<Double>): Double? {
        if (xs.isEmpty()) return null
        val s = xs.sorted()
        return if (s.size % 2 == 1) s[s.size / 2] else (s[s.size / 2 - 1] + s[s.size / 2]) / 2
    }
}

/** The notification's one-tap "✓ <suggested charger>" action. */
class TagReceiver : BroadcastReceiver() {
    companion object {
        fun intent(c: Context, sessionId: Long, chargerId: Long) = Intent(c, TagReceiver::class.java)
            .putExtra("session", sessionId).putExtra("charger", chargerId)
    }

    override fun onReceive(context: Context, intent: Intent) {
        val sid = intent.getLongExtra("session", -1)
        val cid = intent.getLongExtra("charger", -1)
        if (sid < 0 || cid < 0) return
        val pending = goAsync()
        thread {
            try {
                HistoryDb.get(context).tag(sid, cid)
                Chargers.changed(context)
            } finally {
                pending.finish()
            }
        }
    }
}

/** See-through activity that shows the charger picker from the notification's action. */
class TagActivity : Activity() {
    companion object {
        fun intent(c: Context, sessionId: Long) = Intent(c, TagActivity::class.java)
            .putExtra("session", sessionId)
            .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_ACTIVITY_CLEAR_TASK)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        val sid = intent.getLongExtra("session", -1)
        if (sid < 0) { finish(); return }
        Chargers.showPicker(this, sid) { finish() }
    }
}
