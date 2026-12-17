package app.aerion.data

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Versioned full backup / restore and CSV export helpers.
 * Backup includes rides, health summaries, 1-minute samples, sleep sessions/stages,
 * manual spot checks, check-ins and decoded watch workouts.
 */
object AerionBackup {
    const val SCHEMA = "aerion-backup-v2"

    fun export(db: AerionDatabase, sessions: List<CyclingSession>): String {
        val root = JSONObject().apply {
            put("schema", SCHEMA)
            put("exportedAtMs", System.currentTimeMillis())
            put("exportedAt", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date()))
            put("privacy", "Contains local health data. Auth key is not included.")
        }

        val rides = JSONArray()
        sessions.forEach { s ->
            val samples = JSONArray()
            db.getSamplesForSession(s.id).forEach { sample ->
                samples.put(JSONObject().apply {
                    put("timestampMs", sample.timestampMs)
                    put("bpm", sample.bpm)
                    put("steps", sample.steps)
                })
            }
            rides.put(JSONObject().apply {
                put("startedAtMs", s.startedAtMs)
                put("endedAtMs", s.endedAtMs)
                put("durationSeconds", s.durationSeconds)
                put("targetLow", s.targetLow)
                put("targetHigh", s.targetHigh)
                put("timeBelowSeconds", s.timeBelowSeconds)
                put("timeInTargetSeconds", s.timeInTargetSeconds)
                put("timeAboveSeconds", s.timeAboveSeconds)
                put("avgHr", s.avgHr)
                put("minHr", s.minHr)
                put("maxHr", s.maxHr)
                put("hrr60s", s.hrr60s ?: JSONObject.NULL)
                put("cardiacDriftPercent", s.cardiacDriftPercent?.toDouble() ?: JSONObject.NULL)
                put("trimp", s.trimp.toDouble())
                put("rpe", s.rpe ?: JSONObject.NULL)
                put("talkTest", s.talkTest ?: JSONObject.NULL)
                put("notes", s.notes)
                put("resistanceLabel", s.resistanceLabel ?: JSONObject.NULL)
                put("samples", samples)
            })
        }
        root.put("sessions", rides)

        val dailyArray = JSONArray()
        db.getRecentDailyHealth(100000).forEach { d ->
            dailyArray.put(JSONObject().apply {
                put("dateIso", d.dateIso)
                put("timestampMs", d.timestampMs)
                putOrNull("steps", d.steps)
                putOrNull("activeCalories", d.activeCalories)
                putOrNull("totalCalories", d.totalCalories)
                putOrNull("distanceMeters", d.distanceMeters)
                putOrNull("restingHr", d.restingHr)
                putOrNull("minHr", d.minHr)
                putOrNull("maxHr", d.maxHr)
                putOrNull("avgHr", d.avgHr)
                putOrNull("stressAvg", d.stressAvg)
                putOrNull("stressMax", d.stressMax)
                putOrNull("stressMin", d.stressMin)
                putOrNull("spo2Avg", d.spo2Avg)
                putOrNull("spo2Min", d.spo2Min)
                putOrNull("spo2Max", d.spo2Max)
                putOrNull("activeMinutes", d.activeMinutes)
                putOrNull("hrMaxTsMs", d.hrMaxTsMs)
                putOrNull("hrMinTsMs", d.hrMinTsMs)
                putOrNull("spo2MaxTsMs", d.spo2MaxTsMs)
                putOrNull("spo2MinTsMs", d.spo2MinTsMs)
                putOrNull("standingHoursBitmap", d.standingHoursBitmap)
                putOrNull("recoveryHours", d.recoveryHours)
                putOrNull("trainingLoadDay", d.trainingLoadDay)
                putOrNull("trainingLoadWeek", d.trainingLoadWeek)
                putOrNull("trainingLoadLevel", d.trainingLoadLevel)
                putOrNull("vitalityCurrent", d.vitalityCurrent)
                putOrNull("vitalityLight", d.vitalityLight)
                putOrNull("vitalityModerate", d.vitalityModerate)
                putOrNull("vitalityHigh", d.vitalityHigh)
                putOrNull("liveCalories", d.liveCalories)
                putOrNull("liveStandingHours", d.liveStandingHours)
                put("updatedAtMs", d.updatedAtMs)
                putOrNull("source", d.source)
            })
        }
        root.put("dailyHealth", dailyArray)

