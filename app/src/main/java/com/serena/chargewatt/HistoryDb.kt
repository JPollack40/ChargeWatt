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
    SQLiteOpenHelper(c.applicationContext, "history.db", null, VERSION) {

    private val assets = c.applicationContext.assets

    companion object {
        /** 1: 1.0. 2: chargers (assets/migrations/2.sql). */
        const val VERSION = 2
        const val SAMPLE_DAYS = 30
        /** "Early peak" window: what the charger negotiated, before any taper. */
        const val EARLY_MS = 180_000L
        /** Below this battery % the speed reflects the charger; above it, the battery tapers. */
        const val LOW_LEVEL = 50
        /** Readings below 50% (2 s each) a charge needs before its below-50% average counts. */
        const val MIN_LOW_N = 30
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
        // A new install builds version 1 and then runs the same migrations as an upgrade, so
        // both paths end with the same schema.
        onUpgrade(db, 1, VERSION)
    }

    /**
     * Each step is a SQL file in assets/migrations, also run by the migration test against a
     * copy of the phone's database. SQLiteOpenHelper wraps this in a transaction: if any
     * statement fails, nothing changes and the old version stays.
     */
    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        for (v in (oldVersion + 1)..newVersion) {
            val sql = assets.open("migrations/$v.sql").bufferedReader().use { it.readText() }
            sql.lines().filterNot { it.trimStart().startsWith("--") }.joinToString("\n")
                .split(';').map { it.trim() }.filter { it.isNotEmpty() }
                .forEach { db.execSQL(it) }
        }
    }

    /** Never go back a version: an older app would misread the newer schema. */
    override fun onDowngrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        throw IllegalStateException("history.db is version $oldVersion; this app knows up to $newVersion")
    }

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
                   peak_w=MAX(peak_w, ?), energy_wh=energy_wh+?, max_temp=MAX(max_temp, ?),
                   low_n=low_n+?, low_sum_w=low_sum_w+?,
                   early_peak_w=CASE WHEN ?-start_t<=? THEN MAX(early_peak_w, ?) ELSE early_peak_w END
                   WHERE id=?""",
                arrayOf<Any>(now, level, w, w, energyWh, temp,
                    if (level < LOW_LEVEL) 1 else 0, if (level < LOW_LEVEL) w else 0.0,
                    now, EARLY_MS, w, id)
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
        val earlyPeakW: Double,
        /** Average watts while below 50%, or null when the charge spent too little time there. */
        val lowAvgW: Double?,
        val chargerId: Long?, val chargerName: String?,
        val suggestedId: Long?, val suggestedName: String?,
    )

    data class LevelPoint(val level: Int, val avgW: Double, val peakW: Double, val avgTemp: Double, val firstT: Long)

    data class Sample(val t: Long, val level: Int, val watts: Double, val temp: Double)

    private val sessionCols =
        """SELECT s.id, s.start_t, s.end_t, s.start_level, s.end_level, s.plugged, s.sum_w/s.n, s.peak_w,
           s.energy_wh, s.max_temp, s.early_peak_w,
           CASE WHEN s.low_n>=$MIN_LOW_N THEN s.low_sum_w/s.low_n END,
           s.charger_id, c.name, s.suggested_id, g.name
           FROM sessions s LEFT JOIN chargers c ON c.id=s.charger_id LEFT JOIN chargers g ON g.id=s.suggested_id"""

    private fun readSessions(where: String, args: Array<String>): List<Session> =
        readableDatabase.rawQuery("$sessionCols $where", args).use { c ->
            buildList {
                while (c.moveToNext()) add(Session(
                    c.getLong(0), c.getLong(1), c.getLong(2), c.getInt(3), c.getInt(4), c.getInt(5),
                    c.getDouble(6), c.getDouble(7), c.getDouble(8), c.getDouble(9), c.getDouble(10),
                    if (c.isNull(11)) null else c.getDouble(11),
                    if (c.isNull(12)) null else c.getLong(12), c.getString(13),
                    if (c.isNull(14)) null else c.getLong(14), c.getString(15),
                ))
            }
        }

    fun sessions(limit: Int): List<Session> =
        readSessions("WHERE s.n>0 ORDER BY s.start_t DESC LIMIT ?", arrayOf(limit.toString()))

    fun session(id: Long): Session? = readSessions("WHERE s.id=?", arrayOf(id.toString())).firstOrNull()

    /** Every charge tagged with [chargerId], newest first. */
    fun sessionsFor(chargerId: Long): List<Session> =
        readSessions("WHERE s.n>0 AND s.charger_id=? ORDER BY s.start_t DESC", arrayOf(chargerId.toString()))

    // ---- Chargers (named by you: Android can't tell one charger from another) ----

    data class Charger(val id: Long, val name: String)

    fun chargers(): List<Charger> =
        readableDatabase.rawQuery("SELECT id, name FROM chargers ORDER BY name COLLATE NOCASE", null).use { c ->
            buildList { while (c.moveToNext()) add(Charger(c.getLong(0), c.getString(1))) }
        }

    fun addCharger(name: String): Long = writableDatabase.insert("chargers", null, ContentValues().apply {
        put("name", name.trim()); put("created_t", System.currentTimeMillis())
    })

    fun renameCharger(id: Long, name: String) {
        writableDatabase.update("chargers", ContentValues().apply { put("name", name.trim()) }, "id=?", arrayOf(id.toString()))
    }

    /** Deletes the name only: its charges stay in the history, untagged. */
    fun deleteCharger(id: Long) = inTransaction { db ->
        db.execSQL("UPDATE sessions SET charger_id=NULL WHERE charger_id=?", arrayOf<Any>(id))
        db.execSQL("UPDATE sessions SET suggested_id=NULL WHERE suggested_id=?", arrayOf<Any>(id))
        db.delete("chargers", "id=?", arrayOf(id.toString()))
    }

    /** Moves every charge of [from] to [into], then deletes [from]. */
    fun mergeCharger(from: Long, into: Long) {
        if (from == into) return
        inTransaction { db ->
            db.execSQL("UPDATE sessions SET charger_id=? WHERE charger_id=?", arrayOf<Any>(into, from))
            db.execSQL("UPDATE sessions SET suggested_id=? WHERE suggested_id=?", arrayOf<Any>(into, from))
            db.delete("chargers", "id=?", arrayOf(from.toString()))
        }
    }

    /** Tags (or, with null, untags) one charge. */
    fun tag(sessionId: Long, chargerId: Long?) {
        writableDatabase.update("sessions", ContentValues().apply {
            if (chargerId == null) putNull("charger_id") else put("charger_id", chargerId)
        }, "id=?", arrayOf(sessionId.toString()))
    }

    fun setSuggested(sessionId: Long, chargerId: Long?) {
        writableDatabase.update("sessions", ContentValues().apply {
            if (chargerId == null) putNull("suggested_id") else put("suggested_id", chargerId)
        }, "id=?", arrayOf(sessionId.toString()))
    }

    /**
     * The charger whose past charges best match a new one: same source (wall / USB / wireless),
     * then the closest typical early peak. Null when no charger has been used on this source.
     * Only ever shown as a suggestion; you confirm it.
     */
    fun suggest(plugged: Int, earlyPeakW: Double, excludeSession: Long): Long? {
        data class Row(val charger: Long, val peak: Double, val t: Long)
        val rows = readableDatabase.rawQuery(
            """SELECT s.charger_id, s.early_peak_w, s.start_t FROM sessions s JOIN chargers c ON c.id=s.charger_id
               WHERE s.plugged=? AND s.id<>? AND s.n>0""",
            arrayOf(plugged.toString(), excludeSession.toString())
        ).use { c -> buildList { while (c.moveToNext()) add(Row(c.getLong(0), c.getDouble(1), c.getLong(2))) } }
        if (rows.isEmpty()) return null
        return rows.groupBy { it.charger }.minWith(
            compareBy<Map.Entry<Long, List<Row>>> { (_, rs) ->
                val typical = Stats.median(rs.map { it.peak }.filter { it > 0 })
                if (typical == null || earlyPeakW <= 0) Double.MAX_VALUE
                else kotlin.math.abs(kotlin.math.ln(earlyPeakW / typical))
            }.thenByDescending { (_, rs) -> rs.maxOf { it.t } }
        ).key
    }

    private inline fun inTransaction(block: (SQLiteDatabase) -> Unit) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            block(db)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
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
