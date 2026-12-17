package app.aerion.data

import java.util.Calendar
import kotlin.math.roundToInt
import kotlin.math.sqrt

/** Time window used by the health metric detail views. */
enum class HealthRange(val label: String, val title: String, val days: Int) {
    DAY("D", "Day", 1),
    WEEK("W", "Week", 7),
    MONTH("M", "Month", 30)
}

enum class StressCategory(val label: String, val rangeLabel: String) {
    RELAXED("Relaxed", "0–29"),
    MILD("Mild", "30–59"),
    MODERATE("Moderate", "60–79"),
    SEVERE("Severe", "80–100");

    companion object {
        fun fromValue(value: Int): StressCategory = when {
            value < 30 -> RELAXED
            value < 60 -> MILD
            value < 80 -> MODERATE
            else -> SEVERE
        }
    }
}

data class StressCategoryMinutes(
    val category: StressCategory,
    val minutes: Int,
    val percent: Int
)

enum class HrBand(val label: String, val range: String) {
    RESTING("Resting", "<60"),
    NORMAL("Normal", "60–99"),
    ELEVATED("Elevated", "100–139"),
    HIGH("High", "140+");

    companion object {
        fun fromBpm(bpm: Int): HrBand? = when {
            bpm !in 25..240 -> null
            bpm < 60 -> RESTING
            bpm < 100 -> NORMAL
            bpm < 140 -> ELEVATED
            else -> HIGH
        }
    }
}

data class HrBandMinutes(
    val band: HrBand,
    val minutes: Int,
    val percent: Int
)

enum class SleepStageKind(val label: String, val referenceLow: Int?, val referenceHigh: Int?) {
    DEEP("Deep", 20, 40),
    LIGHT("Light", 20, 60),
    REM("REM", 10, 30),
    AWAKE("Awake", null, null)
}

data class SleepStageShare(
    val kind: SleepStageKind,
    val minutes: Int,
    val percent: Int
)

data class SleepBreakdown(
    val shares: List<SleepStageShare>,
    val stageTotalMinutes: Int,
    val awakeMinutes: Int
)

data class SleepRegularity(
    val nights: Int,
    val avgOnsetLabel: String,
    val avgWakeLabel: String,
    val onsetStdDevMinutes: Int,
    val wakeStdDevMinutes: Int,
    val onsetRegularityLabel: String,
    val wakeRegularityLabel: String
)

data class RangeVitalStats(
    val min: Int? = null,
    val max: Int? = null,
    val avg: Int? = null,
    val resting: Int? = null,
    val daysWithData: Int = 0
)

data class ActivityTotals(
    val daysWithData: Int = 0,
    val stepsTotal: Int = 0,
    val stepsAvg: Int? = null,
    val activeKcalTotal: Int = 0,
    val activeKcalAvg: Int? = null,
    val distanceMetersTotal: Int = 0,
    val activeMinutesTotal: Int = 0,
    val standingHoursTotal: Int = 0,
    val standingHoursAvg: Int? = null
)

object HealthInsights {
    private val HR_BANDS = HrBand.entries

    private fun percent(part: Int, total: Int): Int {
        if (total <= 0) return 0
        return ((part * 100.0) / total).roundToInt().coerceIn(0, 100)
    }

    /** Each valid minute sample counts as one measured minute. */
    fun hrBands(samples: List<HealthSample>): List<HrBandMinutes> {
        val counts = IntArray(HR_BANDS.size)
        var total = 0
        for (sample in samples) {
            val hr = sample.heartRate ?: continue
            val band = HrBand.fromBpm(hr) ?: continue
            counts[band.ordinal]++
            total++
        }
        return HR_BANDS.map { band ->
            val minutes = counts[band.ordinal]
            HrBandMinutes(band, minutes, percent(minutes, total))
        }
    }

    fun stressDistribution(samples: List<HealthSample>): List<StressCategoryMinutes> {
        val values = samples.mapNotNull { it.stress?.takeIf { s -> s in 1..100 } }
        return stressDistributionFromValues(values)
    }

