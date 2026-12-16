package app.aerion

import app.aerion.data.ParsedHealthFile
import app.aerion.data.XiaomiHealthParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

class XiaomiHealthParserTest {
    private val le: ByteOrder = ByteOrder.LITTLE_ENDIAN
    private val ts = 1765843200 // fixed epoch seconds

    private fun fileId(version: Int, subtype: Int, detail: Int, timestampSec: Int = ts): ByteArray {
        val flags = ((subtype shl 2) or detail).toByte()
        return ByteBuffer.allocate(7).order(le)
            .putInt(timestampSec)
            .put(0)
            .put(version.toByte())
            .put(flags)
            .array()
    }

    private fun withCrc(body: ByteArray): ByteArray {
        val out = ByteArray(body.size + 4)
        System.arraycopy(body, 0, out, 0, body.size)
        val crc = CRC32()
        crc.update(body)
        ByteBuffer.wrap(out, body.size, 4).order(le).putInt(crc.value.toInt())
        return out
    }

    private fun shortLe(v: Int): ByteArray = ByteBuffer.allocate(2).order(le).putShort(v.toShort()).array()
    private fun intLe(v: Int): ByteArray = ByteBuffer.allocate(4).order(le).putInt(v).array()

    private class Builder {
        val out = ByteArrayOutputStream()
        fun write(bytes: ByteArray) { out.write(bytes) }
        fun byte(v: Int) { out.write(v and 0xFF) }
        fun bytes() = out.toByteArray()
    }

    private fun detailsFile(): ByteArray {
        val b = Builder()
        b.write(fileId(version = 2, subtype = 0, detail = 0))
        b.byte(0) // fileId padding
        // header nibbles: g0 steps (exists+third), g1 calories (exists+second), g2 absent,
        // g3 distance (exists+first), g4 HR (exists+first), g5 energy (exists+first), g6 absent, g7 absent
        b.write(byteArrayOf(0x9A.toByte(), 0x0C, 0xCC.toByte(), 0x00))
        // minute 1
        b.write(shortLe(120)); b.byte(7); b.write(shortLe(15)); b.byte(88); b.byte(10)
        // minute 2
        b.write(shortLe(250)); b.byte(9); b.write(shortLe(20)); b.byte(130); b.byte(11)
        return withCrc(b.bytes())
    }

    private fun summaryFile(): ByteArray {
        val b = Builder()
        b.write(fileId(version = 2, subtype = 0, detail = 1))
        b.byte(0)
        // validity bits for slots 0,1,3,4,6,8,9,10,11,13
        b.write(byteArrayOf(0xDA.toByte(), 0xF4.toByte()))
        b.write(intLe(5432))        // 0 steps
        b.write(shortLe(450))       // 1 active calories
        b.byte(0)                   // 2 reserved
        b.byte(62)                  // 3 resting HR
        b.byte(148)                 // 4 max HR
        b.write(intLe(0))           // 5 max HR ts
        b.byte(55)                  // 6 min HR
        b.write(intLe(0))           // 7 min HR ts
        b.byte(92)                  // 8 avg HR
        b.byte(41)                  // 9 stress avg
        b.byte(72)                  // 10 stress max
        b.byte(22)                  // 11 stress min
        b.write(byteArrayOf(0, 0, 0)) // 12 standing bitmap
        b.write(shortLe(1800))      // 13 total calories
        b.write(shortLe(0))         // 14 recovery hours
        return withCrc(b.bytes())
    }

    private fun manualFile(): ByteArray {
        val b = Builder()
        b.write(fileId(version = 1, subtype = 6, detail = 0))
        b.byte(0)
        b.byte(0xFF) // v1 header
        b.write(intLe(ts))
        b.byte(0x03) // stress
        b.byte(67)
        return withCrc(b.bytes())
    }

