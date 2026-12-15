package app.aerion.data

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper

/**
 * Lightweight, zero-codegen SQLite database for Aerion.
 * Keeps incremental builds fast while storing all rides, 1s HR samples, sleep, and check-ins locally.
 */
class AerionDatabase(context: Context) : SQLiteOpenHelper(context, DB_NAME, null, DB_VERSION) {

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE cycling_sessions (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                started_at_ms INTEGER NOT NULL,
                ended_at_ms INTEGER NOT NULL,
                duration_seconds INTEGER NOT NULL,
                target_low INTEGER NOT NULL,
                target_high INTEGER NOT NULL,
                time_below_seconds INTEGER NOT NULL,
                time_in_target_seconds INTEGER NOT NULL,
                time_above_seconds INTEGER NOT NULL,
                avg_hr INTEGER NOT NULL,
                min_hr INTEGER NOT NULL,
                max_hr INTEGER NOT NULL,
                hrr_60s INTEGER,
                cardiac_drift REAL,
                trimp REAL NOT NULL,
                rpe INTEGER,
                talk_test TEXT,
                notes TEXT NOT NULL DEFAULT '',
                resistance_label TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE hr_samples (
                id INTEGER PRIMARY KEY AUTOINCREMENT,
                session_id INTEGER NOT NULL,
                timestamp_ms INTEGER NOT NULL,
                bpm INTEGER NOT NULL,
                steps INTEGER NOT NULL DEFAULT 0,
                FOREIGN KEY(session_id) REFERENCES cycling_sessions(id) ON DELETE CASCADE
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX idx_hr_samples_session ON hr_samples(session_id)")
        db.execSQL(
            """
            CREATE TABLE daily_checkins (
                date_iso TEXT PRIMARY KEY,
                rested_score INTEGER NOT NULL,
                energy_score INTEGER NOT NULL,
                fatigue_note TEXT NOT NULL DEFAULT ''
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE sleep_entries (
                date_iso TEXT PRIMARY KEY,
                start_ms INTEGER NOT NULL,
                end_ms INTEGER NOT NULL,
                duration_minutes INTEGER NOT NULL,
                time_in_bed_minutes INTEGER NOT NULL,
                avg_sleeping_hr INTEGER,
                wake_ups INTEGER NOT NULL DEFAULT 0
            )
            """.trimIndent()
        )
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        // Schema version 1 baseline
    }

    fun saveSession(session: CyclingSession): Long {
        val db = writableDatabase
        db.beginTransaction()
        return try {
            val values = ContentValues().apply {
                put("started_at_ms", session.startedAtMs)
                put("ended_at_ms", session.endedAtMs)
                put("duration_seconds", session.durationSeconds)
                put("target_low", session.targetLow)
                put("target_high", session.targetHigh)
                put("time_below_seconds", session.timeBelowSeconds)
                put("time_in_target_seconds", session.timeInTargetSeconds)
                put("time_above_seconds", session.timeAboveSeconds)
                put("avg_hr", session.avgHr)
                put("min_hr", session.minHr)
                put("max_hr", session.maxHr)
                if (session.hrr60s != null) put("hrr_60s", session.hrr60s) else putNull("hrr_60s")
                if (session.cardiacDriftPercent != null) put("cardiac_drift", session.cardiacDriftPercent) else putNull("cardiac_drift")
                put("trimp", session.trimp)
                if (session.rpe != null) put("rpe", session.rpe) else putNull("rpe")
                if (session.talkTest != null) put("talk_test", session.talkTest) else putNull("talk_test")
                put("notes", session.notes)
                if (session.resistanceLabel != null) put("resistance_label", session.resistanceLabel) else putNull("resistance_label")
            }
            val sessionId = db.insertOrThrow("cycling_sessions", null, values)
            for (sample in session.samples) {
                val sv = ContentValues().apply {
                    put("session_id", sessionId)
                    put("timestamp_ms", sample.timestampMs)
                    put("bpm", sample.bpm)
                    put("steps", sample.steps)
                }
                db.insert("hr_samples", null, sv)
            }
            db.setTransactionSuccessful()
            sessionId
        } finally {
            db.endTransaction()
        }
    }

    fun getAllSessions(): List<CyclingSession> {
        val db = readableDatabase
        val result = mutableListOf<CyclingSession>()
        db.rawQuery(
            "SELECT * FROM cycling_sessions ORDER BY started_at_ms DESC",
            null
        ).use { c ->
            while (c.moveToNext()) {
                val id = c.getLong(c.getColumnIndexOrThrow("id"))
                result.add(
                    CyclingSession(
                        id = id,
                        startedAtMs = c.getLong(c.getColumnIndexOrThrow("started_at_ms")),
                        endedAtMs = c.getLong(c.getColumnIndexOrThrow("ended_at_ms")),
                        durationSeconds = c.getInt(c.getColumnIndexOrThrow("duration_seconds")),
                        targetLow = c.getInt(c.getColumnIndexOrThrow("target_low")),
                        targetHigh = c.getInt(c.getColumnIndexOrThrow("target_high")),
                        timeBelowSeconds = c.getInt(c.getColumnIndexOrThrow("time_below_seconds")),
                        timeInTargetSeconds = c.getInt(c.getColumnIndexOrThrow("time_in_target_seconds")),
                        timeAboveSeconds = c.getInt(c.getColumnIndexOrThrow("time_above_seconds")),
                        avgHr = c.getInt(c.getColumnIndexOrThrow("avg_hr")),
                        minHr = c.getInt(c.getColumnIndexOrThrow("min_hr")),
                        maxHr = c.getInt(c.getColumnIndexOrThrow("max_hr")),
                        hrr60s = c.getColumnIndexOrThrow("hrr_60s").let { if (c.isNull(it)) null else c.getInt(it) },
                        cardiacDriftPercent = c.getColumnIndexOrThrow("cardiac_drift").let { if (c.isNull(it)) null else c.getFloat(it) },
                        trimp = c.getFloat(c.getColumnIndexOrThrow("trimp")),
                        rpe = c.getColumnIndexOrThrow("rpe").let { if (c.isNull(it)) null else c.getInt(it) },
                        talkTest = c.getColumnIndexOrThrow("talk_test").let { if (c.isNull(it)) null else c.getString(it) },
                        notes = c.getString(c.getColumnIndexOrThrow("notes")) ?: "",
                        resistanceLabel = c.getColumnIndexOrThrow("resistance_label").let { if (c.isNull(it)) null else c.getString(it) }
                    )
                )
            }
        }
        return result
    }

    fun getSamplesForSession(sessionId: Long): List<HrSample> {
        val db = readableDatabase
        val samples = mutableListOf<HrSample>()
        db.rawQuery(
            "SELECT timestamp_ms, bpm, steps FROM hr_samples WHERE session_id = ? ORDER BY timestamp_ms ASC",
            arrayOf(sessionId.toString())
        ).use { c ->
            while (c.moveToNext()) {
                samples.add(
                    HrSample(
                        timestampMs = c.getLong(0),
                        bpm = c.getInt(1),
                        steps = c.getInt(2)
                    )
                )
            }
        }
        return samples
    }

    fun updateSessionNotes(sessionId: Long, rpe: Int?, talkTest: String?, notes: String) {
        val values = ContentValues().apply {
            if (rpe != null) put("rpe", rpe) else putNull("rpe")
            if (talkTest != null) put("talk_test", talkTest) else putNull("talk_test")
            put("notes", notes)
        }
        writableDatabase.update("cycling_sessions", values, "id = ?", arrayOf(sessionId.toString()))
    }

    fun updateSessionHrr(sessionId: Long, hrr60s: Int) {
        val values = ContentValues().apply {
            put("hrr_60s", hrr60s)
        }
        writableDatabase.update("cycling_sessions", values, "id = ?", arrayOf(sessionId.toString()))
    }

    fun saveSleepEntry(entry: SleepEntry) {
        val values = ContentValues().apply {
            put("date_iso", entry.dateIso)
            put("start_ms", entry.startMs)
            put("end_ms", entry.endMs)
            put("duration_minutes", entry.durationMinutes)
            put("time_in_bed_minutes", entry.timeInBedMinutes)
            if (entry.avgSleepingHr != null) put("avg_sleeping_hr", entry.avgSleepingHr) else putNull("avg_sleeping_hr")
            put("wake_ups", entry.wakeUps)
        }
        writableDatabase.insertWithOnConflict("sleep_entries", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getRecentSleepEntries(limit: Int = 14): List<SleepEntry> {
        val result = mutableListOf<SleepEntry>()
        readableDatabase.rawQuery(
            "SELECT date_iso, start_ms, end_ms, duration_minutes, time_in_bed_minutes, avg_sleeping_hr, wake_ups FROM sleep_entries ORDER BY date_iso DESC LIMIT ?",
            arrayOf(limit.toString())
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    SleepEntry(
                        dateIso = c.getString(0),
                        startMs = c.getLong(1),
                        endMs = c.getLong(2),
                        durationMinutes = c.getInt(3),
                        timeInBedMinutes = c.getInt(4),
                        avgSleepingHr = if (c.isNull(5)) null else c.getInt(5),
                        wakeUps = c.getInt(6)
                    )
                )
            }
        }
        return result
    }

    fun deleteSession(sessionId: Long) {
        writableDatabase.delete("cycling_sessions", "id = ?", arrayOf(sessionId.toString()))
    }

    fun saveCheckIn(entry: DailyCheckIn) {
        val values = ContentValues().apply {
            put("date_iso", entry.dateIso)
            put("rested_score", entry.restedScore)
            put("energy_score", entry.energyScore)
            put("fatigue_note", entry.fatigueNote)
        }
        writableDatabase.insertWithOnConflict("daily_checkins", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getCheckIn(dateIso: String): DailyCheckIn? {
        readableDatabase.rawQuery(
            "SELECT date_iso, rested_score, energy_score, fatigue_note FROM daily_checkins WHERE date_iso = ?",
            arrayOf(dateIso)
        ).use { c ->
            return if (c.moveToFirst()) {
                DailyCheckIn(
                    dateIso = c.getString(0),
                    restedScore = c.getInt(1),
                    energyScore = c.getInt(2),
                    fatigueNote = c.getString(3) ?: ""
                )
            } else null
        }
    }

    companion object {
        private const val DB_NAME = "aerion.db"
        private const val DB_VERSION = 1
    }
}
