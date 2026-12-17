package app.aerion

import app.aerion.data.SleepStageEstimator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import kotlin.math.PI
import kotlin.math.sin

class SleepStageEstimatorTest {
    private val startMs = 1_800_000_000_000L

    @Test
    fun estimatesStagesCoveringWholeWindow() {
        val minutes = 180
        val motion = IntArray(minutes)
        val hr = IntArray(minutes) { -1 }
        // A few movement bursts (e.g., position changes / brief awakenings)
        for (m in listOf(3, 4, 68, 69, 128, 129)) motion[m] = 12
        // Sleeping HR: lower in the first third, slightly higher/variable later
        for (m in 0 until minutes) {
            hr[m] = when {
                m < 55 -> 59
                m < 60 -> 61
                else -> (62 + (2 * sin(m / 4.0))).toInt()
            }
        }
        val rrHr = FloatArray(minutes) { m ->
            when {
                m in 20..50 -> 58.5f
                m in 95..105 -> 61f
                else -> 61.5f
            }
        }
        val rrRmssd = FloatArray(minutes) { m ->
            when {
                m in 20..50 -> 130f
                m in 120..175 -> 160f
                else -> 110f
            }
        }
        val rrLists = Array<MutableList<Int>?>(minutes) { m ->
            val bpm = rrHr[m]
            val rmssd = rrRmssd[m]
            val baseInterval = (60_000 / bpm).toInt()
            // 12 intervals per minute with alternating +/- deviation producing ~rmssd
            MutableList(12) { i ->
                if (i % 2 == 0) baseInterval + (rmssd / 2).toInt().coerceAtLeast(1)
                else (baseInterval - (rmssd / 2).toInt()).coerceAtLeast(300)
            }
        }
        val result = SleepStageEstimator.estimate(
            startMs = startMs,
            endMs = startMs + minutes * 60_000L,
            motionPerMinute = motion,
            watchHrPerMinute = hr,
            rrIntervalsByMinute = rrLists
        )
        assertNotNull(result)
        val r = result!!
        assertEquals(minutes, r.stages.size)
        assertEquals(minutes, r.deepMinutes + r.lightMinutes + r.remMinutes + r.awakeMinutes)
        assertTrue(r.deepMinutes > 0)
        assertTrue(r.lightMinutes > 0)
        assertTrue(r.remMinutes > 0)
        assertEquals(startMs, r.stages.first().timestampMs)
        assertEquals(startMs + (minutes - 1) * 60_000L, r.stages.last().timestampMs)
        assertTrue(r.stages.all { it.stage in setOf(2, 3, 4, 5) })
    }

    @Test
    fun returnsNullWhenNoMotionData() {
        val result = SleepStageEstimator.estimate(
            startMs = startMs,
            endMs = startMs + 120 * 60_000L,
            motionPerMinute = IntArray(120),
            watchHrPerMinute = IntArray(120) { 60 },
            rrIntervalsByMinute = arrayOfNulls(120)
        )
        assertNull(result)
    }
}