    fun stressDistributionFromValues(values: List<Int>): List<StressCategoryMinutes> {
        val valid = values.filter { it in 1..100 }
        val counts = IntArray(StressCategory.entries.size)
        for (v in valid) counts[StressCategory.fromValue(v).ordinal]++
        return StressCategory.entries.map { category ->
            val minutes = counts[category.ordinal]
            StressCategoryMinutes(category, minutes, percent(minutes, valid.size))
        }
    }

    fun sleepBreakdown(session: SleepSession): SleepBreakdown {
        val deep = (session.deepMinutes ?: 0).coerceAtLeast(0)
        val light = (session.lightMinutes ?: 0).coerceAtLeast(0)
        val rem = (session.remMinutes ?: 0).coerceAtLeast(0)
        val awake = (session.awakeMinutes ?: 0).coerceAtLeast(0)
        val stageTotal = deep + light + rem
        val base = if (stageTotal > 0) stageTotal else session.totalMinutes.coerceAtLeast(0)
        // Sleep stages use total sleep time as their denominator (reference ranges are % of TST);
        // awake is a fraction of the in-bed window instead.
        val inBed = session.inBedMinutes?.takeIf { it > 0 }
            ?: (stageTotal + awake).takeIf { it > 0 }
            ?: base
        val shares = listOf(
            SleepStageShare(SleepStageKind.DEEP, deep, percent(deep, base)),
            SleepStageShare(SleepStageKind.LIGHT, light, percent(light, base)),
            SleepStageShare(SleepStageKind.REM, rem, percent(rem, base)),
            SleepStageShare(SleepStageKind.AWAKE, awake, percent(awake, inBed))
        )
        return SleepBreakdown(shares, stageTotal, awake)
    }

    /** Average stage shares across nights that actually carry stage data. */
    fun averageSleepBreakdown(sessions: List<SleepSession>): SleepBreakdown? {
        val valid = sessions.filter {
            (it.deepMinutes ?: 0) + (it.lightMinutes ?: 0) + (it.remMinutes ?: 0) > 0 ||
                (it.awakeMinutes ?: 0) > 0
        }
        if (valid.isEmpty()) return null
        val deep = valid.mapNotNull { it.deepMinutes }.averageOrNullInt() ?: 0
        val light = valid.mapNotNull { it.lightMinutes }.averageOrNullInt() ?: 0
        val rem = valid.mapNotNull { it.remMinutes }.averageOrNullInt() ?: 0
        val awake = valid.mapNotNull { it.awakeMinutes }.averageOrNullInt() ?: 0
        val stageTotal = deep + light + rem
        val base = if (stageTotal > 0) stageTotal else 1
        val inBed = valid.mapNotNull { it.inBedMinutes?.takeIf { v -> v > 0 } }
            .takeIf { it.isNotEmpty() }?.average()?.roundToInt()
            ?: (deep + light + rem + awake)
        val shares = listOf(
            SleepStageShare(SleepStageKind.DEEP, deep, percent(deep, base)),
            SleepStageShare(SleepStageKind.LIGHT, light, percent(light, base)),
            SleepStageShare(SleepStageKind.REM, rem, percent(rem, base)),
            SleepStageShare(SleepStageKind.AWAKE, awake, percent(awake, inBed))
        )
        return SleepBreakdown(shares, stageTotal, awake)
    }

    fun localMinutesOfDay(timestampMs: Long): Int {
        val cal = Calendar.getInstance().apply { timeInMillis = timestampMs }
        return cal.get(Calendar.HOUR_OF_DAY) * 60 + cal.get(Calendar.MINUTE)
    }

    /** Anchors evening/early-morning bedtimes to one continuous axis around midnight. */
    fun onsetAnchoredMinute(timestampMs: Long): Int {
        val raw = localMinutesOfDay(timestampMs)
        return if (raw < 12 * 60) raw + 24 * 60 else raw
    }

    fun formatClockMinute(minuteOfDay: Int): String {
        val normalized = ((minuteOfDay % (24 * 60)) + (24 * 60)) % (24 * 60)
        return "%02d:%02d".format(normalized / 60, normalized % 60)
    }

