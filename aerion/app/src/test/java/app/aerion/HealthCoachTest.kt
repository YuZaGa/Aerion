package app.aerion

import app.aerion.data.CyclingSession
import app.aerion.data.DailyHealth
import app.aerion.data.HealthCoach
import app.aerion.data.SleepSession
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class HealthCoachTest {
    private fun day(offsetDays: Int, restingHr: Int, steps: Int = 5000, stress: Int = 40): DailyHealth {
        val base = 1765843200000L
        val ms = base - offsetDays * 86_400_000L
        val cal = java.util.Calendar.getInstance().apply { timeInMillis = ms }
        val iso = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US).format(cal.time)
        return DailyHealth(
            dateIso = iso,
            timestampMs = ms,
            steps = steps,
            activeCalories = 200,
            restingHr = restingHr,
            avgHr = restingHr + 20,
            stressAvg = stress,
            stressMin = stress - 10,
            stressMax = stress + 20,
            activeMinutes = 30
        )
    }

    @Test
    fun computesBaselinesAndInsights() {
        val now = 1765843200000L
        // Days are timestamped 0..13 days before base
        val days = (0..13).map { back ->
            if (back < 7) day(back, restingHr = 70, stress = 65, steps = 3000)
            else day(back, restingHr = 58, stress = 40, steps = 6000)
        }
        val start = now - 400 * 86_400_000L
        val sleeps = listOf(
            SleepSession(
                startMs = start,
                endMs = start + 300 * 60_000L,
                dateIso = "2026-12-14",
                totalMinutes = 300,
                deepMinutes = 90,
                lightMinutes = 150,
                remMinutes = 60,
                awakeMinutes = 10,
                inBedMinutes = 310,
                avgSleepingHr = 60
            ),
            SleepSession(
                startMs = start + 86_400_000L,
                endMs = start + 86_400_000L + 330 * 60_000L,
                dateIso = "2026-12-15",
                totalMinutes = 330,
                deepMinutes = 100,
                lightMinutes = 160,
                remMinutes = 70,
                awakeMinutes = 5,
                inBedMinutes = 340,
                avgSleepingHr = 102
            )
        )
        val rides = listOf(
            CyclingSession(
                startedAtMs = now - 2 * 86_400_000L,
                endedAtMs = now - 2 * 86_400_000L + 3600_000L,
                durationSeconds = 3600,
                targetLow = 120,
                targetHigh = 140,
                timeBelowSeconds = 600,
                timeInTargetSeconds = 2400,
                timeAboveSeconds = 600,
                avgHr = 130,
                minHr = 100,
                maxHr = 160,
                trimp = 120f
            )
        )
        val snap = HealthCoach.build(now, days, sleeps, rides)
        assertEquals(14, snap.coverageDays)
        assertEquals(2, snap.coverageNights)
        assertEquals(70, snap.restingHr7)
        assertEquals(58, snap.restingHrPrev7)
        assertEquals(12, snap.restingHrTrendBpm)
        assertEquals(315, snap.sleepMinutes7Avg)
        assertEquals("Regular", snap.sleepRegularityLabel)
        assertTrue(snap.insights.any { it.contains("Resting HR up 12 bpm") })
        assertTrue(snap.insights.any { it.contains("Average sleep 5h 15m") })
        assertTrue(snap.insights.any { it.contains("7-day average stress is 65/100") })
        assertTrue(snap.insights.any { it.contains("Average sleeping HR is 81 bpm") == false })
        assertTrue(snap.insights.any { it.contains("Ride load up") } == false)
    }

    @Test
    fun handlesEmptyDataGracefully() {
        val snap = HealthCoach.build(0L, emptyList(), emptyList(), emptyList())
        assertEquals(0, snap.coverageDays)
        assertEquals(0, snap.coverageNights)
        assertTrue(snap.insights.isNotEmpty())
        assertTrue(snap.insights.first().contains("No synced health data"))
    }
}