        val samplesArray = JSONArray()
        db.getHealthSamples(0L, Long.MAX_VALUE).forEach { s ->
            samplesArray.put(JSONObject().apply {
                put("timestampMs", s.timestampMs)
                putOrNull("steps", s.steps)
                putOrNull("activeCalories", s.activeCalories)
                putOrNull("distanceCm", s.distanceCm)
                putOrNull("heartRate", s.heartRate)
                putOrNull("stress", s.stress)
                putOrNull("spo2", s.spo2)
                putOrNull("energy", s.energy)
            })
        }
        root.put("healthSamples", samplesArray)

        val sleepArray = JSONArray()
        db.getRecentSleepSessionsAll().forEach { s ->
            sleepArray.put(JSONObject().apply {
                put("startMs", s.startMs)
                put("endMs", s.endMs)
                put("dateIso", s.dateIso)
                put("totalMinutes", s.totalMinutes)
                putOrNull("deepMinutes", s.deepMinutes)
                putOrNull("lightMinutes", s.lightMinutes)
                putOrNull("remMinutes", s.remMinutes)
                putOrNull("awakeMinutes", s.awakeMinutes)
                putOrNull("inBedMinutes", s.inBedMinutes)
                putOrNull("avgSleepingHr", s.avgSleepingHr)
                putOrNull("minSleepingHr", s.minSleepingHr)
                putOrNull("maxSleepingHr", s.maxSleepingHr)
                putOrNull("spo2Avg", s.spo2Avg)
                putOrNull("spo2Min", s.spo2Min)
                putOrNull("spo2Max", s.spo2Max)
                putOrNull("avgRespiratoryRate", s.avgRespiratoryRate)
                putOrNull("hrvRmssdMs", s.hrvRmssdMs?.toDouble())
                putOrNull("snoreAvg", s.snoreAvg?.toDouble())
                putOrNull("sleepQuality", s.sleepQuality)
                putOrNull("wakeUps", s.wakeUps)
                putOrNull("modelVersion", s.modelVersion)
            })
        }
        root.put("sleepSessions", sleepArray)

        val stagesArray = JSONArray()
        db.getAllSleepStageRecords().forEach { stage ->
            stagesArray.put(JSONObject().apply {
                put("sessionStartMs", stage.sessionStartMs)
                put("timestampMs", stage.timestampMs)
                put("stage", stage.stage)
            })
        }
        root.put("sleepStages", stagesArray)

        val manualArray = JSONArray()
        db.getRecentManualSamples(100000).forEach { m ->
            manualArray.put(JSONObject().apply {
                put("timestampMs", m.timestampMs)
                put("typeCode", m.typeCode)
                put("value", m.value)
            })
        }
        root.put("manualSamples", manualArray)

        val checkinsArray = JSONArray()
        db.getAllCheckIns().forEach { c ->
            checkinsArray.put(JSONObject().apply {
                put("dateIso", c.dateIso)
                put("restedScore", c.restedScore)
                put("energyScore", c.energyScore)
                put("fatigueNote", c.fatigueNote)
            })
        }
        root.put("checkIns", checkinsArray)

