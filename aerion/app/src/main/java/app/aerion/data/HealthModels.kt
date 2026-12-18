package app.aerion.data

data class DailyHealth(
    val dateIso: String,
    val timestampMs: Long,
    val steps: Int? = null,
    val activeCalories: Int? = null,
    val totalCalories: Int? = null,
    val distanceMeters: Int? = null,
    val restingHr: Int? = null,
    val minHr: Int? = null,
    val maxHr: Int? = null,
    val avgHr: Int? = null,
    val stressAvg: Int? = null,
    val stressMax: Int? = null,
    val stressMin: Int? = null,
    val spo2Avg: Int? = null,
    val spo2Min: Int? = null,
    val spo2Max: Int? = null,
    val activeMinutes: Int? = null,
    val hrMaxTsMs: Long? = null,
    val hrMinTsMs: Long? = null,
    val spo2MaxTsMs: Long? = null,
    val spo2MinTsMs: Long? = null,
    val standingHoursBitmap: Int? = null,
    val recoveryHours: Int? = null,
    val trainingLoadDay: Int? = null,
    val trainingLoadWeek: Int? = null,
    val trainingLoadLevel: Int? = null,
    val vitalityCurrent: Int? = null,
    val vitalityLight: Int? = null,
    val vitalityModerate: Int? = null,
    val vitalityHigh: Int? = null,
    val liveCalories: Int? = null,
    val liveStandingHours: Int? = null,
    val updatedAtMs: Long = System.currentTimeMillis(),
    val source: String? = null
)

data class HealthSample(
    val timestampMs: Long,
    val steps: Int? = null,
    val activeCalories: Int? = null,
    val distanceCm: Int? = null,
    val heartRate: Int? = null,
    val stress: Int? = null,
    val spo2: Int? = null,
    val energy: Int? = null
)

enum class ManualSampleType(val code: Int, val label: String) {
    HEART_RATE(1, "Heart rate"),
    SPO2(2, "SpO2"),
    STRESS(3, "Stress"),
    TEMPERATURE(4, "Skin temperature");

    companion object {
        fun fromCode(code: Int): ManualSampleType? = entries.firstOrNull { it.code == code }
    }
}

data class ManualSample(
    val timestampMs: Long,
    val typeCode: Int,
    val value: Int
) {
    val type: ManualSampleType? get() = ManualSampleType.fromCode(typeCode)
}

data class SleepStageSample(
    val timestampMs: Long,
    val stage: Int
)

data class SleepSession(
    val startMs: Long,
    val endMs: Long,
    val dateIso: String,
    val totalMinutes: Int,
    val deepMinutes: Int? = null,
    val lightMinutes: Int? = null,
    val remMinutes: Int? = null,
    val awakeMinutes: Int? = null,
    val inBedMinutes: Int? = null,
    val avgSleepingHr: Int? = null,
    val minSleepingHr: Int? = null,
    val maxSleepingHr: Int? = null,
    val spo2Avg: Int? = null,
    val spo2Min: Int? = null,
    val spo2Max: Int? = null,
    val avgRespiratoryRate: Int? = null,
    val hrvRmssdMs: Float? = null,
    val snoreAvg: Float? = null,
    val sleepQuality: Int? = null,
    val wakeUps: Int? = null,
    /** For Xiaomi sleep detail files: true once the watch marked the night as finished (isSleepFinish). */
    val isFinalized: Boolean? = null,
    /** Estimator version that generated the stages for this session, e.g. "aerion-sleep-v1.2". Null for watch-provided stages. */
    val modelVersion: String? = null
) {
    val efficiencyPercent: Int?
        get() {
            val inBed = (inBedMinutes ?: 0).takeIf { it > 0 } ?: return null
            return ((totalMinutes * 100f) / inBed).toInt().coerceIn(0, 100)
        }
}

data class WatchGpsPoint(
    val timestampMs: Long,
    val latitude: Double,
    val longitude: Double,
    val altitude: Double? = null,
    val speedMps: Float? = null
)

data class WorkoutDetailSample(
    val timestampMs: Long,
    val hr: Int? = null,
    val cadence: Int? = null,
    val speedMps: Float? = null,
    val altitude: Float? = null
)

data class WatchWorkout(
    val startMs: Long,
    val endMs: Long = startMs,
    val subtypeCode: Int = 0,
    val version: Int = 0,
    val activityName: String = "Workout",
    val activeSeconds: Int? = null,
    val calories: Int? = null,
    val avgHr: Int? = null,
    val maxHr: Int? = null,
    val minHr: Int? = null,
    val distanceMeters: Int? = null,
    val steps: Int? = null,
    val trainingEffect: Float? = null,
    val gpsPoints: List<WatchGpsPoint> = emptyList(),
    val detailSamples: List<WorkoutDetailSample> = emptyList(),
    val rawFile: String? = null
)

data class SleepStageRecord(
    val sessionStartMs: Long,
    val timestampMs: Long,
    val stage: Int
)

/** Flattened health view used by Compose screens. */
data class HealthDashboardState(
    val today: DailyHealth? = null,
    val lastSleep: SleepSession? = null,
    val latestSleepStages: List<SleepStageSample> = emptyList(),
    val recentDays: List<DailyHealth> = emptyList(),
    val todaySamples: List<HealthSample> = emptyList(),
    val recentSleep: List<SleepSession> = emptyList(),
    val recentManualSamples: List<ManualSample> = emptyList()
)

object HealthFormat {
    fun formatMinutes(minutes: Int?): String {
        if (minutes == null || minutes <= 0) return "--"
        val h = minutes / 60
        val m = minutes % 60
        return if (h > 0) "${h}h ${m.toString().padStart(2, '0')}m" else "${m}m"
    }

    /** Formats a measured duration where zero is meaningful (e.g. 0m awake), not missing. */
    fun formatMinutesOrZero(minutes: Int?): String {
        if (minutes == null) return "--"
        if (minutes <= 0) return "0m"
        return formatMinutes(minutes)
    }

    fun formatDistance(meters: Int?): String {
        if (meters == null || meters <= 0) return "--"
        return "%.2f km".format(meters / 1000.0)
    }

    fun stressLabel(value: Int?): String =
        if (value == null) "--" else StressCategory.fromValue(value).label

    fun sleepQualityLabel(efficiency: Int?): String = when {
        efficiency == null -> "--"
        efficiency >= 90 -> "Excellent"
        efficiency >= 80 -> "Good"
        efficiency >= 70 -> "Fair"
        else -> "Poor"
    }
}
