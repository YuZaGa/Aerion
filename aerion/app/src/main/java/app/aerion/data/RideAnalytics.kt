package app.aerion.data

import kotlin.math.abs
import kotlin.math.roundToInt
import java.util.Calendar

/**
 * Pure Kotlin physiology & cycling session analytics.
 * Clearly distinguishes measured samples from derived/estimated metrics.
 */
object RideAnalytics {

    fun smoothedBpm(samples: List<Int>, window: Int = 5): Int? {
        if (samples.isEmpty()) return null
        val slice = samples.takeLast(window.coerceAtLeast(1))
        return slice.average().roundToInt()
    }

    /**
     * Cardiac drift (aerobic decoupling approximation from HR only):
     * percentage change in average HR from the first half to the second half of the session.
     */
    fun computeCardiacDriftPercent(samples: List<Int>): Float? {
        if (samples.size < 10) return null
        val mid = samples.size / 2
        val firstAvg = samples.subList(0, mid).average()
        val secondAvg = samples.subList(mid, samples.size).average()
        if (firstAvg <= 0.0) return null
        return (((secondAvg - firstAvg) / firstAvg) * 100.0).toFloat()
    }

    /**
     * Simplified zone-weighted TRIMP (Training Impulse) estimate.
     * Always labeled ESTIMATED in the UI.
     */
    fun computeEstimatedTrimp(
        timeBelowSeconds: Int,
        timeInTargetSeconds: Int,
        timeAboveSeconds: Int
    ): Float {
        val belowMin = timeBelowSeconds / 60f
        val targetMin = timeInTargetSeconds / 60f
        val aboveMin = timeAboveSeconds / 60f
        return (belowMin * 1.0f) + (targetMin * 2.0f) + (aboveMin * 3.5f)
    }

    data class ZoneTotals(
        val belowSeconds: Int,
        val inTargetSeconds: Int,
        val aboveSeconds: Int
    ) {
        val totalSeconds: Int get() = belowSeconds + inTargetSeconds + aboveSeconds
    }

    /**
     * Reconstructs zone time from 1 Hz HR samples. Used to backfill older
     * sessions that were saved before the live zone timer was fixed.
     */
    fun computeZoneTotals(
        samples: List<HrSample>,
        targetLow: Int,
        targetHigh: Int
    ): ZoneTotals {
        var below = 0
        var inTarget = 0
        var above = 0
        for (sample in samples) {
            if (sample.bpm <= 0) continue
            when {
                sample.bpm < targetLow -> below++
                sample.bpm <= targetHigh -> inTarget++
                else -> above++
            }
        }
        return ZoneTotals(below, inTarget, above)
    }

    /**
     * Karvonen / Heart Rate Reserve target zone estimate.
     */
    fun computeKarvonenZone2(restingHr: Int, maxHr: Int): IntRange {
        val reserve = (maxHr - restingHr).coerceAtLeast(40)
        val low = (restingHr + reserve * 0.60).roundToInt()
        val high = (restingHr + reserve * 0.70).roundToInt()
        return low..high
    }

    fun formatDuration(seconds: Int): String {
        val safe = seconds.coerceAtLeast(0)
        val hours = safe / 3600
        val mins = (safe % 3600) / 60
        val secs = safe % 60
        return if (hours > 0) "%d:%02d:%02d".format(hours, mins, secs) else "%02d:%02d".format(mins, secs)
    }

    fun formatDrift(driftPercent: Float?): String {
        if (driftPercent == null) return "--"
        val sign = if (driftPercent > 0f) "+" else if (driftPercent < 0f) "−" else ""
        return "$sign%.1f%%".format(abs(driftPercent))
    }

    /** Local midnight of the first day of the current week. */
    fun startOfWeekMs(nowMs: Long): Long {
        val cal = Calendar.getInstance()
        cal.timeInMillis = nowMs
        cal.set(Calendar.HOUR_OF_DAY, 0)
        cal.set(Calendar.MINUTE, 0)
        cal.set(Calendar.SECOND, 0)
        cal.set(Calendar.MILLISECOND, 0)
        val delta = (cal.get(Calendar.DAY_OF_WEEK) - cal.firstDayOfWeek + 7) % 7
        cal.add(Calendar.DAY_OF_YEAR, -delta)
        return cal.timeInMillis
    }

    fun sessionToCsv(session: CyclingSession): String = buildString {
        appendLine("timestamp_ms,bpm,steps")
        for (sample in session.samples) {
            appendLine("${sample.timestampMs},${sample.bpm},${sample.steps}")
        }
    }
}
