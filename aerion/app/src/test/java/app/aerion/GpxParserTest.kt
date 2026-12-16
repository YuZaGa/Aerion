package app.aerion

import app.aerion.data.BikeTelemetryEstimator
import app.aerion.data.GpxParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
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
    fun parseGpx_decodesXmlEntitiesAndHandlesNamespace() {
        val xml = """
            <?xml version="1.0" encoding="UTF-8"?>
            <gpx xmlns="http://www.topografix.com/GPX/1/1" version="1.1">
              <trk>
                <name>Patna -&gt; Zoo &amp; Back</name>
                <trkseg>
                  <trkpt lat="25.5710" lon="85.0745"><ele>55.75</ele></trkpt>
                  <trkpt lat="25.5800" lon="85.0745"><ele>60.00</ele></trkpt>
                </trkseg>
              </trk>
            </gpx>
        """.trimIndent()

        val journey = GpxParser.parse(xml)
        assertNotNull(journey)
        assertEquals("Patna -> Zoo & Back", journey!!.name)
        assertEquals(2, journey.points.size)
        assertTrue(journey.hasElevation)
    }

    @Test
    fun parseGpx_selfClosingPointsWithoutElevation() {
        val xml = """
            <gpx><trk><name>Flat Loop</name><trkseg>
              <trkpt lat='25.5710' lon='85.0745'/>
              <trkpt lat='25.5720' lon='85.0745'/>
              <trkpt lat='25.5730' lon='85.0745'/>
            </trkseg></trk></gpx>
        """.trimIndent()

        val journey = GpxParser.parse(xml)
        assertNotNull(journey)
        assertEquals("Flat Loop", journey!!.name)
        assertEquals(3, journey.points.size)
        assertFalse(journey.hasElevation)
        assertEquals(0.0, journey.points.last().gradePercent, 0.0001)
    }

    @Test
    fun parseGpx_rejectsTrackWithFewerThanTwoPoints() {
        val xml = """<gpx><trk><name>One</name><trkseg><trkpt lat="1" lon="1"/></trkseg></trk></gpx>"""
        assertNull(GpxParser.parse(xml))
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

        // Long-duration math must not overflow Int multiplication.
        assertEquals(
            168_952_342,
            BikeTelemetryEstimator.estimateKcal(avgWatts = 94, durationSeconds = 1_797_365_345)
        )

        // Steep climb while in target -> suggest higher resistance
        val climbRec = BikeTelemetryEstimator.recommendResistance(3, 4.5, 128, 120, 140)
        assertEquals(6, climbRec)

        // Above target -> suggest dropping resistance
        val highHrRec = BikeTelemetryEstimator.recommendResistance(5, 2.0, 148, 120, 140)
        assertEquals(3, highHrRec)
    }
}
