package app.aerion

import app.aerion.data.BikeTelemetryEstimator
import app.aerion.data.GpxParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class GpxParserTest {
    @Test
    fun parseValidGpx_computesDistanceAndGrade() {
        val xml = """
            <gpx><trk><name>Morning Climb</name><trkseg>
                <trkpt lat="44.000" lon="-73.400"><ele>100</ele></trkpt>
                <trkpt lat="44.009" lon="-73.400"><ele>120</ele></trkpt>
                <trkpt lat="44.018" lon="-73.400"><ele>150</ele></trkpt>
            </trkseg></trk></gpx>
        """.trimIndent()

        val journey = GpxParser.parse(xml)
        assertNotNull(journey)
        assertEquals("Morning Climb", journey!!.name)
        assertEquals(3, journey.points.size)
        assertTrue(journey.totalKm > 1.8 && journey.totalKm < 2.2)
        assertTrue(journey.points.last().gradePercent > 1.5)
    }

    @Test
    fun estimator_increasesWithResistanceAndCadence() {
        val low = BikeTelemetryEstimator.estimateWatts(resistanceLevel = 2, cadenceRpm = 70)
        val high = BikeTelemetryEstimator.estimateWatts(resistanceLevel = 6, cadenceRpm = 85)
        assertTrue(high > low)
    }

    @Test
    fun kcalAndCoaching_behaveSensibly() {
        val kcal = BikeTelemetryEstimator.estimateKcal(avgWatts = 120, durationSeconds = 1800)
        assertEquals(216, kcal)

        // Steep climb while in target -> suggest higher resistance
        val climbRec = BikeTelemetryEstimator.recommendResistance(3, 4.5, 128, 120, 140)
        assertEquals(6, climbRec)

        // Above target -> suggest dropping resistance
        val highHrRec = BikeTelemetryEstimator.recommendResistance(5, 2.0, 148, 120, 140)
        assertEquals(3, highHrRec)
    }
}
