package app.aerion.data

import org.json.JSONArray
import org.json.JSONObject
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Deterministic local insight layer + compact coach snapshot.
 * No network or AI is involved: this only computes measured baselines,
 * trends, coverage flags and non-medical observations from local tables.
 */
data class CoachSnapshot(
    val generatedAtMs: Long,
    val coverageDays: Int,
    val coverageNights: Int,
    val rideCount: Int,
    val restingHr7: Int?,
    val restingHr28: Int?,
    val restingHrPrev7: Int?,
    val restingHrTrendBpm: Int?,
    val avgHr7: Int?,
    val stress7: Int?,
    val steps7Avg: Int?,
    val activeKcal7Avg: Int?,
    val standingHours7Avg: Int?,
    val spo27: Int?,
    val sleepMinutes7Avg: Int?,
    val sleepMinutes28Avg: Int?,
    val sleepEfficiency7: Int?,
    val sleepingHr7: Int?,
    val hrv7: Float?,
    val sleepRegularityLabel: String?,
    val sleepOnsetStdDevMinutes: Int?,
    val ridesLast7: Int,
    val rideMinutes7: Int,
    val rideTrimp7: Int?,
    val rideTrimpPrev7: Int?,
    val insights: List<String>
)

object HealthCoach {
    private fun avgInt(values: List<Int?>): Int? {
        val valid = values.filterNotNull()
        return if (valid.isEmpty()) null else valid.average().roundToInt()
    }

    private fun avgFloat(values: List<Float?>): Float? {
        val valid = values.filterNotNull()
        return if (valid.isEmpty()) null else valid.average().toFloat()
    }

    fun build(
        nowMs: Long = System.currentTimeMillis(),
        days: List<DailyHealth>,
        sleeps: List<SleepSession>,
        rides: List<CyclingSession>
    ): CoachSnapshot {
        val daily = days.sortedBy { it.dateIso }
        val last7Days = daily.takeLast(7)
        val prev7Days = daily.dropLast(7).takeLast(7)
        val last28Days = daily.takeLast(28)
        val sleepsByEnd = sleeps.sortedBy { it.endMs }
        val last7Sleeps = sleepsByEnd.takeLast(7)
        val last28Sleeps = sleepsByEnd.takeLast(28)
        val primaryNights = HealthInsights.primarySleepSessionsByDate(sleeps).values.sortedBy { it.endMs }
        val sevenDaysAgo = nowMs - 7L * 24 * 60 * 60 * 1000
        val fourteenDaysAgo = nowMs - 14L * 24 * 60 * 60 * 1000
        val rides7 = rides.filter { it.startedAtMs >= sevenDaysAgo }
        val ridesPrev7 = rides.filter { it.startedAtMs in fourteenDaysAgo until sevenDaysAgo }

        val resting7 = avgInt(last7Days.map { it.restingHr })
        val restingPrev = avgInt(prev7Days.map { it.restingHr })
        val resting28 = avgInt(last28Days.map { it.restingHr })
        val restingTrend = if (resting7 != null && restingPrev != null) resting7 - restingPrev else null
        val stress7 = avgInt(last7Days.map { it.stressAvg })
        val steps7 = avgInt(last7Days.map { it.steps })
        val spo27 = avgInt(last7Days.map { it.spo2Avg })
        val sleepAvg7 = HealthInsights.averageSleepDuration(last7Sleeps)
        val sleepAvg28 = HealthInsights.averageSleepDuration(last28Sleeps)
        val sleepEff7 = avgInt(last7Sleeps.map { it.efficiencyPercent })
        val sleepingHr7 = HealthInsights.averageSleepHr(last7Sleeps)
        val hrv7 = HealthInsights.averageHrv(last7Sleeps)
        val regularity = HealthInsights.sleepRegularity(primaryNights.takeLast(7))
        val rideTrimp7 = if (rides7.isEmpty()) null else rides7.sumOf { it.trimp.toDouble() }.roundToInt()
        val rideTrimpPrev = if (ridesPrev7.isEmpty()) null else ridesPrev7.sumOf { it.trimp.toDouble() }.roundToInt()

        val insights = ArrayList<String>()
        val coverageDays = daily.count { d ->
            d.steps != null || d.avgHr != null || d.restingHr != null || d.stressAvg != null || d.spo2Avg != null
        }
        if (coverageDays == 0 && sleepsByEnd.isEmpty()) {
            insights.add("No synced health data yet — sync the watch and wear it overnight for sleep insights.")
        } else if (coverageDays < 3 || sleepsByEnd.isEmpty()) {
            insights.add("Data coverage is still thin: $coverageDays daily summaries and ${sleepsByEnd.size} sleep nights stored.")
        }
        if (restingTrend != null && abs(restingTrend) >= 5) {
            insights.add(
                "Resting HR ${if (restingTrend > 0) "up" else "down"} ${abs(restingTrend)} bpm vs the prior week " +
                    "($resting7 vs $restingPrev bpm, measured)."
            )
        }
        if (sleepAvg7 != null && sleepAvg7 < 420 && last7Sleeps.size >= 2) {
            insights.add("Average sleep ${HealthFormat.formatMinutes(sleepAvg7)} across ${last7Sleeps.size} nights — below the 7–9h adult reference.")
        }
        if (regularity != null && regularity.onsetRegularityLabel != "Regular") {
            insights.add("Sleep onset is ${regularity.onsetRegularityLabel.lowercase(Locale.getDefault())}: bedtime varies ±${regularity.onsetStdDevMinutes} min around ${regularity.avgOnsetLabel}.")
        }
        if (stress7 != null && stress7 >= 60) {
            insights.add("7-day average stress is $stress7/100 (${HealthFormat.stressLabel(stress7)} watch band).")
        }
        if (rideTrimp7 != null && rideTrimpPrev != null && rideTrimpPrev > 0) {
            val change = ((rideTrimp7 - rideTrimpPrev) * 100f / rideTrimpPrev).roundToInt()
            if (abs(change) >= 30) {
                insights.add("Ride load ${if (change > 0) "up" else "down"} ${abs(change)}% vs the prior week (estimated TRIMP $rideTrimp7 vs $rideTrimpPrev).")
            }
        }
        if (sleepingHr7 != null && sleepingHr7 > 100) {
            insights.add("Average sleeping HR is ${sleepingHr7} bpm — above the usual 40–100 bpm range on watch measurements.")
        }
        if (spo27 != null && spo27 < 95) {
            insights.add("7-day average SpO2 is $spo27% (below 95% watch reference).")
        }
        if (steps7 != null && last7Days.size >= 2) {
            insights.add("Average steps ${steps7}/day over ${last7Days.size} measured days; ${rideMinutesText(rides7)} of rides this week.")
        }
        if (insights.isEmpty()) {
            insights.add("Measured baselines look stable across the available ${last7Days.size} days.")
        }

        return CoachSnapshot(
            generatedAtMs = nowMs,
            coverageDays = coverageDays,
            coverageNights = sleepsByEnd.size,
            rideCount = rides.size,
            restingHr7 = resting7,
            restingHr28 = resting28,
            restingHrPrev7 = restingPrev,
            restingHrTrendBpm = restingTrend,
            avgHr7 = avgInt(last7Days.map { it.avgHr }),
            stress7 = stress7,
            steps7Avg = steps7,
            activeKcal7Avg = avgInt(last7Days.map { it.activeCalories }),
            standingHours7Avg = avgInt(last7Days.map { HealthInsights.standingHourCount(it.standingHoursBitmap, it.liveStandingHours) }),
            spo27 = spo27,
            sleepMinutes7Avg = sleepAvg7,
            sleepMinutes28Avg = sleepAvg28,
            sleepEfficiency7 = sleepEff7,
            sleepingHr7 = sleepingHr7,
            hrv7 = hrv7,
            sleepRegularityLabel = regularity?.onsetRegularityLabel,
            sleepOnsetStdDevMinutes = regularity?.onsetStdDevMinutes,
            ridesLast7 = rides7.size,
            rideMinutes7 = rides7.sumOf { it.durationSeconds } / 60,
            rideTrimp7 = rideTrimp7,
            rideTrimpPrev7 = rideTrimpPrev,
            insights = insights
        )
    }

