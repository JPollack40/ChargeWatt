package com.serena.chargewatt

import android.content.Context
import android.util.Log
import java.util.concurrent.Executors

/**
 * Turns the monitor's 2-second readings into charging history. All database work runs on
 * one background thread, and any failure is logged and ignored, so recording can never
 * break the live notification.
 */
class Recorder(c: Context) {
    companion object {
        private const val TAG = "ChargeWatt"
        private const val SAMPLE_MS = 10_000L
        private const val RESUME_GAP_MS = 90_000L // unplug/replug within this = same charge
        private const val MAX_DT_MS = 10_000L     // don't count energy across long gaps
        private const val MIN_SAMPLES = 15        // ~30 s; shorter charges are dropped
    }

    private val db = HistoryDb.get(c)
    private val io = Executors.newSingleThreadExecutor()

    private var sessionId: Long? = null
    private var lastTick = 0L
    private var lastSample = 0L

    /** One charging reading. [w] is the ~10 s smoothed wattage the notification shows. */
    fun charging(r: Reading, w: Double) {
        val now = System.currentTimeMillis()
        io.execute {
            runCatching {
                val id = sessionId ?: openSession(now, r).also { sessionId = it }
                val dt = if (lastTick == 0L) 0L else (now - lastTick).coerceAtMost(MAX_DT_MS)
                lastTick = now
                db.record(id, now, r.level, w, w * dt / 3_600_000.0, r.tempC)
                if (now - lastSample >= SAMPLE_MS) {
                    db.addSample(id, now, r, w)
                    lastSample = now
                }
            }.onFailure { Log.w(TAG, "history: record failed", it) }
        }
    }

    fun notCharging() {
        io.execute {
            if (sessionId != null) Log.i(TAG, "history: charge $sessionId ended")
            sessionId = null
            lastTick = 0L
        }
    }

    fun close() = io.shutdown()

    private fun openSession(now: Long, r: Reading): Long {
        db.dropTiny(MIN_SAMPLES)
        db.pruneSamples(now)
        val resumed = db.resumable(now, r.plugged, RESUME_GAP_MS)
        val id = resumed ?: db.startSession(now, r.level, r.plugged)
        Log.i(TAG, "history: ${if (resumed != null) "resumed" else "started"} charge $id at ${r.level}%")
        return id
    }
}
