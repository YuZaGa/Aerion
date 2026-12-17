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
        createHealthTables(db)
    }

    private fun createHealthTables(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS daily_health (
                date_iso TEXT PRIMARY KEY,
                timestamp_ms INTEGER NOT NULL,
                steps INTEGER,
                active_calories INTEGER,
                total_calories INTEGER,
                distance_meters INTEGER,
                resting_hr INTEGER,
                min_hr INTEGER,
                max_hr INTEGER,
                avg_hr INTEGER,
                stress_avg INTEGER,
                stress_max INTEGER,
                stress_min INTEGER,
                spo2_avg INTEGER,
                spo2_min INTEGER,
                spo2_max INTEGER,
                active_minutes INTEGER,
                hr_max_ts_ms INTEGER,
                hr_min_ts_ms INTEGER,
                spo2_max_ts_ms INTEGER,
                spo2_min_ts_ms INTEGER,
                standing_hours_bitmap INTEGER,
                recovery_hours INTEGER,
                training_load_day INTEGER,
                training_load_week INTEGER,
                training_load_level INTEGER,
                vitality_current INTEGER,
                vitality_light INTEGER,
                vitality_moderate INTEGER,
                vitality_high INTEGER,
                live_calories INTEGER,
                live_standing_hours INTEGER,
                updated_at_ms INTEGER NOT NULL,
                source TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS health_samples (
                timestamp_ms INTEGER PRIMARY KEY,
                steps INTEGER,
                active_calories INTEGER,
                distance_cm INTEGER,
                heart_rate INTEGER,
                stress INTEGER,
                spo2 INTEGER,
                energy INTEGER
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_health_samples_ts ON health_samples(timestamp_ms)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS manual_samples (
                timestamp_ms INTEGER NOT NULL,
                type INTEGER NOT NULL,
                value INTEGER NOT NULL,
                PRIMARY KEY (timestamp_ms, type)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_manual_samples_ts ON manual_samples(timestamp_ms)")
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS sleep_sessions (
                start_ms INTEGER PRIMARY KEY,
                end_ms INTEGER NOT NULL,
                date_iso TEXT NOT NULL,
                total_minutes INTEGER NOT NULL,
                deep_minutes INTEGER,
                light_minutes INTEGER,
                rem_minutes INTEGER,
                awake_minutes INTEGER,
                in_bed_minutes INTEGER,
                avg_sleeping_hr INTEGER,
                min_sleeping_hr INTEGER,
                max_sleeping_hr INTEGER,
                spo2_avg INTEGER,
                spo2_min INTEGER,
                spo2_max INTEGER,
                avg_respiratory_rate INTEGER,
                hrv_rmssd_ms REAL,
                snore_avg REAL,
                sleep_quality INTEGER,
                wake_ups INTEGER,
                model_version TEXT
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS sleep_stages (
                timestamp_ms INTEGER NOT NULL,
                session_start_ms INTEGER NOT NULL,
                stage INTEGER NOT NULL,
                PRIMARY KEY(timestamp_ms, session_start_ms)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_sleep_stages_session ON sleep_stages(session_start_ms)")
        createWatchWorkoutsTable(db)
    }

    private fun createWatchWorkoutsTable(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS watch_workouts (
                start_ms INTEGER PRIMARY KEY,
                end_ms INTEGER NOT NULL,
                subtype_code INTEGER NOT NULL DEFAULT 0,
                version INTEGER NOT NULL DEFAULT 0,
                activity_name TEXT NOT NULL DEFAULT 'Workout',
                active_seconds INTEGER,
                calories INTEGER,
                avg_hr INTEGER,
                max_hr INTEGER,
                min_hr INTEGER,
                distance_meters INTEGER,
                steps INTEGER,
                training_effect REAL,
                gps_json TEXT,
                detail_samples_json TEXT,
                raw_file TEXT
            )
            """.trimIndent()
        )
    }

    private fun addColumnIfMissing(db: SQLiteDatabase, table: String, column: String, type: String) {
        var exists = false
        db.rawQuery("PRAGMA table_info($table)", null).use { c ->
            val nameIdx = c.getColumnIndex("name")
            while (c.moveToNext()) {
                if (nameIdx >= 0 && c.getString(nameIdx) == column) {
                    exists = true
                    break
                }
            }
        }
        if (!exists) {
            runCatching { db.execSQL("ALTER TABLE $table ADD COLUMN $column $type") }
        }
    }

    override fun onConfigure(db: SQLiteDatabase) {
        super.onConfigure(db)
        db.setForeignKeyConstraintsEnabled(true)
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        if (oldVersion < 2) createHealthTables(db)
        if (oldVersion < 3) {
            listOf(
                "hr_max_ts_ms INTEGER",
                "hr_min_ts_ms INTEGER",
                "spo2_max_ts_ms INTEGER",
                "spo2_min_ts_ms INTEGER",
                "standing_hours_bitmap INTEGER",
                "recovery_hours INTEGER",
                "training_load_day INTEGER",
                "training_load_week INTEGER",
                "training_load_level INTEGER",
                "vitality_current INTEGER",
                "vitality_light INTEGER",
                "vitality_moderate INTEGER",
                "vitality_high INTEGER",
                "live_calories INTEGER",
                "live_standing_hours INTEGER"
            ).forEach { spec ->
                val col = spec.substringBefore(' ')
                val type = spec.substringAfter(' ')
                addColumnIfMissing(db, "daily_health", col, type)
            }
            listOf(
                "min_sleeping_hr INTEGER",
                "max_sleeping_hr INTEGER",
                "spo2_avg INTEGER",
                "spo2_min INTEGER",
                "spo2_max INTEGER",
                "avg_respiratory_rate INTEGER",
                "hrv_rmssd_ms REAL",
                "snore_avg REAL",
                "sleep_quality INTEGER"
            ).forEach { spec ->
                val col = spec.substringBefore(' ')
                val type = spec.substringAfter(' ')
                addColumnIfMissing(db, "sleep_sessions", col, type)
            }
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS sleep_stages (
                    timestamp_ms INTEGER NOT NULL,
                    session_start_ms INTEGER NOT NULL,
                    stage INTEGER NOT NULL,
                    PRIMARY KEY(timestamp_ms, session_start_ms)
                )
                """.trimIndent()
            )
            db.execSQL("CREATE INDEX IF NOT EXISTS idx_sleep_stages_session ON sleep_stages(session_start_ms)")
        }
        if (oldVersion < 4) {
            createWatchWorkoutsTable(db)
        }
        if (oldVersion < 5) {
            addColumnIfMissing(db, "watch_workouts", "detail_samples_json", "TEXT")
        }
        if (oldVersion < 6) {
            addColumnIfMissing(db, "sleep_sessions", "model_version", "TEXT")
        }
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

    /**
     * Older builds saved every timed second as "below target" (0 target/above).
     * Reconstruct the zone breakdown and TRIMP from stored 1 Hz samples once,
     * so historical rides/Trends/weekly summaries become meaningful.
     * Manual workouts without samples are left untouched.
     */
    fun backfillLegacyZoneTimes(): Int {
        data class Candidate(
            val id: Long,
            val low: Int,
            val high: Int,
            val durationSeconds: Int,
            val driftMissing: Boolean
        )

        val candidates = mutableListOf<Candidate>()
        readableDatabase.rawQuery(
            """
            SELECT id, target_low, target_high, duration_seconds, cardiac_drift
            FROM cycling_sessions
            WHERE duration_seconds > 0
              AND (time_below_seconds + time_in_target_seconds + time_above_seconds) = 0
            """.trimIndent(),
            null
        ).use { c ->
            while (c.moveToNext()) {
                candidates.add(
                    Candidate(
                        id = c.getLong(0),
                        low = c.getInt(1),
                        high = c.getInt(2),
                        durationSeconds = c.getInt(3),
                        driftMissing = c.isNull(4)
                    )
                )
            }
        }

        var updatedRows = 0
        for (candidate in candidates) {
            val samples = getSamplesForSession(candidate.id)
            if (samples.isEmpty()) continue
            val raw = RideAnalytics.computeZoneTotals(samples, candidate.low, candidate.high)
            if (raw.totalSeconds <= 0) continue

            // Legacy sessions may have missed packets, so scale the sampled zone
            // proportions back over the recorded ride duration.
            val targetDuration = candidate.durationSeconds.coerceAtLeast(1)
            val below = Math.round(raw.belowSeconds.toDouble() * targetDuration / raw.totalSeconds).toInt()
            val inTarget = Math.round(raw.inTargetSeconds.toDouble() * targetDuration / raw.totalSeconds).toInt()
            val above = (targetDuration - below - inTarget).coerceAtLeast(0)

            val values = ContentValues().apply {
                put("time_below_seconds", below)
                put("time_in_target_seconds", inTarget)
                put("time_above_seconds", above)
                put(
                    "trimp",
                    RideAnalytics.computeEstimatedTrimp(below, inTarget, above)
                )
                if (candidate.driftMissing && samples.size >= 10) {
                    val drift = RideAnalytics.computeCardiacDriftPercent(samples.map { it.bpm })
                    if (drift != null) put("cardiac_drift", drift)
                }
            }
            updatedRows += writableDatabase.update(
                "cycling_sessions",
                values,
                "id = ?",
                arrayOf(candidate.id.toString())
            )
        }
        return updatedRows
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

    // ---- Synced health data (daily activity, 1-min samples, spot checks, sleep) ----

    fun upsertDailyHealth(incoming: DailyHealth) {
        val db = writableDatabase
        db.beginTransaction()
        try {
            val existing = getDailyHealth(incoming.dateIso)
            val merged = DailyHealth(
                dateIso = incoming.dateIso,
                timestampMs = incoming.timestampMs,
                steps = incoming.steps ?: existing?.steps,
                activeCalories = incoming.activeCalories ?: existing?.activeCalories,
                totalCalories = incoming.totalCalories ?: existing?.totalCalories,
                distanceMeters = incoming.distanceMeters ?: existing?.distanceMeters,
                restingHr = incoming.restingHr ?: existing?.restingHr,
                minHr = incoming.minHr ?: existing?.minHr,
                maxHr = incoming.maxHr ?: existing?.maxHr,
                avgHr = incoming.avgHr ?: existing?.avgHr,
                stressAvg = incoming.stressAvg ?: existing?.stressAvg,
                stressMax = incoming.stressMax ?: existing?.stressMax,
                stressMin = incoming.stressMin ?: existing?.stressMin,
                spo2Avg = incoming.spo2Avg ?: existing?.spo2Avg,
                spo2Min = incoming.spo2Min ?: existing?.spo2Min,
                spo2Max = incoming.spo2Max ?: existing?.spo2Max,
                activeMinutes = incoming.activeMinutes ?: existing?.activeMinutes,
                hrMaxTsMs = incoming.hrMaxTsMs ?: existing?.hrMaxTsMs,
                hrMinTsMs = incoming.hrMinTsMs ?: existing?.hrMinTsMs,
                spo2MaxTsMs = incoming.spo2MaxTsMs ?: existing?.spo2MaxTsMs,
                spo2MinTsMs = incoming.spo2MinTsMs ?: existing?.spo2MinTsMs,
                standingHoursBitmap = incoming.standingHoursBitmap ?: existing?.standingHoursBitmap,
                recoveryHours = incoming.recoveryHours ?: existing?.recoveryHours,
                trainingLoadDay = incoming.trainingLoadDay ?: existing?.trainingLoadDay,
                trainingLoadWeek = incoming.trainingLoadWeek ?: existing?.trainingLoadWeek,
                trainingLoadLevel = incoming.trainingLoadLevel ?: existing?.trainingLoadLevel,
                vitalityCurrent = incoming.vitalityCurrent ?: existing?.vitalityCurrent,
                vitalityLight = incoming.vitalityLight ?: existing?.vitalityLight,
                vitalityModerate = incoming.vitalityModerate ?: existing?.vitalityModerate,
                vitalityHigh = incoming.vitalityHigh ?: existing?.vitalityHigh,
                liveCalories = incoming.liveCalories ?: existing?.liveCalories,
                liveStandingHours = incoming.liveStandingHours ?: existing?.liveStandingHours,
                updatedAtMs = System.currentTimeMillis(),
                source = incoming.source ?: existing?.source
            )
            val values = ContentValues().apply {
                put("date_iso", merged.dateIso)
                put("timestamp_ms", merged.timestampMs)
                putOrNull("steps", merged.steps)
                putOrNull("active_calories", merged.activeCalories)
                putOrNull("total_calories", merged.totalCalories)
                putOrNull("distance_meters", merged.distanceMeters)
                putOrNull("resting_hr", merged.restingHr)
                putOrNull("min_hr", merged.minHr)
                putOrNull("max_hr", merged.maxHr)
                putOrNull("avg_hr", merged.avgHr)
                putOrNull("stress_avg", merged.stressAvg)
                putOrNull("stress_max", merged.stressMax)
                putOrNull("stress_min", merged.stressMin)
                putOrNull("spo2_avg", merged.spo2Avg)
                putOrNull("spo2_min", merged.spo2Min)
                putOrNull("spo2_max", merged.spo2Max)
                putOrNull("active_minutes", merged.activeMinutes)
                putOrNull("hr_max_ts_ms", merged.hrMaxTsMs)
                putOrNull("hr_min_ts_ms", merged.hrMinTsMs)
                putOrNull("spo2_max_ts_ms", merged.spo2MaxTsMs)
                putOrNull("spo2_min_ts_ms", merged.spo2MinTsMs)
                putOrNull("standing_hours_bitmap", merged.standingHoursBitmap)
                putOrNull("recovery_hours", merged.recoveryHours)
                putOrNull("training_load_day", merged.trainingLoadDay)
                putOrNull("training_load_week", merged.trainingLoadWeek)
                putOrNull("training_load_level", merged.trainingLoadLevel)
                putOrNull("vitality_current", merged.vitalityCurrent)
                putOrNull("vitality_light", merged.vitalityLight)
                putOrNull("vitality_moderate", merged.vitalityModerate)
                putOrNull("vitality_high", merged.vitalityHigh)
                putOrNull("live_calories", merged.liveCalories)
                putOrNull("live_standing_hours", merged.liveStandingHours)
                put("updated_at_ms", merged.updatedAtMs)
                putOrNull("source", merged.source)
            }
            db.insertWithOnConflict("daily_health", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getDailyHealth(dateIso: String): DailyHealth? {
        readableDatabase.rawQuery(
            "SELECT * FROM daily_health WHERE date_iso = ?",
            arrayOf(dateIso)
        ).use { c ->
            return if (c.moveToFirst()) c.toDailyHealth() else null
        }
    }

    fun getRecentDailyHealth(limit: Int = 30, fromDateIso: String? = null): List<DailyHealth> {
        val result = mutableListOf<DailyHealth>()
        val sql = if (fromDateIso != null) {
            "SELECT * FROM daily_health WHERE date_iso >= ? ORDER BY date_iso DESC LIMIT ?"
        } else {
            "SELECT * FROM daily_health ORDER BY date_iso DESC LIMIT ?"
        }
        val args = if (fromDateIso != null) {
            arrayOf(fromDateIso, limit.coerceAtLeast(1).toString())
        } else {
            arrayOf(limit.coerceAtLeast(1).toString())
        }
        readableDatabase.rawQuery(sql, args).use { c ->
            while (c.moveToNext()) result.add(c.toDailyHealth())
        }
        return result
    }

    fun upsertHealthSamples(samples: List<HealthSample>) {
        if (samples.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (s in samples) {
                val values = ContentValues().apply {
                    put("timestamp_ms", s.timestampMs)
                    putOrNull("steps", s.steps)
                    putOrNull("active_calories", s.activeCalories)
                    putOrNull("distance_cm", s.distanceCm)
                    putOrNull("heart_rate", s.heartRate)
                    putOrNull("stress", s.stress)
                    putOrNull("spo2", s.spo2)
                    putOrNull("energy", s.energy)
                }
                db.insertWithOnConflict("health_samples", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getHealthSamples(fromMs: Long, toMs: Long): List<HealthSample> {
        val result = mutableListOf<HealthSample>()
        readableDatabase.rawQuery(
            "SELECT timestamp_ms, steps, active_calories, distance_cm, heart_rate, stress, spo2, energy " +
                "FROM health_samples WHERE timestamp_ms >= ? AND timestamp_ms <= ? ORDER BY timestamp_ms ASC",
            arrayOf(fromMs.toString(), toMs.toString())
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    HealthSample(
                        timestampMs = c.getLong(0),
                        steps = c.nullableInt(1),
                        activeCalories = c.nullableInt(2),
                        distanceCm = c.nullableInt(3),
                        heartRate = c.nullableInt(4),
                        stress = c.nullableInt(5),
                        spo2 = c.nullableInt(6),
                        energy = c.nullableInt(7)
                    )
                )
            }
        }
        return result
    }

    /**
     * Fill missing daily summary fields (avg/min/max HR, stress, SpO2, fallback
     * steps/calories) from 1-minute samples, without overwriting authoritative
     * summary values already stored.
     */
    fun refreshDailyHealthFromSamples(dateIso: String, startMs: Long, endMs: Long) {
        val samples = getHealthSamples(startMs, endMs)
        if (samples.isEmpty()) return
        val existing = getDailyHealth(dateIso)
        val hrs = samples.mapNotNull { it.heartRate?.takeIf { hr -> hr in 30..240 } }
        val stresses = samples.mapNotNull { it.stress?.takeIf { s -> s in 1..100 } }
        val spo2s = samples.mapNotNull { it.spo2?.takeIf { v -> v in 70..100 } }
        val calorieValues = samples.mapNotNull { it.activeCalories }
        val stepValues = samples.mapNotNull { it.steps }.filter { it >= 0 }
        val distanceValues = samples.mapNotNull { it.distanceCm }.filter { it >= 0 }

        fun cumulativeOrSum(values: List<Int>): Int? {
            if (values.isEmpty()) return null
            val nonDecreasing = values.zipWithNext().count { (a, b) -> b >= a }
            val looksCumulative = values.size >= 5 && nonDecreasing >= values.size - 2 &&
                (values.maxOrNull() ?: 0) > (values.firstOrNull() ?: 0)
            return if (looksCumulative) values.maxOrNull() else values.sum()
        }

        val derivedSteps = cumulativeOrSum(stepValues)
        val derivedDistanceM = cumulativeOrSum(distanceValues)?.let { it / 100 }
        val activeMinutes = samples.count { (it.steps ?: 0) > 0 || (it.activeCalories ?: 0) > 0 }
        val fallbackCalories = calorieValues.takeIf { it.isNotEmpty() }?.sumOf { it }
        val merged = DailyHealth(
            dateIso = dateIso,
            timestampMs = existing?.timestampMs ?: startMs,
            steps = existing?.steps ?: derivedSteps,
            activeCalories = existing?.activeCalories ?: fallbackCalories,
            totalCalories = existing?.totalCalories,
            distanceMeters = existing?.distanceMeters ?: derivedDistanceM,
            restingHr = existing?.restingHr,
            minHr = existing?.minHr ?: hrs.minOrNull(),
            maxHr = existing?.maxHr ?: hrs.maxOrNull(),
            avgHr = existing?.avgHr ?: hrs.takeIf { it.isNotEmpty() }?.average()?.toInt(),
            stressAvg = existing?.stressAvg ?: stresses.takeIf { it.isNotEmpty() }?.average()?.toInt(),
            stressMax = existing?.stressMax ?: stresses.maxOrNull(),
            stressMin = existing?.stressMin ?: stresses.minOrNull(),
            spo2Avg = existing?.spo2Avg ?: spo2s.takeIf { it.isNotEmpty() }?.average()?.toInt(),
            spo2Min = existing?.spo2Min ?: spo2s.minOrNull(),
            spo2Max = existing?.spo2Max ?: spo2s.maxOrNull(),
            activeMinutes = existing?.activeMinutes ?: activeMinutes.takeIf { it > 0 },
            source = existing?.source ?: "minute samples"
        )
        upsertDailyHealth(merged)
    }

    fun upsertManualSamples(samples: List<ManualSample>) {
        if (samples.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            for (s in samples) {
                val values = ContentValues().apply {
                    put("timestamp_ms", s.timestampMs)
                    put("type", s.typeCode)
                    put("value", s.value)
                }
                db.insertWithOnConflict("manual_samples", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getRecentManualSamples(limit: Int = 50): List<ManualSample> {
        val result = mutableListOf<ManualSample>()
        readableDatabase.rawQuery(
            "SELECT timestamp_ms, type, value FROM manual_samples ORDER BY timestamp_ms DESC LIMIT ?",
            arrayOf(limit.coerceAtLeast(1).toString())
        ).use { c ->
            while (c.moveToNext()) {
                result.add(ManualSample(c.getLong(0), c.getInt(1), c.getInt(2)))
            }
        }
        return result
    }

    fun upsertSleepSession(session: SleepSession) {
        val db = writableDatabase
        // Keep the longer/more complete recording if the watch sends incremental updates.
        val existing = getSleepSession(session.startMs)
        if (existing != null && existing.endMs > session.endMs && existing.totalMinutes >= session.totalMinutes) {
            return
        }
        val values = ContentValues().apply {
            put("start_ms", session.startMs)
            put("end_ms", session.endMs)
            put("date_iso", session.dateIso)
            put("total_minutes", session.totalMinutes)
            putOrNull("deep_minutes", session.deepMinutes)
            putOrNull("light_minutes", session.lightMinutes)
            putOrNull("rem_minutes", session.remMinutes)
            putOrNull("awake_minutes", session.awakeMinutes)
            putOrNull("in_bed_minutes", session.inBedMinutes)
            putOrNull("avg_sleeping_hr", session.avgSleepingHr)
            putOrNull("min_sleeping_hr", session.minSleepingHr)
            putOrNull("max_sleeping_hr", session.maxSleepingHr)
            putOrNull("spo2_avg", session.spo2Avg)
            putOrNull("spo2_min", session.spo2Min)
            putOrNull("spo2_max", session.spo2Max)
            putOrNull("avg_respiratory_rate", session.avgRespiratoryRate)
            if (session.hrvRmssdMs != null) put("hrv_rmssd_ms", session.hrvRmssdMs) else putNull("hrv_rmssd_ms")
            if (session.snoreAvg != null) put("snore_avg", session.snoreAvg) else putNull("snore_avg")
            putOrNull("sleep_quality", session.sleepQuality)
            putOrNull("wake_ups", session.wakeUps)
            putOrNull("model_version", session.modelVersion)
        }
        db.insertWithOnConflict("sleep_sessions", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun upsertSleepStages(sessionStartMs: Long, stages: List<SleepStageSample>) {
        if (stages.isEmpty()) return
        val db = writableDatabase
        db.beginTransaction()
        try {
            db.delete("sleep_stages", "session_start_ms = ?", arrayOf(sessionStartMs.toString()))
            for (stage in stages) {
                val values = ContentValues().apply {
                    put("timestamp_ms", stage.timestampMs)
                    put("session_start_ms", sessionStartMs)
                    put("stage", stage.stage)
                }
                db.insertWithOnConflict("sleep_stages", null, values, SQLiteDatabase.CONFLICT_REPLACE)
            }
            db.setTransactionSuccessful()
        } finally {
            db.endTransaction()
        }
    }

    fun getSleepStages(sessionStartMs: Long): List<SleepStageSample> {
        val result = mutableListOf<SleepStageSample>()
        readableDatabase.rawQuery(
            "SELECT timestamp_ms, stage FROM sleep_stages WHERE session_start_ms = ? ORDER BY timestamp_ms ASC",
            arrayOf(sessionStartMs.toString())
        ).use { c ->
            while (c.moveToNext()) {
                result.add(SleepStageSample(c.getLong(0), c.getInt(1)))
            }
        }
        return result
    }

    private val SLEEP_COLUMNS =
        "start_ms, end_ms, date_iso, total_minutes, deep_minutes, light_minutes, rem_minutes, awake_minutes, " +
            "in_bed_minutes, avg_sleeping_hr, min_sleeping_hr, max_sleeping_hr, spo2_avg, spo2_min, spo2_max, " +
            "avg_respiratory_rate, hrv_rmssd_ms, snore_avg, sleep_quality, wake_ups, model_version"

    fun getSleepSession(startMs: Long): SleepSession? {
        readableDatabase.rawQuery(
            "SELECT $SLEEP_COLUMNS FROM sleep_sessions WHERE start_ms = ?",
            arrayOf(startMs.toString())
        ).use { c ->
            return if (c.moveToFirst()) c.toSleepSession() else null
        }
    }

    fun getRecentSleepSessions(limit: Int = 14): List<SleepSession> {
        val result = mutableListOf<SleepSession>()
        readableDatabase.rawQuery(
            "SELECT $SLEEP_COLUMNS FROM sleep_sessions ORDER BY start_ms DESC LIMIT ?",
            arrayOf(limit.coerceAtLeast(1).toString())
        ).use { c ->
            while (c.moveToNext()) result.add(c.toSleepSession())
        }
        return result
    }

    fun getRecentSleepSessionsAll(): List<SleepSession> = getRecentSleepSessions(100000)

    fun getAllSleepStageRecords(): List<SleepStageRecord> {
        val result = mutableListOf<SleepStageRecord>()
        readableDatabase.rawQuery(
            "SELECT session_start_ms, timestamp_ms, stage FROM sleep_stages ORDER BY session_start_ms, timestamp_ms",
            null
        ).use { c ->
            while (c.moveToNext()) {
                result.add(SleepStageRecord(c.getLong(0), c.getLong(1), c.getInt(2)))
            }
        }
        return result
    }

    fun getAllCheckIns(): List<DailyCheckIn> {
        val result = mutableListOf<DailyCheckIn>()
        readableDatabase.rawQuery(
            "SELECT date_iso, rested_score, energy_score, fatigue_note FROM daily_checkins ORDER BY date_iso",
            null
        ).use { c ->
            while (c.moveToNext()) {
                result.add(
                    DailyCheckIn(
                        dateIso = c.getString(0),
                        restedScore = c.getInt(1),
                        energyScore = c.getInt(2),
                        fatigueNote = c.getString(3) ?: ""
                    )
                )
            }
        }
        return result
    }

    fun upsertWatchWorkout(workout: WatchWorkout) {
        val existing = getWatchWorkout(workout.startMs)
        val merged = WatchWorkout(
            startMs = workout.startMs,
            endMs = if (workout.endMs > workout.startMs) workout.endMs else existing?.endMs ?: workout.startMs,
            subtypeCode = if (workout.subtypeCode != 0) workout.subtypeCode else existing?.subtypeCode ?: 0,
            version = if (workout.version != 0) workout.version else existing?.version ?: 0,
            activityName = workout.activityName.takeIf { it.isNotBlank() && it != "Workout" }
                ?: existing?.activityName ?: "Workout",
            activeSeconds = workout.activeSeconds ?: existing?.activeSeconds,
            calories = workout.calories ?: existing?.calories,
            avgHr = workout.avgHr ?: existing?.avgHr,
            maxHr = workout.maxHr ?: existing?.maxHr,
            minHr = workout.minHr ?: existing?.minHr,
            distanceMeters = workout.distanceMeters ?: existing?.distanceMeters,
            steps = workout.steps ?: existing?.steps,
            trainingEffect = workout.trainingEffect ?: existing?.trainingEffect,
            gpsPoints = workout.gpsPoints.takeIf { it.isNotEmpty() } ?: existing?.gpsPoints.orEmpty(),
            detailSamples = workout.detailSamples.takeIf { it.isNotEmpty() } ?: existing?.detailSamples.orEmpty(),
            rawFile = workout.rawFile ?: existing?.rawFile
        )
        val gpsArray = org.json.JSONArray()
        merged.gpsPoints.forEach { p ->
            gpsArray.put(
                org.json.JSONObject().apply {
                    put("t", p.timestampMs)
                    put("lat", p.latitude)
                    put("lon", p.longitude)
                    if (p.altitude != null) put("alt", p.altitude)
                    if (p.speedMps != null) put("spd", p.speedMps.toDouble())
                }
            )
        }
        val detailArray = org.json.JSONArray()
        merged.detailSamples.forEach { s ->
            detailArray.put(
                org.json.JSONObject().apply {
                    put("t", s.timestampMs)
                    if (s.hr != null) put("hr", s.hr)
                    if (s.cadence != null) put("cad", s.cadence)
                    if (s.speedMps != null) put("spd", s.speedMps.toDouble())
                    if (s.altitude != null) put("alt", s.altitude.toDouble())
                }
            )
        }
        val values = ContentValues().apply {
            put("start_ms", merged.startMs)
            put("end_ms", merged.endMs)
            put("subtype_code", merged.subtypeCode)
            put("version", merged.version)
            put("activity_name", merged.activityName)
            putOrNull("active_seconds", merged.activeSeconds)
            putOrNull("calories", merged.calories)
            putOrNull("avg_hr", merged.avgHr)
            putOrNull("max_hr", merged.maxHr)
            putOrNull("min_hr", merged.minHr)
            putOrNull("distance_meters", merged.distanceMeters)
            putOrNull("steps", merged.steps)
            if (merged.trainingEffect != null) put("training_effect", merged.trainingEffect) else putNull("training_effect")
            put("gps_json", if (merged.gpsPoints.isEmpty()) null else gpsArray.toString())
            put("detail_samples_json", if (merged.detailSamples.isEmpty()) null else detailArray.toString())
            putOrNull("raw_file", merged.rawFile)
        }
        writableDatabase.insertWithOnConflict("watch_workouts", null, values, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun getWatchWorkout(startMs: Long): WatchWorkout? {
        readableDatabase.rawQuery(
            "SELECT * FROM watch_workouts WHERE start_ms = ?",
            arrayOf(startMs.toString())
        ).use { c ->
            return if (c.moveToFirst()) c.toWatchWorkout() else null
        }
    }

    fun deleteWatchWorkout(startMs: Long) {
        writableDatabase.delete("watch_workouts", "start_ms = ?", arrayOf(startMs.toString()))
    }

    fun getWatchWorkouts(limit: Int = 100): List<WatchWorkout> {
        val result = mutableListOf<WatchWorkout>()
        readableDatabase.rawQuery(
            "SELECT * FROM watch_workouts ORDER BY start_ms DESC LIMIT ?",
            arrayOf(limit.coerceAtLeast(1).toString())
        ).use { c ->
            while (c.moveToNext()) result.add(c.toWatchWorkout())
        }
        return result
    }

    private fun android.database.Cursor.toWatchWorkout(): WatchWorkout {
        val gpsJson = getColumnIndexOrThrow("gps_json").let { if (isNull(it)) null else getString(it) }
        val points = ArrayList<WatchGpsPoint>()
        if (!gpsJson.isNullOrBlank()) {
            runCatching {
                val arr = org.json.JSONArray(gpsJson)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    points.add(
                        WatchGpsPoint(
                            timestampMs = o.optLong("t"),
                            latitude = o.optDouble("lat"),
                            longitude = o.optDouble("lon"),
                            altitude = if (o.has("alt")) o.optDouble("alt") else null,
                            speedMps = if (o.has("spd")) o.optDouble("spd").toFloat() else null
                        )
                    )
                }
            }
        }
        val detailJson = getColumnIndexOrThrow("detail_samples_json").let { if (isNull(it)) null else getString(it) }
        val detailSamples = ArrayList<WorkoutDetailSample>()
        if (!detailJson.isNullOrBlank()) {
            runCatching {
                val arr = org.json.JSONArray(detailJson)
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    detailSamples.add(
                        WorkoutDetailSample(
                            timestampMs = o.optLong("t"),
                            hr = if (o.has("hr")) o.optInt("hr") else null,
                            cadence = if (o.has("cad")) o.optInt("cad") else null,
                            speedMps = if (o.has("spd")) o.optDouble("spd").toFloat() else null,
                            altitude = if (o.has("alt")) o.optDouble("alt").toFloat() else null
                        )
                    )
                }
            }
        }
        return WatchWorkout(
            startMs = getLong(getColumnIndexOrThrow("start_ms")),
            endMs = getLong(getColumnIndexOrThrow("end_ms")),
            subtypeCode = getInt(getColumnIndexOrThrow("subtype_code")),
            version = getInt(getColumnIndexOrThrow("version")),
            activityName = getString(getColumnIndexOrThrow("activity_name")) ?: "Workout",
            activeSeconds = nullableInt(getColumnIndexOrThrow("active_seconds")),
            calories = nullableInt(getColumnIndexOrThrow("calories")),
            avgHr = nullableInt(getColumnIndexOrThrow("avg_hr")),
            maxHr = nullableInt(getColumnIndexOrThrow("max_hr")),
            minHr = nullableInt(getColumnIndexOrThrow("min_hr")),
            distanceMeters = nullableInt(getColumnIndexOrThrow("distance_meters")),
            steps = nullableInt(getColumnIndexOrThrow("steps")),
            trainingEffect = nullableFloat(getColumnIndexOrThrow("training_effect")),
            gpsPoints = points,
            detailSamples = detailSamples,
            rawFile = getColumnIndexOrThrow("raw_file").let { if (isNull(it)) null else getString(it) }
        )
    }

    fun updateLiveWatchStats(dateIso: String, timestampMs: Long, calories: Int?, standingHours: Int?) {
        if (calories == null && standingHours == null) return
        val existing = getDailyHealth(dateIso)
        val updated = existing?.copy(
            liveCalories = calories ?: existing.liveCalories,
            liveStandingHours = standingHours ?: existing.liveStandingHours
        ) ?: DailyHealth(
            dateIso = dateIso,
            timestampMs = timestampMs,
            liveCalories = calories,
            liveStandingHours = standingHours,
            source = "live stream"
        )
        upsertDailyHealth(updated)
    }

    private fun ContentValues.putOrNull(key: String, value: Int?) {
        if (value != null) put(key, value) else putNull(key)
    }

    private fun ContentValues.putOrNull(key: String, value: Long?) {
        if (value != null) put(key, value) else putNull(key)
    }

    private fun ContentValues.putOrNull(key: String, value: Float?) {
        if (value != null) put(key, value) else putNull(key)
    }

    private fun ContentValues.putOrNull(key: String, value: String?) {
        if (value != null) put(key, value) else putNull(key)
    }

    private fun android.database.Cursor.nullableInt(index: Int): Int? =
        if (isNull(index)) null else getInt(index)

    private fun android.database.Cursor.nullableLong(index: Int): Long? =
        if (isNull(index)) null else getLong(index)

    private fun android.database.Cursor.nullableFloat(index: Int): Float? =
        if (isNull(index)) null else getFloat(index)

    private fun android.database.Cursor.toDailyHealth(): DailyHealth = DailyHealth(
        dateIso = getString(getColumnIndexOrThrow("date_iso")),
        timestampMs = getLong(getColumnIndexOrThrow("timestamp_ms")),
        steps = nullableInt(getColumnIndexOrThrow("steps")),
        activeCalories = nullableInt(getColumnIndexOrThrow("active_calories")),
        totalCalories = nullableInt(getColumnIndexOrThrow("total_calories")),
        distanceMeters = nullableInt(getColumnIndexOrThrow("distance_meters")),
        restingHr = nullableInt(getColumnIndexOrThrow("resting_hr")),
        minHr = nullableInt(getColumnIndexOrThrow("min_hr")),
        maxHr = nullableInt(getColumnIndexOrThrow("max_hr")),
        avgHr = nullableInt(getColumnIndexOrThrow("avg_hr")),
        stressAvg = nullableInt(getColumnIndexOrThrow("stress_avg")),
        stressMax = nullableInt(getColumnIndexOrThrow("stress_max")),
        stressMin = nullableInt(getColumnIndexOrThrow("stress_min")),
        spo2Avg = nullableInt(getColumnIndexOrThrow("spo2_avg")),
        spo2Min = nullableInt(getColumnIndexOrThrow("spo2_min")),
        spo2Max = nullableInt(getColumnIndexOrThrow("spo2_max")),
        activeMinutes = nullableInt(getColumnIndexOrThrow("active_minutes")),
        hrMaxTsMs = nullableLong(getColumnIndexOrThrow("hr_max_ts_ms")),
        hrMinTsMs = nullableLong(getColumnIndexOrThrow("hr_min_ts_ms")),
        spo2MaxTsMs = nullableLong(getColumnIndexOrThrow("spo2_max_ts_ms")),
        spo2MinTsMs = nullableLong(getColumnIndexOrThrow("spo2_min_ts_ms")),
        standingHoursBitmap = nullableInt(getColumnIndexOrThrow("standing_hours_bitmap")),
        recoveryHours = nullableInt(getColumnIndexOrThrow("recovery_hours")),
        trainingLoadDay = nullableInt(getColumnIndexOrThrow("training_load_day")),
        trainingLoadWeek = nullableInt(getColumnIndexOrThrow("training_load_week")),
        trainingLoadLevel = nullableInt(getColumnIndexOrThrow("training_load_level")),
        vitalityCurrent = nullableInt(getColumnIndexOrThrow("vitality_current")),
        vitalityLight = nullableInt(getColumnIndexOrThrow("vitality_light")),
        vitalityModerate = nullableInt(getColumnIndexOrThrow("vitality_moderate")),
        vitalityHigh = nullableInt(getColumnIndexOrThrow("vitality_high")),
        liveCalories = nullableInt(getColumnIndexOrThrow("live_calories")),
        liveStandingHours = nullableInt(getColumnIndexOrThrow("live_standing_hours")),
        updatedAtMs = getLong(getColumnIndexOrThrow("updated_at_ms")),
        source = getColumnIndexOrThrow("source").let { if (isNull(it)) null else getString(it) }
    )

    private fun android.database.Cursor.toSleepSession(): SleepSession = SleepSession(
        startMs = getLong(0),
        endMs = getLong(1),
        dateIso = getString(2),
        totalMinutes = getInt(3),
        deepMinutes = nullableInt(4),
        lightMinutes = nullableInt(5),
        remMinutes = nullableInt(6),
        awakeMinutes = nullableInt(7),
        inBedMinutes = nullableInt(8),
        avgSleepingHr = nullableInt(9),
        minSleepingHr = nullableInt(10),
        maxSleepingHr = nullableInt(11),
        spo2Avg = nullableInt(12),
        spo2Min = nullableInt(13),
        spo2Max = nullableInt(14),
        avgRespiratoryRate = nullableInt(15),
        hrvRmssdMs = nullableFloat(16),
        snoreAvg = nullableFloat(17),
        sleepQuality = nullableInt(18),
        wakeUps = nullableInt(19),
        modelVersion = getColumnIndexOrThrow("model_version").let { if (isNull(it)) null else getString(it) }
    )

    companion object {
        private const val DB_NAME = "aerion.db"
        private const val DB_VERSION = 6
    }
}