    fun sleepRegularity(sessions: List<SleepSession>): SleepRegularity? {
        val valid = sessions.sortedBy { it.startMs }
        if (valid.size < 2) return null
        val onsets = valid.map { onsetAnchoredMinute(it.startMs) }
        val wakes = valid.map { localMinutesOfDay(it.endMs) }
        val avgOnset = onsets.average()
        val avgWake = wakes.average()
        val onsetSd = stdDev(onsets, avgOnset)
        val wakeSd = stdDev(wakes, avgWake)
        return SleepRegularity(
            nights = valid.size,
            avgOnsetLabel = formatClockMinute(avgOnset.toInt()),
            avgWakeLabel = formatClockMinute(avgWake.toInt()),
            onsetStdDevMinutes = onsetSd.toInt(),
            wakeStdDevMinutes = wakeSd.toInt(),
            onsetRegularityLabel = regularityLabel(onsetSd),
            wakeRegularityLabel = regularityLabel(wakeSd)
        )
    }

    private fun stdDev(values: List<Int>, mean: Double): Double {
        if (values.isEmpty()) return 0.0
        val variance = values.sumOf { (it - mean) * (it - mean) } / values.size
        return sqrt(variance)
    }

    private fun regularityLabel(stdDevMinutes: Double): String = when {
        stdDevMinutes <= 30.0 -> "Regular"
        stdDevMinutes <= 60.0 -> "Fairly regular"
        else -> "Irregular"
    }

    fun sleepingHrStatus(bpm: Int?): String? = when {
        bpm == null -> null
        bpm < 40 -> "Low"
        bpm > 100 -> "High"
        else -> "Normal"
    }

    fun spo2Status(value: Int?): String? = when {
        value == null -> null
        value >= 95 -> "Normal"
        value >= 90 -> "Low"
        else -> "Very low"
    }

    fun breathingStatus(rate: Int?): String? = when {
        rate == null -> null
        rate in 12..20 -> "Normal"
        rate in 9..24 -> "Watch"
        else -> "Out of range"
    }

    /** Bit i (0..23) marks whether hour i had a standing/break activity. */
    fun standingHours(bitmap: Int?): List<Boolean> {
        if (bitmap == null) return List(24) { false }
        return List(24) { hour -> (bitmap shr hour) and 1 == 1 }
    }

    fun standingHourCount(bitmap: Int?, liveHours: Int?): Int? {
        if (bitmap != null) return standingHours(bitmap).count { it }
        return liveHours
    }

    fun hrStatsFromSamples(samples: List<HealthSample>): RangeVitalStats {
        val hrs = samples.mapNotNull { it.heartRate?.takeIf { hr -> hr in 25..240 } }
        if (hrs.isEmpty()) return RangeVitalStats()
        return RangeVitalStats(
            min = hrs.minOrNull(),
            max = hrs.maxOrNull(),
            avg = hrs.average().toInt(),
            daysWithData = 1
        )
    }

    fun hrStatsFromDays(days: List<DailyHealth>): RangeVitalStats {
        val valid = days.filter {
            it.minHr != null || it.maxHr != null || it.avgHr != null || it.restingHr != null
        }
        if (valid.isEmpty()) return RangeVitalStats()
        val mins = valid.mapNotNull { it.minHr }
        val maxs = valid.mapNotNull { it.maxHr }
        val avgs = valid.mapNotNull { it.avgHr }
        val restings = valid.mapNotNull { it.restingHr }
        return RangeVitalStats(
            min = mins.minOrNull(),
            max = maxs.maxOrNull(),
            avg = avgs.takeIf { it.isNotEmpty() }?.average()?.toInt(),
            resting = restings.takeIf { it.isNotEmpty() }?.average()?.toInt(),
            daysWithData = valid.size
        )
    }

    fun spo2StatsFromSamples(samples: List<HealthSample>): RangeVitalStats {
        val values = samples.mapNotNull { it.spo2?.takeIf { v -> v in 70..100 } }
        if (values.isEmpty()) return RangeVitalStats()
        return RangeVitalStats(
            min = values.minOrNull(),
            max = values.maxOrNull(),
            avg = values.average().toInt(),
            daysWithData = 1
        )
    }

