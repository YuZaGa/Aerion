package app.aerion

import app.aerion.data.DailyHealth
import app.aerion.data.HealthInsights
import app.aerion.data.HealthSample
import app.aerion.data.HrBand
import app.aerion.data.SleepSession
import app.aerion.data.SleepStageKind
import app.aerion.data.StressCategory
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Calendar

class HealthInsightsTest {
    @Test
    fun stressDistributionBucketsMeasuredSamples() {
        val samples = listOf(
            HealthSample(1, stress = 10),
            HealthSample(2, stress = 29),
            HealthSample(3, stress = 30),
            HealthSample(4, stress = 59),
            HealthSample(5, stress = 60),
            HealthSample(6, stress = 79),
            HealthSample(7, stress = 80),
            HealthSample(8, stress = 100),
            HealthSample(9, stress = 255),
            HealthSample(10, stress = null)
        )
        val dist = HealthInsights.stressDistribution(samples)
        assertEquals(listOf(StressCategory.RELAXED, StressCategory.MILD, StressCategory.MODERATE, StressCategory.SEVERE), dist.map { it.category })
        assertEquals(listOf(2, 2, 2, 2), dist.map { it.minutes })
        assertEquals(listOf(25, 25, 25, 25), dist.map { it.percent })
        assertEquals(StressCategory.RELAXED, StressCategory.fromValue(29))
        assertEquals(StressCategory.MILD, StressCategory.fromValue(30))
        assertEquals(StressCategory.MODERATE, StressCategory.fromValue(79))
        assertEquals(StressCategory.SEVERE, StressCategory.fromValue(80))
    }

    @Test
    fun hrBandsCountOnlyValidSamples() {
        val samples = listOf(
            HealthSample(1, heartRate = 48),
            HealthSample(2, heartRate = 70),
            HealthSample(3, heartRate = 99),
            HealthSample(4, heartRate = 100),
            HealthSample(5, heartRate = 139),
            HealthSample(6, heartRate = 140),
            HealthSample(7, heartRate = 200),
            HealthSample(8, heartRate = 0),
            HealthSample(9, heartRate = null)
        )
        val bands = HealthInsights.hrBands(samples)
        assertEquals(listOf(1, 2, 2, 2), bands.map { it.minutes })
        assertEquals(HrBand.NORMAL, bands[1].band)
        assertEquals(7, bands.sumOf { it.minutes })
    }

    @Test
    fun sleepBreakdownUsesStageTotalForPercentages() {
        val session = SleepSession(
            startMs = 0,
            endMs = 420 * 60_000L,
            dateIso = "2026-12-16",
            totalMinutes = 344,
            deepMinutes = 116,
            lightMinutes = 131,
            remMinutes = 97,
            awakeMinutes = 0,
            inBedMinutes = 344
        )
        val breakdown = HealthInsights.sleepBreakdown(session)
        assertEquals(344, breakdown.stageTotalMinutes)
        assertEquals(0, breakdown.awakeMinutes)
        val shares = breakdown.shares.associateBy { it.kind }
        assertEquals(34, shares[SleepStageKind.DEEP]?.percent)
        assertEquals(38, shares[SleepStageKind.LIGHT]?.percent)
        assertEquals(28, shares[SleepStageKind.REM]?.percent)
    }

    @Test
    fun sleepBreakdownUsesTimeInBedForAwakePercentage() {
        val session = SleepSession(
            startMs = 0,
            endMs = 291 * 60_000L,
            dateIso = "2026-12-17",
            totalMinutes = 233,
            deepMinutes = 81,
            lightMinutes = 110,
            remMinutes = 42,
            awakeMinutes = 58,
            inBedMinutes = 291
        )
        val breakdown = HealthInsights.sleepBreakdown(session)
        assertEquals(233, breakdown.stageTotalMinutes)
        assertEquals(58, breakdown.awakeMinutes)
        val shares = breakdown.shares.associateBy { it.kind }
        assertEquals(35, shares[SleepStageKind.DEEP]?.percent) // 81 / 233 TST
        assertEquals(47, shares[SleepStageKind.LIGHT]?.percent) // 110 / 233 TST
        assertEquals(18, shares[SleepStageKind.REM]?.percent) // 42 / 233 TST
        assertEquals(20, shares[SleepStageKind.AWAKE]?.percent) // 58 / 291 in bed

        val averaged = HealthInsights.averageSleepBreakdown(listOf(session))
        assertNotNull(averaged)
        val avgShares = averaged!!.shares.associateBy { it.kind }
        assertEquals(20, avgShares[SleepStageKind.AWAKE]?.percent)
    }

