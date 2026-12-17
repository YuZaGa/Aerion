package app.aerion.data

import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Pure-Kotlin port of the common Xiaomi workout DETAILS layouts from Gadgetbridge.
 * Decodes per-second HR, cadence and speed so workouts have a real HR trace,
 * not just a summary + GPS route. Unknown layouts stay raw in watch_raw/.
 */
object XiaomiWorkoutDetailsParser {
    private const val SUB_OUTDOOR_RUNNING = 0x01
    private const val SUB_OUTDOOR_WALKING_V1 = 0x02
    private const val SUB_OUTDOOR_CYCLING_V2 = 0x06
    private const val SUB_INDOOR_CYCLING = 0x07
    private const val SUB_FREESTYLE = 0x08
    private const val SUB_ELLIPTICAL = 0x0B
    private const val SUB_OUTDOOR_WALKING_V2 = 0x16
    private const val SUB_OUTDOOR_CYCLING = 0x17

    private val RUN_WALK_GROUP_BYTES = intArrayOf(1, 1, 1, 1, 1, 4, 1, 1, 2, 2, 2, 2, 2)

    private class Layout(
        val code: Int,
        val recordSize: Int,
        val segmentHeaderSize: Int,
        val tsPos: Int,
        val nrPos: Int,
        val signature: ByteArray
    )

    fun parse(fileId: XiaomiActivityFileId, data: ByteArray): ParsedWorkoutFile.Details? {
        if (data.size < 8 + 4) return null
        return runCatching {
            val version = fileId.version
            val subtype = fileId.subtypeCode

            if (subtype == SUB_OUTDOOR_WALKING_V2 && (version == 5 || version == 8)) {
                return parseRunWalk(fileId, data)
            }
            val layout = resolveLayout(fileId, data) ?: return null
            if (!signatureMatches(data, layout.signature)) return null

            val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            buf.limit(data.size - 4)
            buf.position(7)
            buf.get() // padding
            buf.position(8 + layout.signature.size)

            val samples = ArrayList<WorkoutDetailSample>()
            while (buf.remaining() >= layout.segmentHeaderSize) {
                val segStart = buf.position()
                val header = ByteArray(layout.segmentHeaderSize)
                buf.get(header)
                val hb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
                var nr = hb.getInt(layout.nrPos)
                val ts = hb.getInt(layout.tsPos)
                if (nr < 0) break
                val maxRecords = buf.remaining() / layout.recordSize
                if (nr > maxRecords) nr = maxRecords
                repeat(nr) { i ->
                    val rec = ByteArray(layout.recordSize)
                    buf.get(rec)
                    val sampleTime = (ts.toLong() + i) * 1000L
                    samples.add(decodeRecord(layout.code, rec, sampleTime))
                }
                if (buf.position() == segStart) break
            }
            val valid = samples.filter { it.hr != null || it.cadence != null || it.speedMps != null }
            if (valid.isEmpty()) null else ParsedWorkoutFile.Details(fileId.timestampMs, valid)
        }.getOrNull()
    }

    private fun signatureMatches(data: ByteArray, signature: ByteArray): Boolean {
        if (data.size < 8 + signature.size) return false
        for (i in signature.indices) {
            if (data[8 + i] != signature[i]) return false
        }
        return true
    }

    private fun sameFieldGroups(data: ByteArray, bitmap: ByteArray): Boolean {
        if (data.size < 8 + bitmap.size) return false
        for (i in bitmap.indices) {
            if ((data[8 + i].toInt() and 0x88) != (bitmap[i].toInt() and 0x88)) return false
        }
        return true
    }