        val workoutsArray = JSONArray()
        db.getWatchWorkouts(10000).forEach { w ->
            val gps = JSONArray()
            w.gpsPoints.forEach { p ->
                gps.put(JSONObject().apply {
                    put("timestampMs", p.timestampMs)
                    put("latitude", p.latitude)
                    put("longitude", p.longitude)
                    putOrNull("altitude", p.altitude)
                    putOrNull("speedMps", p.speedMps?.toDouble())
                })
            }
            val detailArray = JSONArray()
            w.detailSamples.forEach { s ->
                detailArray.put(JSONObject().apply {
                    put("timestampMs", s.timestampMs)
                    putOrNull("hr", s.hr)
                    putOrNull("cadence", s.cadence)
                    putOrNull("speedMps", s.speedMps?.toDouble())
                    putOrNull("altitude", s.altitude?.toDouble())
                })
            }
            workoutsArray.put(JSONObject().apply {
                put("startMs", w.startMs)
                put("endMs", w.endMs)
                put("subtypeCode", w.subtypeCode)
                put("version", w.version)
                put("activityName", w.activityName)
                putOrNull("activeSeconds", w.activeSeconds)
                putOrNull("calories", w.calories)
                putOrNull("avgHr", w.avgHr)
                putOrNull("maxHr", w.maxHr)
                putOrNull("minHr", w.minHr)
                putOrNull("distanceMeters", w.distanceMeters)
                putOrNull("steps", w.steps)
                putOrNull("trainingEffect", w.trainingEffect?.toDouble())
                put("gpsPoints", gps)
                put("detailSamples", detailArray)
                putOrNull("rawFile", w.rawFile)
            })
        }
        root.put("watchWorkouts", workoutsArray)