    @Test
    fun combineSleepSessionsCountsNapsInDailyTotals() {
        val night = SleepSession(
            startMs = 1_000L,
            endMs = 2_000_000L,
            dateIso = "2026-12-17",
            totalMinutes = 243,
            deepMinutes = 49,
            lightMinutes = 157,
            remMinutes = 37,
            awakeMinutes = 20,
            inBedMinutes = 263,
            avgSleepingHr = 62,
            minSleepingHr = 56,
            maxSleepingHr = 77,
            wakeUps = 0
        )
        val nap = SleepSession(
            startMs = 3_000_000L,
            endMs = 4_000_000L,
            dateIso = "2026-12-17",
            totalMinutes = 27,
            deepMinutes = 0,
            lightMinutes = 27,
            remMinutes = 0,
            awakeMinutes = 1,
            inBedMinutes = 28,
            avgSleepingHr = 64,
            minSleepingHr = 58,
            maxSleepingHr = 73,
            wakeUps = 0
        )
        val combined = HealthInsights.combineSleepSessions("2026-12-17", listOf(night, nap))
        assertNotNull(combined)
        assertEquals(270, combined!!.totalMinutes)
        assertEquals(49, combined.deepMinutes)
        assertEquals(184, combined.lightMinutes)
        assertEquals(37, combined.remMinutes)
        assertEquals(21, combined.awakeMinutes)
        assertEquals(291, combined.inBedMinutes)
        assertEquals(92, combined.efficiencyPercent)
        assertEquals(62, combined.avgSleepingHr)
        assertEquals(56, combined.minSleepingHr)
        assertEquals(77, combined.maxSleepingHr)
        assertEquals(0, combined.wakeUps)

        val summaries = HealthInsights.dailySleepSummaries(listOf(night, nap))
        assertEquals(1, summaries.size)
        assertEquals(270, summaries.first().totalMinutes)
        val primary = HealthInsights.primarySleepSessionsByDate(listOf(night, nap))["2026-12-17"]
        assertEquals(night.startMs, primary?.startMs)
        assertEquals(night.endMs, primary?.endMs)
    }

    @Test
    fun sleepRegularityComputesAveragesAndStdDev() {
        fun at(dayOffset: Int, hour: Int, minute: Int): Long =
            Calendar.getInstance().apply {
                add(Calendar.DAY_OF_YEAR, dayOffset)
                set(Calendar.HOUR_OF_DAY, hour)
                set(Calendar.MINUTE, minute)
                set(Calendar.SECOND, 0)
                set(Calendar.MILLISECOND, 0)
            }.timeInMillis

        val sessions = listOf(
            SleepSession(startMs = at(-2, 2, 0), endMs = at(-2, 9, 0), dateIso = "a", totalMinutes = 420),
            SleepSession(startMs = at(-1, 3, 0), endMs = at(-1, 9, 0), dateIso = "b", totalMinutes = 360)
        )
        val regularity = HealthInsights.sleepRegularity(sessions)
        assertNotNull(regularity)
        assertEquals("02:30", regularity!!.avgOnsetLabel)
        assertEquals("09:00", regularity.avgWakeLabel)
        assertEquals("Regular", regularity.onsetRegularityLabel)
        assertEquals("Regular", regularity.wakeRegularityLabel)
        assertNull(HealthInsights.sleepRegularity(sessions.take(1)))
        assertFalse(regularity.avgOnsetLabel.isEmpty())
    }

