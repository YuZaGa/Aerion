package app.aerion

import app.aerion.data.CyclingSession
import app.aerion.data.FitCodec
import app.aerion.data.HrSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test

class FitCodecTest {
    @Test
    fun roundTripsRideSessionAndHrSamples() {
        val start = 1765843200000L
        val samples = listOf(
            HrSample(start, 110, 0),
            HrSample(start + 1000, 125, 2),
            HrSample(start + 2000, 145, 4),
            HrSample(start + 3000, 138, 5)
        )
        val session = CyclingSession(
            startedAtMs = start,
            endedAtMs = start + 120_000,
            durationSeconds = 120,
            targetLow = 120,
            targetHigh = 140,
            timeBelowSeconds = 30,
            timeInTargetSeconds = 60,
            timeAboveSeconds = 30,
            avgHr = 129,
            minHr = 110,
            maxHr = 145,
            trimp = 12.5f,
            notes = "Test ride"
        )
        val bytes = FitCodec.exportSession(session, samples)
        assertTrue(bytes.size > 14)
        assertEquals(".FIT", String(bytes, 8, 4, Charsets.US_ASCII))

        val imported = FitCodec.importSession(bytes)
        assertNotNull(imported)
        assertEquals(start, imported!!.startedAtMs)
        assertEquals(120, imported.durationSeconds)
        assertEquals(129, imported.avgHr)
        assertEquals(145, imported.maxHr)
        assertEquals(110, imported.minHr)
        assertEquals(4, imported.samples.size)
        assertEquals(125, imported.samples[1].bpm)
        assertEquals("Imported from FIT", imported.notes)
        assertTrue(imported.timeInTargetSeconds > 0)
    }

    @Test
    fun rejectsInvalidBytesAndCorruptCrc() {
        assertEquals(null, FitCodec.importSession(ByteArray(4)))
        assertEquals(null, FitCodec.importSession(ByteArray(40)))

        val start = 1765843200000L
        val session = CyclingSession(
            startedAtMs = start,
            endedAtMs = start + 60_000,
            durationSeconds = 60,
            targetLow = 120,
            targetHigh = 140,
            timeBelowSeconds = 0,
            timeInTargetSeconds = 60,
            timeAboveSeconds = 0,
            avgHr = 130,
            minHr = 130,
            maxHr = 130,
            trimp = 5f,
            notes = "CRC test"
        )
        val bytes = FitCodec.exportSession(session, listOf(HrSample(start, 130, 0), HrSample(start + 1000, 132, 0)))
        val corrupted = bytes.copyOf()
        corrupted[corrupted.size - 1] = (corrupted[corrupted.size - 1].toInt() xor 0xFF).toByte()
        assertEquals(null, FitCodec.importSession(corrupted))
    }

    @Test
    fun importUsesProvidedTargetBand() {
        val start = 1765843200000L
        val session = CyclingSession(
            startedAtMs = start,
            endedAtMs = start + 60_000,
            durationSeconds = 60,
            targetLow = 120,
            targetHigh = 140,
            timeBelowSeconds = 0,
            timeInTargetSeconds = 60,
            timeAboveSeconds = 0,
            avgHr = 130,
            minHr = 130,
            maxHr = 130,
            trimp = 5f,
            notes = "Target test"
        )
        val bytes = FitCodec.exportSession(session, listOf(HrSample(start, 130, 0), HrSample(start + 1000, 130, 0)))
        val imported = FitCodec.importSession(bytes, targetLow = 100, targetHigh = 120)
        assertNotNull(imported)
        assertEquals(100, imported!!.targetLow)
        assertEquals(120, imported.targetHigh)
        assertTrue(imported.timeAboveSeconds > 0)
        assertEquals(0, imported.timeInTargetSeconds)
    }
}