    private fun rideMinutesText(rides: List<CyclingSession>): String =
        "${rides.sumOf { it.durationSeconds } / 60} min"

    fun toJson(snapshot: CoachSnapshot): JSONObject = JSONObject().apply {
        put("schema", "aerion-coach-snapshot-v1")
        put("generatedAt", SimpleDateFormat("yyyy-MM-dd'T'HH:mm:ssZ", Locale.US).format(Date(snapshot.generatedAtMs)))
        put("generatedAtMs", snapshot.generatedAtMs)
        put("note", "Measured watch/ride data and deterministic derived baselines only; not medical advice.")
        put(
            "coverage",
            JSONObject().apply {
                put("daysWithDailyHealth", snapshot.coverageDays)
                put("nightsWithSleep", snapshot.coverageNights)
                put("rideSessions", snapshot.rideCount)
            }
        )
        put(
            "last7Days",
            JSONObject().apply {
                putOrNull("restingHrAvg", snapshot.restingHr7)
                putOrNull("avgHrAvg", snapshot.avgHr7)
                putOrNull("stressAvg", snapshot.stress7)
                putOrNull("stepsAvg", snapshot.steps7Avg)
                putOrNull("activeKcalAvg", snapshot.activeKcal7Avg)
                putOrNull("standingHoursAvg", snapshot.standingHours7Avg)
                putOrNull("spo2Avg", snapshot.spo27)
                putOrNull("sleepMinutesAvg", snapshot.sleepMinutes7Avg)
                putOrNull("sleepEfficiencyAvg", snapshot.sleepEfficiency7)
                putOrNull("sleepingHrAvg", snapshot.sleepingHr7)
                putOrNull("hrvRmssdAvgMs", snapshot.hrv7?.toDouble())
                putOrNull("sleepRegularity", snapshot.sleepRegularityLabel)
                putOrNull("sleepOnsetStdDevMinutes", snapshot.sleepOnsetStdDevMinutes)
                put("rides", snapshot.ridesLast7)
                put("rideMinutes", snapshot.rideMinutes7)
                putOrNull("rideTrimp", snapshot.rideTrimp7)
            }
        )
        put(
            "last28Days",
            JSONObject().apply {
                putOrNull("restingHrAvg", snapshot.restingHr28)
                putOrNull("sleepMinutesAvg", snapshot.sleepMinutes28Avg)
            }
        )
        put(
            "comparisons",
            JSONObject().apply {
                putOrNull("restingHrPrior7Avg", snapshot.restingHrPrev7)
                putOrNull("restingHrChangeBpm", snapshot.restingHrTrendBpm)
                putOrNull("rideTrimpPrior7", snapshot.rideTrimpPrev7)
            }
        )
        put(
            "insights",
            JSONArray().apply {
                snapshot.insights.forEach { put(it) }
            }
        )
    }

    private fun JSONObject.putOrNull(key: String, value: Any?) {
        put(key, value ?: JSONObject.NULL)
    }
}