    private fun sleepStagesFile(): ByteArray {
        val b = Builder()
        b.write(fileId(version = 2, subtype = 3, detail = 0))
        b.byte(0)
        b.write(ByteArray(7))
        b.write(shortLe(420))
        b.write(intLe(ts))
        b.write(intLe(ts + 8 * 3600))
        b.write(ByteArray(3))
        b.write(shortLe(60))
        b.write(shortLe(240))
        b.write(shortLe(90))
        b.write(shortLe(30))
        b.byte(0)
        return withCrc(b.bytes())
    }

    private fun sleepDetailsFile(): ByteArray {
        val b = Builder()
        b.write(fileId(version = 2, subtype = 8, detail = 0))
        b.byte(0)
        b.byte(0) // header: no optional sections
        b.byte(0) // is awake
        b.write(intLe(ts))
        b.write(intLe(ts + 7 * 3600))
        return withCrc(b.bytes())
    }

    @Test
    fun parsesDailyDetailsWithHrStepsCalories() {
        val parsed = XiaomiHealthParser.parse(detailsFile())
        assertTrue(parsed is ParsedHealthFile.DailyDetails)
        val details = parsed as ParsedHealthFile.DailyDetails
        assertEquals(2, details.samples.size)
        val first = details.samples[0]
        assertEquals(120, first.steps)
        assertEquals(7, first.activeCalories)
        assertEquals(1500, first.distanceCm)
        assertEquals(88, first.heartRate)
        assertEquals(10, first.energy)
        val second = details.samples[1]
        assertEquals(130, second.heartRate)
        assertEquals(60_000L, second.timestampMs - first.timestampMs)
    }

    @Test
    fun parsesDailySummaryFields() {
        val parsed = XiaomiHealthParser.parse(summaryFile())
        assertTrue(parsed is ParsedHealthFile.DailySummary)
        val daily = (parsed as ParsedHealthFile.DailySummary).daily
        assertEquals(ts * 1000L, daily.timestampMs)
        assertEquals(5432, daily.steps)
        assertEquals(450, daily.activeCalories)
        assertEquals(1800, daily.totalCalories)
        assertEquals(62, daily.restingHr)
        assertEquals(55, daily.minHr)
        assertEquals(148, daily.maxHr)
        assertEquals(92, daily.avgHr)
        assertEquals(41, daily.stressAvg)
        assertEquals(72, daily.stressMax)
        assertEquals(22, daily.stressMin)
    }

    @Test
    fun parsesManualSampleV1() {
        val parsed = XiaomiHealthParser.parse(manualFile())
        assertTrue(parsed is ParsedHealthFile.ManualSamples)
        val sample = (parsed as ParsedHealthFile.ManualSamples).samples.single()
        assertEquals(ts * 1000L, sample.timestampMs)
        assertEquals(3, sample.typeCode)
        assertEquals(67, sample.value)
    }

    @Test
    fun parsesSleepStagesAndDetails() {
        val stages = XiaomiHealthParser.parse(sleepStagesFile())
        assertTrue(stages is ParsedHealthFile.Sleep)
        val sleep = (stages as ParsedHealthFile.Sleep).session
        assertEquals(420, sleep.totalMinutes)
        assertEquals(60, sleep.deepMinutes)
        assertEquals(240, sleep.lightMinutes)
        assertEquals(90, sleep.remMinutes)
        assertEquals(30, sleep.awakeMinutes)
        assertEquals(480, sleep.inBedMinutes)
        assertEquals(87, sleep.efficiencyPercent)

        val details = XiaomiHealthParser.parse(sleepDetailsFile())
        assertTrue(details is ParsedHealthFile.Sleep)
        val fallback = (details as ParsedHealthFile.Sleep).session
        assertEquals(420, fallback.totalMinutes)
        assertNotNull(fallback.inBedMinutes)
    }

    @Test
    fun rejectsCorruptCrc() {
        val bytes = detailsFile()
        bytes[bytes.size - 1] = (bytes[bytes.size - 1].toInt() xor 0xFF).toByte()
        assertEquals(null, XiaomiHealthParser.parse(bytes))
    }
}
