package app.aerion

import app.aerion.data.ParsedWorkoutFile
import app.aerion.data.XiaomiActivityFileId
import app.aerion.data.XiaomiWorkoutParser
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

class XiaomiWorkoutParserTest {
    private val le: ByteOrder = ByteOrder.LITTLE_ENDIAN
    private val ts = 1765843200

    private fun fileId(version: Int, subtype: Int, detail: Int): ByteArray =
        XiaomiActivityFileId(
            timestampMs = ts * 1000L,
            timezone = 0,
            typeCode = 1,
            subtypeCode = subtype,
            detailTypeCode = detail,
            version = version
        ).toBytes()

    private fun withCrc(body: ByteArray): ByteArray {
        val out = ByteArray(body.size + 4)
        System.arraycopy(body, 0, out, 0, body.size)
        val crc = CRC32()
        crc.update(body)
        ByteBuffer.wrap(out, body.size, 4).order(le).putInt(crc.value.toInt())
        return out
    }

    private class B {
        val out = ByteArrayOutputStream()
        fun i(v: Int) { out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()) }
        fun sh(v: Int) { out.write(ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v.toShort()).array()) }
        fun by(v: Int) { out.write(v and 0xFF) }
        fun fl(v: Float) { out.write(ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putFloat(v).array()) }
        fun skip(n: Int) { out.write(ByteArray(n)) }
        fun bytes(): ByteArray = out.toByteArray()
    }

    private fun hex(s: String): ByteArray =
        s.trim().split(Regex("\\s+")).map { it.toInt(16).toByte() }.toByteArray()

    @Test
    fun parsesOutdoorWalkingV1SummaryV4() {
        val b = B()
        b.out.write(fileId(4, 0x02, 1))
        b.by(0) // padding
        b.skip(5) // v4 header
        b.i(ts) // start
        b.i(ts + 1800) // end
        b.i(1800) // active
        b.i(2500) // distance
        b.sh(120) // calories (active kcal)
        b.i(600); b.i(400) // pace max/min
        b.fl(12.5f) // speed max
        b.i(3200) // steps
        b.sh(170) // cadence max
        b.by(118); b.by(150); b.by(82) // hr avg/max/min

        val parsed = XiaomiWorkoutParser.parse(withCrc(b.bytes()))
        assertTrue(parsed is ParsedWorkoutFile.Summary)
        val w = (parsed as ParsedWorkoutFile.Summary).workout
        assertEquals("Outdoor walk", w.activityName)
        assertEquals(ts * 1000L, w.startMs)
        assertEquals((ts + 1800) * 1000L, w.endMs)
        assertEquals(1800, w.activeSeconds)
        assertEquals(2500, w.distanceMeters)
        assertEquals(120, w.calories)
        assertEquals(3200, w.steps)
        assertEquals(118, w.avgHr)
        assertEquals(150, w.maxHr)
        assertEquals(82, w.minHr)
    }

    /** Real Redmi Watch 2 Lite v4 walk summary from Gadgetbridge issue #7422. */
    @Test
    fun parsesRedmiWatch2LiteV4WalkingSummaryFromIssue7422() {
        val bytes = hex(
            "a2 4e 16 6b 0c 04 89 00 ff f8 03 ff f8 a2 4e 16 6b " +
                "84 51 16 6b da 02 00 00 c0 04 00 00 67 00 48 02 " +
                "00 00 00 00 00 00 dd 10 1a 41 d5 05 00 00 ae 00 " +
                "84 9c 6a 00 00 00 00 00 00 00 00 00 00 00 00 00 " +
                "00 00 00 00 00 00 00 00 00 48 42 00 32 01 00 00 " +
                "00 00 00 38 00 00 00 ad 01 00 00 d3 00 00 00 21 " +
                "00 00 00 75 00 00 00 00 00 00 00 00 00 00 00 00 " +
                "00 00 00 00 00 00 00 00 00 00 00 00 00 00 00 a8 " +
                "f1 5e d8"
        )

        val parsed = XiaomiWorkoutParser.parse(bytes)
        assertTrue(parsed is ParsedWorkoutFile.Summary)
        val w = (parsed as ParsedWorkoutFile.Summary).workout
        assertEquals("Outdoor walk", w.activityName)
        assertEquals(1796624034_000L, w.startMs)
        assertEquals(1796624772_000L, w.endMs)
        assertEquals(730, w.activeSeconds)
        assertEquals(1216, w.distanceMeters)
        assertEquals(103, w.calories)
        assertEquals(1493, w.steps)
        assertEquals(132, w.avgHr)
        assertEquals(156, w.maxHr)
        assertEquals(106, w.minHr)
    }

    @Test
    fun parsesOutdoorWalkingV1DetailsSpeed() {
        val b = B()
        b.out.write(fileId(1, 0x02, 0))
        b.by(0) // padding
        b.by(0xEC); b.by(0xCC) // walking v1 bitmap
        b.skip(4) // segment header unknown
        b.i(2) // record count
        b.i(ts) // segment start
        b.by(0x02); b.by(111); b.by(0); b.by(0x0D) // 13 dm in the second = 1.3 m/s
        b.by(0x02); b.by(112); b.by(0); b.by(0x0D)

        val parsed = XiaomiWorkoutParser.parse(withCrc(b.bytes()))
        assertTrue(parsed is ParsedWorkoutFile.Details)
        val d = parsed as ParsedWorkoutFile.Details
        assertEquals(ts * 1000L, d.startKeyMs)
        assertEquals(listOf(111, 112), d.samples.map { it.hr })
        assertEquals(1.3f, d.samples[0].speedMps ?: 0f, 0.001f)
    }

    @Test
    fun parsesIndoorCyclingSummary() {
        val b = B()
        b.out.write(fileId(8, 0x07, 1))
        b.by(0)
        b.skip(7)
        b.i(ts); b.i(ts + 1200); b.i(1200)
        b.skip(4)
        b.sh(210) // calories
        b.skip(4)
        b.by(132); b.by(168); b.by(95)

        val parsed = XiaomiWorkoutParser.parse(withCrc(b.bytes()))
        val w = (parsed as ParsedWorkoutFile.Summary).workout
        assertEquals("Indoor cycling", w.activityName)
        assertEquals(1200, w.activeSeconds)
        assertEquals(210, w.calories)
        assertEquals(132, w.avgHr)
        assertEquals(168, w.maxHr)
        assertEquals(95, w.minHr)
    }

    @Test
    fun parsesGpsV2Track() {
        val b = B()
        b.out.write(fileId(2, 0x02, 2))
        b.by(0)
        b.by(0) // header
        for (i in 0..2) {
            b.i(ts + i * 10)
            b.fl(85.0f + i * 0.001f) // lon
            b.fl(25.0f + i * 0.001f) // lat
            b.fl(4.0f) // accuracy
            val speed2_5 = (25 shl 4) or 1
            b.sh(speed2_5)
        }
        val parsed = XiaomiWorkoutParser.parse(withCrc(b.bytes()))
        assertNotNull(parsed)
        assertTrue(parsed is ParsedWorkoutFile.Gps)
        val w = (parsed as ParsedWorkoutFile.Gps).workout
        assertEquals(3, w.gpsPoints.size)
        assertEquals(ts * 1000L, w.gpsPoints.first().timestampMs)
        assertEquals(25.0, w.gpsPoints.first().latitude, 0.0001)
        assertEquals(2.5f, w.gpsPoints.first().speedMps ?: 0f, 0.01f)
    }

    @Test
    fun parsesWorkoutDetailsPerSecondHr() {
        val b = B()
        b.out.write(fileId(2, 0x07, 0))
        b.by(0) // padding
        b.by(0xC0) // signature
        b.i(3) // record count
        b.i(ts) // segment start
        b.by(0x7F) // phase
        b.by(110); b.by(3)
        b.by(132); b.by(4)
        b.by(128); b.by(2)
        val parsed = XiaomiWorkoutParser.parse(withCrc(b.bytes()))
        assertTrue(parsed is ParsedWorkoutFile.Details)
        val d = parsed as ParsedWorkoutFile.Details
        assertEquals(ts * 1000L, d.startKeyMs)
        assertEquals(listOf(110, 132, 128), d.samples.map { it.hr })
        assertEquals(ts * 1000L + 1000L, d.samples[1].timestampMs)
    }

    @Test
    fun leavesUnverifiedHiitV4DetailsRaw() {
        val b = B()
        b.out.write(fileId(4, 0x10, 0))
        b.by(0)
        b.by(0xFF); b.by(0xFF)
        b.i(2)
        b.i(ts)
        b.by(0x81)
        b.skip(4)
        b.by(120); b.by(1); b.skip(1)
        b.by(121); b.by(1); b.skip(1)
        val parsed = XiaomiWorkoutParser.parse(withCrc(b.bytes()))
        assertEquals(null, parsed)
    }

    @Test
    fun rejectsOtherFileTypesAndCorruptCrc() {
        val bytes = ByteArray(20)
        assertEquals(null, XiaomiWorkoutParser.parse(bytes))
        val b = B()
        b.out.write(fileId(8, 0x07, 1))
        b.by(0); b.skip(7); b.i(ts); b.i(ts + 1200); b.i(1200); b.skip(4); b.sh(210); b.skip(4); b.by(132); b.by(168); b.by(95)
        val bad = withCrc(b.bytes())
        bad[bad.size - 1] = (bad[bad.size - 1].toInt() xor 0xFF).toByte()
        assertEquals(null, XiaomiWorkoutParser.parse(bad))
    }
}
