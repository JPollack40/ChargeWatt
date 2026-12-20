package com.serena.chargewatt

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Charging history, kept small on purpose:
 *  - sessions:    one row per charge, kept forever (<100 bytes each).
 *  - level_stats: one row per battery % per charge (average/peak watts, temperature, when
 *                 that % was first reached), kept forever (~3 KB per charge).
 *  - samples:     one reading every 10 s, kept for [SAMPLE_DAYS] days (~18 KB per hour).
 */
class HistoryDb private constructor(c: Context) :
    SQLiteOpenHelper(c.applicationContext, "history.db", null, 1) {

    companion object {
        const val SAMPLE_DAYS = 30
        @Volatile private var inst: HistoryDb? = null
        fun get(c: Context): HistoryDb =
            inst ?: synchronized(this) { inst ?: HistoryDb(c).also { inst = it } }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """CREATE TABLE sessions(
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                start_t INTEGER NOT NULL, end_t INTEGER NOT NULL,
                start_level INTEGER NOT NULL, end_level INTEGER NOT NULL,
                plugged INTEGER NOT NULL,
                n INTEGER NOT NULL DEFAULT 0, sum_w REAL NOT NULL DEFAULT 0,
                peak_w REAL NOT NULL DEFAULT 0, energy_wh REAL NOT NULL DEFAULT 0,
                max_temp REAL NOT NULL DEFAULT 0)"""
        )
        db.execSQL(
            """CREATE TABLE level_stats(
                session_id INTEGER NOT NULL, level INTEGER NOT NULL,
                n INTEGER NOT NULL DEFAULT 0, sum_w REAL NOT NULL DEFAULT 0,
                peak_w REAL NOT NULL DEFAULT 0, sum_temp REAL NOT NULL DEFAULT 0,
                first_t INTEGER NOT NULL,
                PRIMARY KEY(session_id, level))"""
        )
        db.execSQL(
            """CREATE TABLE samples(
                session_id INTEGER NOT NULL, t INTEGER NOT NULL, level INTEGER NOT NULL,
                watts REAL NOT NULL, volts REAL NOT NULL, amps REAL NOT NULL, temp REAL NOT NULL)"""
        )
        db.execSQL("CREATE INDEX samples_t ON samples(t)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {}

    // ---- Writing (called from the recorder's background thread) ----

    /** A session that ended less than [gapMs] ago on the same charger, so a brief unplug
     *  or a monitor restart continues the same charge instead of starting a new one. */
    fun resumable(now: Long, plugged: Int, gapMs: Long): Long? =
        readableDatabase.rawQuery(
            "SELECT id FROM sessions WHERE plugged=? AND end_t>=? ORDER BY end_t DESC LIMIT 1",
            arrayOf(plugged.toString(), (now - gapMs).toString())
        ).use { if (it.moveToFirst()) it.getLong(0) else null }

    fun startSession(now: Long, level: Int, plugged: Int): Long =
        writableDatabase.insert("sessions", null, ContentValues().apply {
            put("start_t", now); put("end_t", now)
            put("start_level", level); put("end_level", level)
            put("plugged", plugged)
        })

    fun record(id: Long, now: Long, level: Int, w: Double, energyWh: Double, temp: Double) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.execSQL(
                """UPDATE sessions SET end_t=?, end_level=?, n=n+1, sum_w=sum_w+?,
                   peak_w=MAX(peak_w, ?), energy_wh=energy_wh+?, max_temp=MAX(max_temp, ?)
                   WHERE id=?""",
                arrayOf<Any>(now, level, w, w, energyWh, temp, id)
            )
            db.insertWithOnConflict("level_stats", null, ContentValues().apply {
                put("session_id", id); put("level", level); put("first_t", now)
            }, SQLiteDatabase.CONFLICT_IGNORE)
            db.execSQL(
                """UPDATE level_stats SET n=n+1, sum_w=sum_w+?, peak_w=MAX(peak_w, ?),
                   sum_temp=sum_temp+? WHERE session_id=? AND level=?""",
                arrayOf<Any>(w, w, temp, id, level)
            )
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun addSample(id: Long, now: Long, r: Reading, w: Double) {
        writableDatabase.insert("samples", null, ContentValues().apply {
            put("session_id", id); put("t", now); put("level", r.level)
            put("watts", w); put("volts", r.volts); put("amps", r.amps ?: 0.0); put("temp", r.tempC)
        })
    }

    fun pruneSamples(now: Long) {
        writableDatabase.delete("samples", "t<?", arrayOf((now - SAMPLE_DAYS * 86_400_000L).toString()))
    }

    /** Drops sessions too short to say anything (a few seconds of a plug wiggle). */
    fun dropTiny(minSamples: Int) {
        val db = writableDatabase
        val ids = db.rawQuery(
            "SELECT id FROM sessions WHERE n<? AND end_t<?",
            arrayOf(minSamples.toString(), (System.currentTimeMillis() - 120_000).toString())
        ).use { c -> buildList { while (c.moveToNext()) add(c.getLong(0)) } }
        for (id in ids) {
            db.delete("level_stats", "session_id=?", arrayOf(id.toString()))
            db.delete("samples", "session_id=?", arrayOf(id.toString()))
            db.delete("sessions", "id=?", arrayOf(id.toString()))
        }
    }

    // ---- Reading (history screen) ----

    data class Session(
        val id: Long, val start: Long, val end: Long, val startLevel: Int, val endLevel: Int,
        val plugged: Int, val avgW: Double, val peakW: Double, val energyWh: Double, val maxTemp: Double,
    )

    data class LevelPoint(val level: Int, val avgW: Double, val peakW: Double, val avgTemp: Double, val firstT: Long)

    data class Sample(val t: Long, val level: Int, val watts: Double, val temp: Double)

    fun sessions(limit: Int): List<Session> =
        readableDatabase.rawQuery(
            """SELECT id, start_t, end_t, start_level, end_level, plugged, sum_w/n, peak_w,
               energy_wh, max_temp FROM sessions WHERE n>0 ORDER BY start_t DESC LIMIT ?""",
            arrayOf(limit.toString())
        ).use { c ->
            buildList {
                while (c.moveToNext()) add(Session(
                    c.getLong(0), c.getLong(1), c.getLong(2), c.getInt(3), c.getInt(4), c.getInt(5),
                    c.getDouble(6), c.getDouble(7), c.getDouble(8), c.getDouble(9),
                ))
            }
        }

    /** Per-% points for one charge, in level order. */
    fun levels(sessionId: Long): List<LevelPoint> =
        readableDatabase.rawQuery(
            """SELECT level, sum_w/n, peak_w, sum_temp/n, first_t FROM level_stats
               WHERE session_id=? AND n>0 ORDER BY level""",
            arrayOf(sessionId.toString())
        ).use { c -> buildList { while (c.moveToNext()) add(LevelPoint(c.getInt(0), c.getDouble(1), c.getDouble(2), c.getDouble(3), c.getLong(4))) } }

    /** Average watts at each % across all charges since [since] (each charge weighted equally). */
    fun levelAverages(since: Long): List<LevelPoint> =
        readableDatabase.rawQuery(
            """SELECT l.level, AVG(l.sum_w/l.n), MAX(l.peak_w), AVG(l.sum_temp/l.n), 0
               FROM level_stats l JOIN sessions s ON s.id=l.session_id
               WHERE s.start_t>=? AND l.n>0 GROUP BY l.level ORDER BY l.level""",
            arrayOf(since.toString())
        ).use { c -> buildList { while (c.moveToNext()) add(LevelPoint(c.getInt(0), c.getDouble(1), c.getDouble(2), c.getDouble(3), 0)) } }

    fun samples(since: Long): List<Sample> =
        readableDatabase.rawQuery(
            "SELECT t, level, watts, temp FROM samples WHERE t>=? ORDER BY t",
            arrayOf(since.toString())
        ).use { c -> buildList { while (c.moveToNext()) add(Sample(c.getLong(0), c.getInt(1), c.getDouble(2), c.getDouble(3))) } }
}