    fun spo2StatsFromDays(days: List<DailyHealth>): RangeVitalStats {
        val valid = days.filter { it.spo2Avg != null || it.spo2Min != null || it.spo2Max != null }
        if (valid.isEmpty()) return RangeVitalStats()
        return RangeVitalStats(
            min = valid.mapNotNull { it.spo2Min }.minOrNull(),
            max = valid.mapNotNull { it.spo2Max }.maxOrNull(),
            avg = valid.mapNotNull { it.spo2Avg }.takeIf { it.isNotEmpty() }?.average()?.toInt(),
            daysWithData = valid.size
        )
    }

    fun stressStatsFromDays(days: List<DailyHealth>): RangeVitalStats {
        val valid = days.filter { it.stressAvg != null || it.stressMin != null || it.stressMax != null }
        if (valid.isEmpty()) return RangeVitalStats()
        return RangeVitalStats(
            min = valid.mapNotNull { it.stressMin }.minOrNull(),
            max = valid.mapNotNull { it.stressMax }.maxOrNull(),
            avg = valid.mapNotNull { it.stressAvg }.takeIf { it.isNotEmpty() }?.average()?.toInt(),
            daysWithData = valid.size
        )
    }

    fun activityTotals(days: List<DailyHealth>): ActivityTotals {
        val valid = days.filter {
            it.steps != null || it.activeCalories != null || it.distanceMeters != null ||
                it.activeMinutes != null || it.standingHoursBitmap != null || it.liveStandingHours != null
        }
        if (valid.isEmpty()) return ActivityTotals()
        val stepDays = valid.mapNotNull { it.steps }
        val kcalDays = valid.mapNotNull { it.activeCalories }
        val standingDays = valid.mapNotNull { standingHourCount(it.standingHoursBitmap, it.liveStandingHours) }
        return ActivityTotals(
            daysWithData = valid.size,
            stepsTotal = stepDays.sum(),
            stepsAvg = stepDays.takeIf { it.isNotEmpty() }?.average()?.toInt(),
            activeKcalTotal = kcalDays.sum(),
            activeKcalAvg = kcalDays.takeIf { it.isNotEmpty() }?.average()?.toInt(),
            distanceMetersTotal = valid.mapNotNull { it.distanceMeters }.sum(),
            activeMinutesTotal = valid.mapNotNull { it.activeMinutes }.sum(),
            standingHoursTotal = standingDays.sum(),
            standingHoursAvg = standingDays.takeIf { it.isNotEmpty() }?.average()?.toInt()
        )
    }

    /** Aggregate sleep stats across nights (null fields when no night has the value). */
    fun averageSleepHr(nights: List<SleepSession>): Int? =
        nights.mapNotNull { it.avgSleepingHr }.averageOrNullInt()

    fun averageSleepSpo2(nights: List<SleepSession>): Int? =
        nights.mapNotNull { it.spo2Avg }.averageOrNullInt()

    fun averageRespiratoryRate(nights: List<SleepSession>): Int? =
        nights.mapNotNull { it.avgRespiratoryRate }.averageOrNullInt()

    fun averageHrv(nights: List<SleepSession>): Float? =
        nights.mapNotNull { it.hrvRmssdMs }.takeIf { it.isNotEmpty() }?.average()?.toFloat()

    fun averageSnore(nights: List<SleepSession>): Float? =
        nights.mapNotNull { it.snoreAvg }.takeIf { it.isNotEmpty() }?.average()?.toFloat()

    fun averageSleepDuration(nights: List<SleepSession>): Int? =
        nights.filter { it.totalMinutes > 0 }.map { it.totalMinutes }.takeIf { it.isNotEmpty() }?.average()?.toInt()

    /** Groups all sleep sessions (night sleep + naps) by their local date, ordered by start time. */
    fun sleepSessionsByDate(sessions: List<SleepSession>): Map<String, List<SleepSession>> =
        sessions.groupBy { it.dateIso }.mapValues { (_, list) -> list.sortedBy { it.startMs } }

