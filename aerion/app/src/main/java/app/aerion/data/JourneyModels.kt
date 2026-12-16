package app.aerion.data

data class RoutePoint(
    val lat: Double,
    val lon: Double,
    val elevationM: Double,
    val cumulativeKm: Double,
    val gradePercent: Double = 0.0
)

data class VirtualJourney(
    val name: String,
    val points: List<RoutePoint>,
    val totalKm: Double,
    val completedKm: Double = 0.0,
    /** False for GPX files that do not contain elevation data. */
    val hasElevation: Boolean = false
) {
    val remainingKm: Double
        get() = (totalKm - completedKm).coerceAtLeast(0.0)

    val progressFraction: Float
        get() = if (totalKm <= 0.0) 0f else (completedKm / totalKm).toFloat().coerceIn(0f, 1f)

    fun pointAt(distanceKm: Double): RoutePoint? {
        if (points.isEmpty()) return null
        val target = distanceKm.coerceIn(0.0, totalKm)
        return points.minByOrNull { kotlin.math.abs(it.cumulativeKm - target) }
    }
}

/**
 * Estimated cycling telemetry for manual resistance (today) and future ESP32 Hall + knob sensors.
 * Always clearly distinguished from measured watch HR in the UI.
 */
object BikeTelemetryEstimator {
    fun estimateSpeedKmh(resistanceLevel: Int, cadenceRpm: Int?): Double {
        val level = resistanceLevel.coerceIn(1, 8)
        return if (cadenceRpm != null && cadenceRpm > 0) {
            (cadenceRpm * (0.24 + level * 0.025)).coerceIn(0.0, 55.0)
        } else {
            // Conservative steady-state estimate when riding with manual resistance before ESP32 is attached
            16.0 + level * 1.4
        }
    }

    fun estimateWatts(resistanceLevel: Int, cadenceRpm: Int?): Int {
        val level = resistanceLevel.coerceIn(1, 8)
        val rpm = cadenceRpm ?: 75
        return ((rpm * (0.7 + level * 0.28))).toInt().coerceIn(0, 800)
    }

    /** Estimated kcal burned from average watts & duration (assuming ~24% human cycling efficiency). */
    fun estimateKcal(avgWatts: Int, durationSeconds: Int): Int {
        if (avgWatts <= 0 || durationSeconds <= 0) return 0
        // Mechanical kJ ≈ kcal burned at ~24% gross efficiency (kJ / 4.184 / 0.24 ≈ kJ * 1.0).
        // Multiply in Long so long sessions cannot overflow Int math.
        return ((avgWatts.toLong() * durationSeconds.toLong()) / 1000.0)
            .coerceIn(0.0, Int.MAX_VALUE.toDouble())
            .toInt()
    }

    /**
     * Suggests a resistance level (1..8) combining current route grade % and live HR vs. target zone.
     */
    fun recommendResistance(
        currentLevel: Int,
        gradePercent: Double,
        heartRate: Int?,
        targetLow: Int,
        targetHigh: Int
    ): Int {
        val baseFromGrade = when {
            gradePercent >= 4.0 -> 6
            gradePercent >= 2.0 -> 5
            gradePercent >= 0.5 -> 4
            gradePercent <= -2.0 -> 2
            else -> 3
        }
        val hrAdjust = when {
            heartRate == null -> 0
            heartRate > targetHigh + 5 -> -2
            heartRate > targetHigh -> -1
            heartRate < targetLow - 15 -> +1
            else -> 0
        }
        return (baseFromGrade + hrAdjust).coerceIn(1, 8)
    }
}
