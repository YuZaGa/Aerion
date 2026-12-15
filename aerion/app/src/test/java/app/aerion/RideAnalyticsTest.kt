package app.aerion

import app.aerion.data.CyclingSession
import app.aerion.data.HrSample
import app.aerion.data.RideAnalytics
import app.aerion.data.SleepEntry
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class RideAnalyticsTest {
    @Test
    fun smoothedBpm_averagesLastWindow() {
        assertEquals(130, RideAnalytics.smoothedBpm(listOf(100, 110, 128, 130, 132), window = 3))
    }

    @Test
    fun cardiacDrift_computesPositiveDrift() {
        val samples = listOf(120, 120, 120, 120, 120, 132, 132, 132, 132, 132)
        val drift = RideAnalytics.computeCardiacDriftPercent(samples)
        assertNotNull(drift)
        assertEquals(10.0f, drift!!, 0.01f)
    }

    @Test
    fun trimpAndKarvonen_produceExpectedRanges() {
        val trimp = RideAnalytics.computeEstimatedTrimp(
            timeBelowSeconds = 300,   // 5m * 1.0 = 5
            timeInTargetSeconds = 1200, // 20m * 2.0 = 40
            timeAboveSeconds = 120    // 2m * 3.5 = 7
        )
        assertEquals(52.0f, trimp, 0.01f)

        val zone2 = RideAnalytics.computeKarvonenZone2(restingHr = 65, maxHr = 190)
        assertEquals(140..153, zone2)
    }

    @Test
    fun sleepEfficiency_andCsvExport() {
        val sleep = SleepEntry(
            dateIso = "2026-12-15",
            startMs = 0L,
            endMs = 0L,
            durationMinutes = 344,
            timeInBedMinutes = 344,
            avgSleepingHr = 65
        )
        assertEquals(100, sleep.efficiencyPercent)

        val session = CyclingSession(
            startedAtMs = 1000L,
            endedAtMs = 2000L,
            durationSeconds = 60,
            targetLow = 120,
            targetHigh = 140,
            timeBelowSeconds = 0,
            timeInTargetSeconds = 60,
            timeAboveSeconds = 0,
            avgHr = 128,
            minHr = 125,
            maxHr = 132,
            samples = listOf(HrSample(1000L, 125, 0), HrSample(2000L, 132, 2))
        )
        val csv = RideAnalytics.sessionToCsv(session)
        assertTrue(csv.contains("timestamp_ms,bpm,steps"))
        assertTrue(csv.contains("1000,125,0"))
    }
}