    private fun resolveLayout(fileId: XiaomiActivityFileId, data: ByteArray): Layout? {
        val v = fileId.version
        val sub = fileId.subtypeCode
        return when (v) {
            1 -> when {
                sub == SUB_OUTDOOR_WALKING_V1 && sameFieldGroups(data, byteArrayOf(0xEC.toByte(), 0xFC.toByte())) ->
                    Layout(102, 4, 12, 8, 4, data.copyOfRange(8, 10))
                data.size >= 10 && data[8] == 0xCC.toByte() && data[9] == 0xF0.toByte() ->
                    Layout(101, 3, 12, 8, 4, byteArrayOf(0xCC.toByte(), 0xF0.toByte()))
                else -> null
            }
            2 -> Layout(2, 2, 9, 4, 0, byteArrayOf(0xC0.toByte()))
            3 -> when {
                data.size >= 11 && data[8] == 0xCC.toByte() && data[9] == 0xCC.toByte() && data[10] == 0xC0.toByte() ->
                    Layout(3, 6, 17, 8, 4, byteArrayOf(0xCC.toByte(), 0xCC.toByte(), 0xC0.toByte()))
                sub == SUB_FREESTYLE && sameFieldGroups(data, byteArrayOf(0xFF.toByte(), 0xBB.toByte())) ->
                    Layout(103, 4, 9, 4, 0, data.copyOfRange(8, 10))
                sub == SUB_OUTDOOR_CYCLING && sameFieldGroups(data, byteArrayOf(0xDF.toByte(), 0xCF.toByte(), 0xFB.toByte())) ->
                    Layout(113, 7, 17, 8, 4, data.copyOfRange(8, 11))
                sub == SUB_ELLIPTICAL && sameFieldGroups(data, byteArrayOf(0xFF.toByte(), 0xFF.toByte())) ->
                    Layout(111, 3, 9, 4, 0, data.copyOfRange(8, 10))
                else -> null
            }
            4 -> if (sub == SUB_FREESTYLE &&
                sameFieldGroups(data, byteArrayOf(0xFF.toByte(), 0xBB.toByte()))
            ) {
                Layout(103, 4, 13, 4, 0, data.copyOfRange(8, 10))
            } else null
            5 -> when {
                data.size >= 13 && data[8] == 0xEC.toByte() && data[9] == 0xCC.toByte() &&
                    data[10] == 0xC0.toByte() && data[11] == 0x0C.toByte() && data[12] == 0xC0.toByte() ->
                    Layout(5, 8, 17, 8, 4, byteArrayOf(0xEC.toByte(), 0xCC.toByte(), 0xC0.toByte(), 0x0C.toByte(), 0xC0.toByte()))
                sub == SUB_OUTDOOR_CYCLING && sameFieldGroups(data, byteArrayOf(0xDF.toByte(), 0xCF.toByte(), 0xFB.toByte())) ->
                    Layout(113, 7, 23, 8, 4, data.copyOfRange(8, 11))
                else -> null
            }
            6 -> if (sub == SUB_INDOOR_CYCLING &&
                sameFieldGroups(data, byteArrayOf(0xDF.toByte(), 0xBB.toByte(), 0xBB.toByte(), 0xBF.toByte()))
            ) {
                Layout(116, 9, 13, 4, 0, data.copyOfRange(8, 12))
            } else null
            9 -> Layout(
                109, 25, 27, 8, 4,
                byteArrayOf(0xFF.toByte(), 0xFF.toByte(), 0xF8.toByte(), 0xBF.toByte(), 0xFB.toByte(), 0xBB.toByte(), 0xBF.toByte())
            )
            else -> null
        }
    }

    private fun u8(rec: ByteArray, i: Int): Int? = rec.getOrNull(i)?.toInt()?.and(0xFF)

    private fun u16(rec: ByteArray, i: Int): Int? {
        val b0 = u8(rec, i) ?: return null
        val b1 = u8(rec, i + 1) ?: return null
        return b0 or (b1 shl 8)
    }

    private fun decodeRecord(code: Int, rec: ByteArray, timestampMs: Long): WorkoutDetailSample {
        return when (code) {
            2 -> WorkoutDetailSample(timestampMs, hr = u8(rec, 0)?.takeIf { it in 20..250 })
            3 -> WorkoutDetailSample(timestampMs, hr = u8(rec, 1)?.takeIf { it in 20..250 })
            4 -> WorkoutDetailSample(
                timestampMs,
                hr = u8(rec, 0)?.takeIf { it in 20..250 },
                cadence = u8(rec, 2)?.takeIf { it > 0 }
            )
            5 -> WorkoutDetailSample(
                timestampMs,
                hr = u8(rec, 1)?.takeIf { it in 20..250 },
                cadence = u8(rec, 5)?.takeIf { it > 0 }
            )
            6 -> WorkoutDetailSample(
                timestampMs,
                hr = u8(rec, 1)?.takeIf { it in 20..250 },
                cadence = u8(rec, 9)?.takeIf { it > 0 }
            )
            9 -> WorkoutDetailSample(
                timestampMs,
                hr = u8(rec, 1)?.takeIf { it in 20..250 },
                cadence = u8(rec, 9)?.takeIf { it > 0 }
            )
            101, 109, 116 -> WorkoutDetailSample(timestampMs, hr = u8(rec, 1)?.takeIf { it in 20..250 })
            // Outdoor walking v1 (Redmi Watch 2 Lite, e.g. EC CC bitmap): 4-byte record.
            // byte 0 packs calories/steps nibbles, byte 1 HR, byte 2 height change,
            // byte 3 distance in this second in decimetres -> m/s for that second.
            102 -> WorkoutDetailSample(
                timestampMs,
                hr = u8(rec, 1)?.takeIf { it in 20..250 },
                speedMps = u8(rec, 3)?.let { it * 0.1f }?.takeIf { it > 0f && it < 20f }
            )
            103 -> WorkoutDetailSample(timestampMs, hr = u8(rec, 0)?.takeIf { it in 20..250 })
            111 -> WorkoutDetailSample(
                timestampMs,
                hr = u8(rec, 1)?.takeIf { it in 20..250 },
                cadence = u8(rec, 2)?.takeIf { it > 0 }
            )
            113 -> WorkoutDetailSample(
                timestampMs,
                hr = u8(rec, 1)?.takeIf { it in 20..250 },
                speedMps = u16(rec, 4)?.let { it / 36f }?.takeIf { it > 0f && it < 50f }
            )
            114 -> WorkoutDetailSample(
                timestampMs,
                hr = u8(rec, 0)?.takeIf { it in 20..250 },
                cadence = u16(rec, 2)?.takeIf { it > 0 }
            )
            else -> WorkoutDetailSample(timestampMs)
        }
    }

