package app.aerion.data

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Lightweight, zero-dependency GPX track parser for offline Virtual Journeys.
 */
object GpxParser {
    private val TRKPT_REGEX = Regex(
        """<trkpt\s+lat="([^"]+)"\s+lon="([^"]+)"[^>]*>(.*?)</trkpt>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE)
    )
    private val ELE_REGEX = Regex("""<ele>([^<]+)</ele>""", RegexOption.IGNORE_CASE)
    private val NAME_REGEX = Regex("""<name>([^<]+)</name>""", RegexOption.IGNORE_CASE)

    fun parse(gpxXml: String, fallbackName: String = "Imported Journey"): VirtualJourney? {
        val name = NAME_REGEX.find(gpxXml)?.groupValues?.get(1)?.trim().orEmpty()
            .ifBlank { fallbackName }

        val rawPoints = TRKPT_REGEX.findAll(gpxXml).mapNotNull { match ->
            val lat = match.groupValues[1].toDoubleOrNull() ?: return@mapNotNull null
            val lon = match.groupValues[2].toDoubleOrNull() ?: return@mapNotNull null
            val ele = ELE_REGEX.find(match.groupValues[3])?.groupValues?.get(1)?.toDoubleOrNull() ?: 0.0
            Triple(lat, lon, ele)
        }.toList()

        if (rawPoints.size < 2) return null

        val result = ArrayList<RoutePoint>(rawPoints.size)
        var totalKm = 0.0
        for (i in rawPoints.indices) {
            val (lat, lon, ele) = rawPoints[i]
            var grade = 0.0
            if (i > 0) {
                val (prevLat, prevLon, prevEle) = rawPoints[i - 1]
                val segKm = haversineKm(prevLat, prevLon, lat, lon)
                totalKm += segKm
                if (segKm > 0.005) {
                    grade = ((ele - prevEle) / (segKm * 1000.0)) * 100.0
                }
            }
            result.add(RoutePoint(lat, lon, ele, totalKm, grade.coerceIn(-20.0, 20.0)))
        }
        return VirtualJourney(name = name, points = result, totalKm = totalKm)
    }

    /** Built-in rolling coastal/hill sample journey so the Ride cockpit works out of the box. */
    fun sampleJourney(): VirtualJourney {
        val pts = mutableListOf<RoutePoint>()
        var km = 0.0
        val count = 40
        for (i in 0 until count) {
            val t = i.toDouble() / (count - 1)
            val lat = 44.0 + t * 0.28 + sin(t * Math.PI * 2.5) * 0.02
            val lon = -73.4 + cos(t * Math.PI * 1.8) * 0.04 + t * 0.08
            val ele = 90.0 + sin(t * Math.PI * 3.0) * 65.0 + t * 80.0
            val grade = if (i == 0) 0.0 else ((ele - pts.last().elevationM) / 1000.0) * 100.0
            if (i > 0) km += 1.0
            pts.add(RoutePoint(lat, lon, ele, km, grade.coerceIn(-12.0, 12.0)))
        }
        return VirtualJourney(name = "Demo Route", points = pts, totalKm = km)
    }

    private fun haversineKm(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val r = 6371.0
        val dLat = Math.toRadians(lat2 - lat1)
        val dLon = Math.toRadians(lon2 - lon1)
        val a = sin(dLat / 2) * sin(dLat / 2) +
            cos(Math.toRadians(lat1)) * cos(Math.toRadians(lat2)) *
            sin(dLon / 2) * sin(dLon / 2)
        return 2 * r * atan2(sqrt(a), sqrt(1 - a))
    }
}