    @Test
    fun standingBitmapDecodesHoursAndFallsBackToLive() {
        val bitmap = (1 shl 0) or (1 shl 6) or (1 shl 7) or (1 shl 22)
        val hours = HealthInsights.standingHours(bitmap)
        assertEquals(24, hours.size)
        assertTrue(hours[0])
        assertFalse(hours[1])
        assertTrue(hours[6])
        assertTrue(hours[7])
        assertTrue(hours[22])
        assertEquals(4, HealthInsights.standingHourCount(bitmap, null))
        assertEquals(0, HealthInsights.standingHourCount(0, 5))
        assertEquals(5, HealthInsights.standingHourCount(null, 5))
    }

    @Test
    fun rangeStatsAndActivityTotalsAggregateDays() {
        val days = listOf(
            DailyHealth(dateIso = "2026-12-14", timestampMs = 1, steps = 1000, activeCalories = 100, distanceMeters = 800, minHr = 55, maxHr = 130, avgHr = 80, restingHr = 60, stressMin = 20, stressMax = 70, stressAvg = 40, activeMinutes = 20, standingHoursBitmap = 0b11),
            DailyHealth(dateIso = "2026-12-15", timestampMs = 2, steps = 3000, activeCalories = 200, distanceMeters = 2200, minHr = 60, maxHr = 150, avgHr = 90, restingHr = 64, stressMin = 30, stressMax = 90, stressAvg = 50, activeMinutes = 40, standingHoursBitmap = 0b111)
        )
        val hr = HealthInsights.hrStatsFromDays(days)
        assertEquals(55, hr.min)
        assertEquals(150, hr.max)
        assertEquals(85, hr.avg)
        assertEquals(62, hr.resting)
        assertEquals(2, hr.daysWithData)
        val stress = HealthInsights.stressStatsFromDays(days)
        assertEquals(20, stress.min)
        assertEquals(90, stress.max)
        assertEquals(45, stress.avg)
        val totals = HealthInsights.activityTotals(days)
        assertEquals(2, totals.daysWithData)
        assertEquals(4000, totals.stepsTotal)
        assertEquals(2000, totals.stepsAvg)
        assertEquals(300, totals.activeKcalTotal)
        assertEquals(150, totals.activeKcalAvg)
        assertEquals(3000, totals.distanceMetersTotal)
        assertEquals(60, totals.activeMinutesTotal)
        assertEquals(5, totals.standingHoursTotal)
        assertEquals(2, totals.standingHoursAvg)
    }

    @Test
    fun spo2StatsReadFromSamplesOrDailySummaries() {
        val sampleStats = HealthInsights.spo2StatsFromSamples(
            listOf(
                HealthSample(1, spo2 = 95),
                HealthSample(2, spo2 = 98),
                HealthSample(3, spo2 = 60),
                HealthSample(4, spo2 = null)
            )
        )
        assertEquals(95, sampleStats.min)
        assertEquals(98, sampleStats.max)
        assertEquals(96, sampleStats.avg)
        val dailyStats = HealthInsights.spo2StatsFromDays(
            listOf(
                DailyHealth(dateIso = "a", timestampMs = 1, spo2Avg = 96, spo2Min = 92, spo2Max = 99),
                DailyHealth(dateIso = "b", timestampMs = 2, spo2Avg = 98, spo2Min = 95, spo2Max = 100)
            )
        )
        assertEquals(92, dailyStats.min)
        assertEquals(100, dailyStats.max)
        assertEquals(97, dailyStats.avg)
        assertEquals(2, dailyStats.daysWithData)
    }

    @Test
    fun sleepIndicatorStatusBounds() {
        assertEquals("Normal", HealthInsights.sleepingHrStatus(65))
        assertEquals("Low", HealthInsights.sleepingHrStatus(39))
        assertEquals("High", HealthInsights.sleepingHrStatus(101))
        assertEquals("Normal", HealthInsights.spo2Status(96))
        assertEquals("Low", HealthInsights.spo2Status(91))
        assertEquals("Very low", HealthInsights.spo2Status(89))
        assertEquals("Normal", HealthInsights.breathingStatus(15))
        assertEquals("Watch", HealthInsights.breathingStatus(10))
        assertEquals("Out of range", HealthInsights.breathingStatus(30))
    }
}