    private fun parseRunWalk(fileId: XiaomiActivityFileId, data: ByteArray): ParsedWorkoutFile.Details? {
        if (data.size < 8 + 5 + 4) return null
        val v = fileId.version
        val bitmapSize = if (v == 5) 5 else 7
        val groupCount = if (v == 5) 9 else RUN_WALK_GROUP_BYTES.size
        val segmentHeaderSize = if (v == 5) 17 else 27
        val bitmap = data.copyOfRange(8, 8 + bitmapSize)
        var recordSize = 0
        for (group in 0 until groupCount) {
            val nibble = if (group % 2 == 0) bitmap[group / 2].toInt() and 0xF0 shr 4 else bitmap[group / 2].toInt() and 0x0F
            if (nibble and 8 != 0) recordSize += RUN_WALK_GROUP_BYTES[group]
        }
        if (recordSize <= 0) return null

        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        buf.limit(data.size - 4)
        buf.position(8 + bitmapSize)
        val groups = ComplexGroups(bitmap, buf)
        val samples = ArrayList<WorkoutDetailSample>()
        while (buf.remaining() >= segmentHeaderSize) {
            val segStart = buf.position()
            val header = ByteArray(segmentHeaderSize)
            buf.get(header)
            val hb = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN)
            val nr = hb.getInt(4)
            var ts = hb.getInt(8)
            if (nr <= 0 || nr.toLong() * recordSize > buf.remaining()) break
            repeat(nr) {
                groups.reset()
                var hr: Int? = null
                var cadence: Int? = null
                for (group in 0 until groupCount) {
                    if (!groups.nextGroup(RUN_WALK_GROUP_BYTES[group] * 8)) continue
                    when (group) {
                        1 -> hr = groups.get(0, 8).takeIf { it in 20..250 }
                        7 -> cadence = groups.get(0, 8).takeIf { it > 0 }
                    }
                }
                samples.add(WorkoutDetailSample(ts * 1000L, hr, cadence))
                ts++
            }
            if (buf.position() == segStart) break
        }
        val valid = samples.filter { it.hr != null || it.cadence != null }
        return if (valid.isEmpty()) null else ParsedWorkoutFile.Details(fileId.timestampMs, valid)
    }

    private class ComplexGroups(private val header: ByteArray, private val buf: ByteBuffer) {
        private var currentGroup = -1
        private var currentGroupBits = 0
        private var currentVal = 0

        fun reset() {
            currentGroup = -1
            currentGroupBits = 0
            currentVal = 0
        }

        fun nextGroup(nBits: Int): Boolean {
            currentGroup++
            if (currentGroup >= header.size * 2) {
                consume(nBits)
                return false
            }
            if (currentNibble() and 8 == 0) return false
            currentGroupBits = nBits
            currentVal = consume(nBits)
            return currentNibble() and 8 != 0
        }

        private fun consume(nBits: Int): Int = when (nBits) {
            8 -> buf.get().toInt() and 0xFF
            16 -> buf.short.toInt() and 0xFFFF
            32 -> buf.int
            else -> throw IllegalArgumentException("Unsupported bits $nBits")
        }

        private fun currentNibble(): Int {
            val idx = currentGroup / 2
            return if (currentGroup % 2 == 0) (header[idx].toInt() and 0xF0) shr 4 else header[idx].toInt() and 0x0F
        }

        fun get(idx: Int, nBits: Int): Int {
            val shift = currentGroupBits - idx - nBits
            val mask = ((1 shl nBits) - 1) shl shift
            return (currentVal and mask) ushr shift
        }
    }
}
