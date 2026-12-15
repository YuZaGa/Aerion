package app.aerion.data

data class HrSample(
    val timestampMs: Long,
    val bpm: Int,
    val steps: Int = 0
)

data class CyclingSession(
    val id: Long = 0,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val durationSeconds: Int,
    val targetLow: Int,
    val targetHigh: Int,
    val timeBelowSeconds: Int,
    val timeInTargetSeconds: Int,
    val timeAboveSeconds: Int,
    val avgHr: Int,
    val minHr: Int,
    val maxHr: Int,
    val hrr60s: Int? = null,
    val cardiacDriftPercent: Float? = null,
    val trimp: Float = 0f,
    val rpe: Int? = null,
    val talkTest: String? = null,
    val notes: String = "",
    val resistanceLabel: String? = null,
    val samples: List<HrSample> = emptyList()
)

data class DailyCheckIn(
    val dateIso: String,
    val restedScore: Int,   // 1..5
    val energyScore: Int,   // 1..5
    val fatigueNote: String = ""
)

data class SleepEntry(
    val dateIso: String,
    val startMs: Long,
    val endMs: Long,
    val durationMinutes: Int,
    val timeInBedMinutes: Int,
    val avgSleepingHr: Int? = null,
    val wakeUps: Int = 0
) {
    val efficiencyPercent: Int
        get() = if (timeInBedMinutes <= 0) 0 else ((durationMinutes * 100f) / timeInBedMinutes).toInt().coerceIn(0, 100)
}