    /**
     * One representative overnight session per date: the longest session. Used for bedtime/wake-up
     * timing and regularity, where a daytime nap must not shift the night's wake time.
     */
    fun primarySleepSessionsByDate(sessions: List<SleepSession>): Map<String, SleepSession> =
        sleepSessionsByDate(sessions).mapValues { (_, list) ->
            list.maxByOrNull { it.totalMinutes } ?: list.first()
        }

    /** One combined daily summary per date so naps count toward the day's total sleep and stages. */
    fun dailySleepSummaries(sessions: List<SleepSession>): List<SleepSession> =
        sleepSessionsByDate(sessions)
            .mapNotNull { (dateIso, list) -> combineSleepSessions(dateIso, list) }
            .sortedBy { it.dateIso }

    /**
     * Combines multiple sleep sessions recorded on the same date (e.g. overnight sleep + a nap)
     * into one daily summary. Stage minutes and durations are summed; point-in-time health fields
     * are duration-weighted averages with min/max preserved.
     */
    fun combineSleepSessions(dateIso: String, sessions: List<SleepSession>): SleepSession? {
        if (sessions.isEmpty()) return null
        if (sessions.size == 1) return sessions.first().copy(dateIso = dateIso)
        val sorted = sessions.sortedBy { it.startMs }

        fun sumInt(selector: (SleepSession) -> Int?): Int? =
            sorted.mapNotNull(selector).takeIf { it.isNotEmpty() }?.sum()

        fun weightedInt(selector: (SleepSession) -> Int?): Int? {
            val values = sorted.mapNotNull { s ->
                selector(s)?.let { v -> s.totalMinutes.coerceAtLeast(1) to v }
            }
            if (values.isEmpty()) return null
            val weight = values.sumOf { it.first }.coerceAtLeast(1)
            return (values.sumOf { it.first.toDouble() * it.second } / weight).toInt()
        }

        fun weightedFloat(selector: (SleepSession) -> Float?): Float? {
            val values = sorted.mapNotNull { s ->
                selector(s)?.let { v -> s.totalMinutes.coerceAtLeast(1) to v }
            }
            if (values.isEmpty()) return null
            val weight = values.sumOf { it.first }.coerceAtLeast(1)
            return (values.sumOf { it.first.toDouble() * it.second } / weight).toFloat()
        }

        val finalizedValues = sorted.mapNotNull { it.isFinalized }
        return SleepSession(
            startMs = sorted.minOf { it.startMs },
            endMs = sorted.maxOf { it.endMs },
            dateIso = dateIso,
            totalMinutes = sorted.sumOf { it.totalMinutes.coerceAtLeast(0) },
            deepMinutes = sumInt { it.deepMinutes },
            lightMinutes = sumInt { it.lightMinutes },
            remMinutes = sumInt { it.remMinutes },
            awakeMinutes = sumInt { it.awakeMinutes },
            inBedMinutes = sumInt { it.inBedMinutes },
            avgSleepingHr = weightedInt { it.avgSleepingHr },
            minSleepingHr = sorted.mapNotNull { it.minSleepingHr }.minOrNull(),
            maxSleepingHr = sorted.mapNotNull { it.maxSleepingHr }.maxOrNull(),
            spo2Avg = weightedInt { it.spo2Avg },
            spo2Min = sorted.mapNotNull { it.spo2Min }.minOrNull(),
            spo2Max = sorted.mapNotNull { it.spo2Max }.maxOrNull(),
            avgRespiratoryRate = weightedInt { it.avgRespiratoryRate },
            hrvRmssdMs = weightedFloat { it.hrvRmssdMs },
            snoreAvg = weightedFloat { it.snoreAvg },
            sleepQuality = weightedInt { it.sleepQuality },
            wakeUps = sumInt { it.wakeUps },
            isFinalized = if (finalizedValues.isEmpty()) null else finalizedValues.all { it },
            modelVersion = if (sorted.none { it.modelVersion != null }) null else {
                sorted.map { it.modelVersion ?: "watch-provided" }.distinct().sorted().joinToString("+")
            }
        )
    }
}

private fun List<Int>.averageOrNullInt(): Int? =
    if (isEmpty()) null else average().toInt()