        return root.toString(2)
    }

    fun import(db: AerionDatabase, json: String): String {
        val root = JSONObject(json)
        val schema = root.optString("schema", "")
        if (!schema.startsWith("aerion-backup")) {
            throw IllegalArgumentException("Not an Aerion backup file (schema='$schema')")
        }
        var rideCount = 0
        var dailyCount = 0
        var sampleCount = 0
        var sleepCount = 0
        var stageCount = 0
        var manualCount = 0
        var checkinCount = 0
        var workoutCount = 0

        val existingRides = db.getAllSessions()
        root.optJSONArray("sessions")?.let { rides ->
            for (i in 0 until rides.length()) {
                val o = rides.optJSONObject(i) ?: continue
                val started = o.optLong("startedAtMs", 0L)
                val ended = o.optLong("endedAtMs", 0L)
                if (started <= 0L) continue
                if (existingRides.any { it.startedAtMs == started && it.endedAtMs == ended }) continue
                val samplesList = ArrayList<HrSample>()
                o.optJSONArray("samples")?.let { arr ->
                    for (j in 0 until arr.length()) {
                        val so = arr.optJSONObject(j) ?: continue
                        samplesList.add(
                            HrSample(
                                timestampMs = so.optLong("timestampMs"),
                                bpm = so.optInt("bpm"),
                                steps = so.optInt("steps")
                            )
                        )
                    }
                }
                val session = CyclingSession(
                    startedAtMs = started,
                    endedAtMs = ended,
                    durationSeconds = o.optInt("durationSeconds"),
                    targetLow = o.optInt("targetLow", 120),
                    targetHigh = o.optInt("targetHigh", 140),
                    timeBelowSeconds = o.optInt("timeBelowSeconds"),
                    timeInTargetSeconds = o.optInt("timeInTargetSeconds"),
                    timeAboveSeconds = o.optInt("timeAboveSeconds"),
                    avgHr = o.optInt("avgHr"),
                    minHr = o.optInt("minHr"),
                    maxHr = o.optInt("maxHr"),
                    hrr60s = o.optNullableInt("hrr60s"),
                    cardiacDriftPercent = o.optNullableDouble("cardiacDriftPercent")?.toFloat(),
                    trimp = o.optDouble("trimp", 0.0).toFloat(),
                    rpe = o.optNullableInt("rpe"),
                    talkTest = o.optNullableString("talkTest"),
                    notes = o.optString("notes", ""),
                    resistanceLabel = o.optNullableString("resistanceLabel"),
                    samples = samplesList
                )
                db.saveSession(session)
                rideCount++
            }
        }

        root.optJSONArray("dailyHealth")?.let { arr ->
            val list = ArrayList<DailyHealth>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(
                    DailyHealth(
                        dateIso = o.getString("dateIso"),
                        timestampMs = o.optLong("timestampMs"),
                        steps = o.optNullableInt("steps"),
                        activeCalories = o.optNullableInt("activeCalories"),
                        totalCalories = o.optNullableInt("totalCalories"),
                        distanceMeters = o.optNullableInt("distanceMeters"),
                        restingHr = o.optNullableInt("restingHr"),
                        minHr = o.optNullableInt("minHr"),
                        maxHr = o.optNullableInt("maxHr"),
                        avgHr = o.optNullableInt("avgHr"),
                        stressAvg = o.optNullableInt("stressAvg"),
                        stressMax = o.optNullableInt("stressMax"),
                        stressMin = o.optNullableInt("stressMin"),
                        spo2Avg = o.optNullableInt("spo2Avg"),
                        spo2Min = o.optNullableInt("spo2Min"),
                        spo2Max = o.optNullableInt("spo2Max"),
                        activeMinutes = o.optNullableInt("activeMinutes"),
                        hrMaxTsMs = o.optNullableLong("hrMaxTsMs"),
                        hrMinTsMs = o.optNullableLong("hrMinTsMs"),
                        spo2MaxTsMs = o.optNullableLong("spo2MaxTsMs"),
                        spo2MinTsMs = o.optNullableLong("spo2MinTsMs"),
                        standingHoursBitmap = o.optNullableInt("standingHoursBitmap"),
                        recoveryHours = o.optNullableInt("recoveryHours"),
                        trainingLoadDay = o.optNullableInt("trainingLoadDay"),
                        trainingLoadWeek = o.optNullableInt("trainingLoadWeek"),
                        trainingLoadLevel = o.optNullableInt("trainingLoadLevel"),
                        vitalityCurrent = o.optNullableInt("vitalityCurrent"),
                        vitalityLight = o.optNullableInt("vitalityLight"),
                        vitalityModerate = o.optNullableInt("vitalityModerate"),
                        vitalityHigh = o.optNullableInt("vitalityHigh"),
                        liveCalories = o.optNullableInt("liveCalories"),
                        liveStandingHours = o.optNullableInt("liveStandingHours"),
                        updatedAtMs = o.optLong("updatedAtMs", System.currentTimeMillis()),
                        source = o.optNullableString("source")
                    )
                )
            }
            list.forEach { db.upsertDailyHealth(it) }
            dailyCount = list.size
        }

        root.optJSONArray("healthSamples")?.let { arr ->
            val list = ArrayList<HealthSample>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(
                    HealthSample(
                        timestampMs = o.optLong("timestampMs"),
                        steps = o.optNullableInt("steps"),
                        activeCalories = o.optNullableInt("activeCalories"),
                        distanceCm = o.optNullableInt("distanceCm"),
                        heartRate = o.optNullableInt("heartRate"),
                        stress = o.optNullableInt("stress"),
                        spo2 = o.optNullableInt("spo2"),
                        energy = o.optNullableInt("energy")
                    )
                )
            }
            db.upsertHealthSamples(list)
            sampleCount = list.size
        }

        root.optJSONArray("sleepSessions")?.let { arr ->
            val list = ArrayList<SleepSession>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(
                    SleepSession(
                        startMs = o.optLong("startMs"),
                        endMs = o.optLong("endMs"),
                        dateIso = o.optString("dateIso"),
                        totalMinutes = o.optInt("totalMinutes"),
                        deepMinutes = o.optNullableInt("deepMinutes"),
                        lightMinutes = o.optNullableInt("lightMinutes"),
                        remMinutes = o.optNullableInt("remMinutes"),
                        awakeMinutes = o.optNullableInt("awakeMinutes"),
                        inBedMinutes = o.optNullableInt("inBedMinutes"),
                        avgSleepingHr = o.optNullableInt("avgSleepingHr"),
                        minSleepingHr = o.optNullableInt("minSleepingHr"),
                        maxSleepingHr = o.optNullableInt("maxSleepingHr"),
                        spo2Avg = o.optNullableInt("spo2Avg"),
                        spo2Min = o.optNullableInt("spo2Min"),
                        spo2Max = o.optNullableInt("spo2Max"),
                        avgRespiratoryRate = o.optNullableInt("avgRespiratoryRate"),
                        hrvRmssdMs = o.optNullableDouble("hrvRmssdMs")?.toFloat(),
                        snoreAvg = o.optNullableDouble("snoreAvg")?.toFloat(),
                        sleepQuality = o.optNullableInt("sleepQuality"),
                        wakeUps = o.optNullableInt("wakeUps"),
                        modelVersion = o.optNullableString("modelVersion")
                    )
                )
            }
            list.forEach { db.upsertSleepSession(it) }
            sleepCount = list.size
        }

        root.optJSONArray("sleepStages")?.let { arr ->
            val bySession = HashMap<Long, MutableList<SleepStageSample>>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val start = o.optLong("sessionStartMs")
                val ts = o.optLong("timestampMs")
                if (start <= 0L || ts <= 0L) continue
                bySession.getOrPut(start) { ArrayList() }.add(SleepStageSample(ts, o.optInt("stage")))
            }
            bySession.forEach { (start, stages) ->
                db.upsertSleepStages(start, stages)
                stageCount += stages.size
            }
        }

        root.optJSONArray("manualSamples")?.let { arr ->
            val list = ArrayList<ManualSample>()
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                list.add(ManualSample(o.optLong("timestampMs"), o.optInt("typeCode"), o.optInt("value")))
            }
            db.upsertManualSamples(list)
            manualCount = list.size
        }

        root.optJSONArray("checkIns")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val date = o.optString("dateIso")
                if (date.isBlank()) continue
                db.saveCheckIn(
                    DailyCheckIn(
                        dateIso = date,
                        restedScore = o.optInt("restedScore", 3),
                        energyScore = o.optInt("energyScore", 3),
                        fatigueNote = o.optString("fatigueNote", "")
                    )
                )
                checkinCount++
            }
        }

        root.optJSONArray("watchWorkouts")?.let { arr ->
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                val start = o.optLong("startMs")
                if (start <= 0L) continue
                val gps = ArrayList<WatchGpsPoint>()
                o.optJSONArray("gpsPoints")?.let { g ->
                    for (j in 0 until g.length()) {
                        val p = g.optJSONObject(j) ?: continue
                        gps.add(
                            WatchGpsPoint(
                                timestampMs = p.optLong("timestampMs"),
                                latitude = p.optDouble("latitude"),
                                longitude = p.optDouble("longitude"),
                                altitude = p.optNullableDouble("altitude"),
                                speedMps = p.optNullableDouble("speedMps")?.toFloat()
                            )
                        )
                    }
                }
                val detailSamples = ArrayList<WorkoutDetailSample>()
                o.optJSONArray("detailSamples")?.let { d ->
                    for (j in 0 until d.length()) {
                        val s = d.optJSONObject(j) ?: continue
                        detailSamples.add(
                            WorkoutDetailSample(
                                timestampMs = s.optLong("timestampMs"),
                                hr = s.optNullableInt("hr"),
                                cadence = s.optNullableInt("cadence"),
                                speedMps = s.optNullableDouble("speedMps")?.toFloat(),
                                altitude = s.optNullableDouble("altitude")?.toFloat()
                            )
                        )
                    }
                }
                db.upsertWatchWorkout(
                    WatchWorkout(
                        startMs = start,
                        endMs = o.optLong("endMs", start),
                        subtypeCode = o.optInt("subtypeCode"),
                        version = o.optInt("version"),
                        activityName = o.optString("activityName", "Workout"),
                        activeSeconds = o.optNullableInt("activeSeconds"),
                        calories = o.optNullableInt("calories"),
                        avgHr = o.optNullableInt("avgHr"),
                        maxHr = o.optNullableInt("maxHr"),
                        minHr = o.optNullableInt("minHr"),
                        distanceMeters = o.optNullableInt("distanceMeters"),
                        steps = o.optNullableInt("steps"),
                        trainingEffect = o.optNullableDouble("trainingEffect")?.toFloat(),
                        gpsPoints = gps,
                        detailSamples = detailSamples,
                        rawFile = o.optNullableString("rawFile")
                    )
                )
                workoutCount++
            }
        }

        return "Restored $rideCount rides, $dailyCount days, $sampleCount samples, " +
            "$sleepCount sleep nights ($stageCount stages), $manualCount spot checks, " +
            "$checkinCount check-ins, $workoutCount watch workouts"
    }

    fun exportHealthCsv(db: AerionDatabase): String {
        val sb = StringBuilder()
        sb.appendLine(
            "date,steps,active_kcal,total_kcal,distance_m,resting_hr,min_hr,max_hr,avg_hr," +
                "stress_min,stress_avg,stress_max,spo2_min,spo2_avg,spo2_max,active_minutes," +
                "recovery_hours,training_load_day,training_load_week,training_load_level," +
                "vitality_current,standing_hours,sleep_minutes,sleep_efficiency,sleep_deep,sleep_light," +
                "sleep_rem,sleep_awake,avg_sleeping_hr,sleep_spo2_avg,sleep_resp_rate,hrv_rmssd_ms," +
                "snore_avg,sleep_quality,wake_ups"
        )
        val daily = db.getRecentDailyHealth(100000).associateBy { it.dateIso }
        val sleep = db.getRecentSleepSessionsAll().associateBy { it.dateIso }
        val dates = (daily.keys + sleep.keys).toSortedSet()
        fun v(x: Any?): String = (x?.toString() ?: "").let { if (it.contains(',') || it.contains('"')) "\"${it.replace("\"", "\"\"")}\"" else it }
        dates.forEach { date ->
            val d = daily[date]
            val s = sleep[date]
            sb.appendLine(
                listOf(
                    date,
                    v(d?.steps), v(d?.activeCalories), v(d?.totalCalories), v(d?.distanceMeters),
                    v(d?.restingHr), v(d?.minHr), v(d?.maxHr), v(d?.avgHr),
                    v(d?.stressMin), v(d?.stressAvg), v(d?.stressMax),
                    v(d?.spo2Min), v(d?.spo2Avg), v(d?.spo2Max), v(d?.activeMinutes),
                    v(d?.recoveryHours), v(d?.trainingLoadDay), v(d?.trainingLoadWeek), v(d?.trainingLoadLevel),
                    v(d?.vitalityCurrent),
                    v(d?.let { HealthInsights.standingHourCount(it.standingHoursBitmap, it.liveStandingHours) }),
                    v(s?.totalMinutes), v(s?.efficiencyPercent), v(s?.deepMinutes), v(s?.lightMinutes),
                    v(s?.remMinutes), v(s?.awakeMinutes), v(s?.avgSleepingHr), v(s?.spo2Avg),
                    v(s?.avgRespiratoryRate), v(s?.hrvRmssdMs), v(s?.snoreAvg), v(s?.sleepQuality), v(s?.wakeUps)
                ).joinToString(",")
            )
        }
        return sb.toString()
    }

    private fun JSONObject.putOrNull(key: String, value: Any?) {
        put(key, value ?: JSONObject.NULL)
    }

    private fun JSONObject.optNullableInt(key: String): Int? =
        if (!has(key) || isNull(key)) null else optInt(key)

    private fun JSONObject.optNullableLong(key: String): Long? =
        if (!has(key) || isNull(key)) null else optLong(key)

    private fun JSONObject.optNullableDouble(key: String): Double? =
        if (!has(key) || isNull(key)) null else optDouble(key)

    private fun JSONObject.optNullableString(key: String): String? =
        if (!has(key) || isNull(key)) null else optString(key)
}
