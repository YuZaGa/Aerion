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
    val completedKm: Double = 0.0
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
}
