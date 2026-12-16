package app.aerion.data

import java.io.ByteArrayOutputStream
import java.nio.ByteBuffer
import java.nio.ByteOrder

/**
 * Minimal FIT encoder/decoder for Aerion ride sessions.
 * Writes file_id, record, lap, session and activity messages and reads back
 * timestamped heart-rate records. Intended for interoperability with common
 * FIT tools, not full FIT profile coverage.
 */
object FitCodec {
    private const val FIT_EPOCH_OFFSET = 631065600L
    private const val GLOBAL_FILE_ID = 0
    private const val GLOBAL_RECORD = 20
    private const val GLOBAL_LAP = 19
    private const val GLOBAL_SESSION = 18
    private const val GLOBAL_ACTIVITY = 34

    private const val BASE_ENUM = 0x00
    private const val BASE_UINT8 = 0x02
    private const val BASE_UINT16 = 0x84
    private const val BASE_UINT32 = 0x86

    private data class FieldDef(val num: Int, val size: Int, val baseType: Int)

    fun exportSession(session: CyclingSession, samples: List<HrSample>): ByteArray {
        val data = ByteArrayOutputStream()
        val ordered = samples.sortedBy { it.timestampMs }

        writeDefinition(data, localType = 0, globalNum = GLOBAL_FILE_ID, fields = listOf(
            FieldDef(0, 1, BASE_ENUM), // type
            FieldDef(1, 2, BASE_UINT16), // manufacturer
            FieldDef(2, 2, BASE_UINT16), // product
            FieldDef(4, 4, BASE_UINT32), // time_created
            FieldDef(3, 4, BASE_UINT32) // serial_number
        ))
        val created = fitTimestamp(session.startedAtMs)
        data.write(0)
        data.write(4) // activity
        writeU16(data, 1) // development manufacturer
        writeU16(data, 1)
        writeU32(data, created)
        writeU32(data, (session.id and 0xFFFFFFFFL).toInt())

        writeDefinition(data, localType = 1, globalNum = GLOBAL_RECORD, fields = listOf(
            FieldDef(253, 4, BASE_UINT32), // timestamp
            FieldDef(3, 1, BASE_UINT8) // heart_rate
        ))
        ordered.forEach { sample ->
            data.write(1)
            writeU32(data, fitTimestamp(sample.timestampMs))
            data.write(sample.bpm.coerceIn(0, 255))
        }

        writeDefinition(data, localType = 2, globalNum = GLOBAL_LAP, fields = listOf(
            FieldDef(2, 4, BASE_UINT32), // start_time
            FieldDef(253, 4, BASE_UINT32), // timestamp
            FieldDef(7, 4, BASE_UINT32), // total_elapsed_time (ms)
            FieldDef(8, 4, BASE_UINT32), // total_timer_time (ms)
            FieldDef(16, 1, BASE_UINT8), // avg_heart_rate
            FieldDef(17, 1, BASE_UINT8) // max_heart_rate
        ))
        data.write(2)
        writeU32(data, fitTimestamp(session.startedAtMs))
        writeU32(data, fitTimestamp(session.endedAtMs))
        writeU32(data, session.durationSeconds * 1000)
        writeU32(data, session.durationSeconds * 1000)
        data.write(session.avgHr.coerceIn(0, 255))
        data.write(session.maxHr.coerceIn(0, 255))

        writeDefinition(data, localType = 3, globalNum = GLOBAL_SESSION, fields = listOf(
            FieldDef(253, 4, BASE_UINT32),
            FieldDef(2, 4, BASE_UINT32),
            FieldDef(5, 1, BASE_ENUM), // sport
            FieldDef(7, 4, BASE_UINT32),
            FieldDef(8, 4, BASE_UINT32),
            FieldDef(16, 1, BASE_UINT8),
            FieldDef(17, 1, BASE_UINT8),
            FieldDef(9, 4, BASE_UINT32) // total_distance (cm)
        ))
        data.write(3)
        writeU32(data, fitTimestamp(session.endedAtMs))
        writeU32(data, fitTimestamp(session.startedAtMs))
        data.write(2) // cycling
        writeU32(data, session.durationSeconds * 1000)
        writeU32(data, session.durationSeconds * 1000)
        data.write(session.avgHr.coerceIn(0, 255))
        data.write(session.maxHr.coerceIn(0, 255))
        writeU32(data, 0)

        writeDefinition(data, localType = 4, globalNum = GLOBAL_ACTIVITY, fields = listOf(
            FieldDef(253, 4, BASE_UINT32),
            FieldDef(0, 4, BASE_UINT32), // total_timer_time
            FieldDef(1, 2, BASE_UINT16), // num_sessions
            FieldDef(2, 1, BASE_ENUM), // type
            FieldDef(3, 1, BASE_ENUM) // event
            , FieldDef(4, 1, BASE_ENUM) // event_type
        ))
        data.write(4)
        writeU32(data, fitTimestamp(session.endedAtMs))
        writeU32(data, session.durationSeconds * 1000)
        writeU16(data, 1)
        data.write(1) // manual
        data.write(0) // timer
        data.write(0) // stop

        val dataBytes = data.toByteArray()
        val header = ByteArray(14)
        header[0] = 14
        header[1] = 0x10
        ByteBuffer.wrap(header, 2, 2).order(ByteOrder.LITTLE_ENDIAN).putShort(0x0854.toShort())
        ByteBuffer.wrap(header, 4, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(dataBytes.size)
        ".FIT".toByteArray(Charsets.US_ASCII).copyInto(header, 8, 0, 4)
        val headerCrc = crc16(header, 0, 12)
        ByteBuffer.wrap(header, 12, 2).order(ByteOrder.LITTLE_ENDIAN).putShort(headerCrc.toShort())

        val out = ByteArrayOutputStream()
        out.write(header)
        out.write(dataBytes)
        val totalCrc = crc16(out.toByteArray(), 0, header.size + dataBytes.size)
        val crcBytes = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(totalCrc.toShort()).array()
        out.write(crcBytes)
        return out.toByteArray()
    }

    fun importSession(
        bytes: ByteArray,
        targetLow: Int = 120,
        targetHigh: Int = 140
    ): CyclingSession? {
        if (bytes.size < 14) return null
        val headerSize = bytes[0].toInt() and 0xFF
        if (headerSize < 12 || bytes.size < headerSize + 2) return null
        val dataSize = ByteBuffer.wrap(bytes, 4, 4).order(ByteOrder.LITTLE_ENDIAN).int
        if (dataSize < 0 || headerSize + dataSize + 2 > bytes.size) return null
        val end = headerSize + dataSize
        val storedCrc = readU16(bytes, end)
        if (crc16(bytes, 0, end) != storedCrc) return null
        val defs = HashMap<Int, Pair<Int, List<FieldDef>>>()
        val samples = ArrayList<HrSample>()
        var sessionStartMs: Long? = null
        var sessionEndMs: Long? = null
        var sessionElapsedSec: Int? = null
        var sessionAvgHr: Int? = null
        var sessionMaxHr: Int? = null

        var pos = headerSize
        while (pos < end) {
            val header = bytes[pos].toInt() and 0xFF
            pos++
            if (header and 0x80 != 0) {
                // compressed timestamp header not emitted by this writer; skip unsupported
                return null
            }
            val isDefinition = header and 0x40 != 0
            val localType = header and 0x0F
            if (isDefinition) {
                if (pos + 5 > end) break
                val arch = bytes[pos + 1].toInt() and 0xFF
                val globalNum = readU16(bytes, pos + 2)
                val fieldCount = bytes[pos + 4].toInt() and 0xFF
                pos += 5
                val fields = ArrayList<FieldDef>()
                repeat(fieldCount) {
                    if (pos + 3 > end) return null
                    fields.add(FieldDef(bytes[pos].toInt() and 0xFF, bytes[pos + 1].toInt() and 0xFF, bytes[pos + 2].toInt() and 0xFF))
                    pos += 3
                }
                @Suppress("UNUSED_VARIABLE")
                val unusedArch = arch
                defs[localType] = globalNum to fields
            } else {
                val (globalNum, fields) = defs[localType] ?: return null
                val values = HashMap<Int, Long>()
                for (field in fields) {
                    if (pos + field.size > end) return null
                    val v = readField(bytes, pos, field.size, field.baseType)
                    values[field.num] = v
                    pos += field.size
                }
                when (globalNum) {
                    GLOBAL_RECORD -> {
                        val ts = values[253] ?: continue
                        val hr = values[3]?.toInt() ?: continue
                        if (hr in 20..250 && ts > 0) {
                            samples.add(
                                HrSample(
                                    timestampMs = unixFromFit(ts),
                                    bpm = hr,
                                    steps = 0
                                )
                            )
                        }
                    }
                    GLOBAL_SESSION -> {
                        values[2]?.let { sessionStartMs = unixFromFit(it) }
                        values[253]?.let { sessionEndMs = unixFromFit(it) }
                        values[8]?.let { sessionElapsedSec = (it / 1000).toInt() }
                        values[7]?.let { if (sessionElapsedSec == null) sessionElapsedSec = (it / 1000).toInt() }
                        values[16]?.let { sessionAvgHr = it.toInt() }
                        values[17]?.let { sessionMaxHr = it.toInt() }
                    }
                }
            }
        }
        val start = sessionStartMs ?: samples.firstOrNull()?.timestampMs ?: return null
        val endMs = sessionEndMs ?: samples.lastOrNull()?.timestampMs ?: start
        val duration = when {
            sessionElapsedSec != null && sessionElapsedSec!! > 0 -> sessionElapsedSec!!
            endMs > start -> ((endMs - start) / 1000L).toInt()
            samples.size >= 2 -> ((samples.last().timestampMs - samples.first().timestampMs) / 1000L).toInt()
            else -> 0
        }
        if (duration <= 0) return null
        val hrs = samples.map { it.bpm }.ifEmpty { listOfNotNull(sessionAvgHr) }
        val avgHr = sessionAvgHr ?: hrs.takeIf { it.isNotEmpty() }?.average()?.toInt() ?: 0
        val maxHr = sessionMaxHr ?: hrs.maxOrNull() ?: avgHr
        val minHr = hrs.minOrNull() ?: avgHr
        var below = 0
        var inTarget = 0
        var above = 0
        val ordered = samples.sortedBy { it.timestampMs }
        ordered.forEachIndexed { idx, sample ->
            val next = ordered.getOrNull(idx + 1)?.timestampMs ?: (start + duration * 1000L)
            val sec = ((next - sample.timestampMs).coerceIn(1000L, 5000L) / 1000L).toInt()
            when {
                sample.bpm < targetLow -> below += sec
                sample.bpm > targetHigh -> above += sec
                else -> inTarget += sec
            }
        }
        return CyclingSession(
            startedAtMs = start,
            endedAtMs = start + duration * 1000L,
            durationSeconds = duration,
            targetLow = targetLow,
            targetHigh = targetHigh,
            timeBelowSeconds = below,
            timeInTargetSeconds = inTarget,
            timeAboveSeconds = above,
            avgHr = avgHr,
            minHr = minHr,
            maxHr = maxHr,
            hrr60s = null,
            cardiacDriftPercent = null,
            trimp = RideAnalytics.computeEstimatedTrimp(below, inTarget, above),
            rpe = null,
            talkTest = null,
            notes = "Imported from FIT",
            resistanceLabel = null,
            samples = samples
        )
    }

    private fun fitTimestamp(unixMs: Long): Int =
        ((unixMs / 1000L) + FIT_EPOCH_OFFSET).coerceAtLeast(0L).toInt()

    private fun unixFromFit(fitSeconds: Long): Long =
        (fitSeconds - FIT_EPOCH_OFFSET) * 1000L

    private fun writeDefinition(out: ByteArrayOutputStream, localType: Int, globalNum: Int, fields: List<FieldDef>) {
        out.write(0x40 or (localType and 0x0F))
        out.write(0) // reserved
        out.write(0) // little endian
        writeU16(out, globalNum)
        out.write(fields.size)
        fields.forEach { f ->
            out.write(f.num)
            out.write(f.size)
            out.write(f.baseType)
        }
    }

    private fun writeU16(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v shr 8) and 0xFF)
    }

    private fun writeU32(out: ByteArrayOutputStream, v: Int) {
        out.write(v and 0xFF)
        out.write((v shr 8) and 0xFF)
        out.write((v shr 16) and 0xFF)
        out.write((v shr 24) and 0xFF)
    }

    private fun readU16(bytes: ByteArray, off: Int): Int =
        (bytes[off].toInt() and 0xFF) or ((bytes[off + 1].toInt() and 0xFF) shl 8)

    private fun readField(bytes: ByteArray, off: Int, size: Int, baseType: Int): Long {
        var value = 0L
        for (i in 0 until size.coerceAtMost(8)) {
            value = value or ((bytes[off + i].toLong() and 0xFF) shl (8 * i))
        }
        return value
    }

    private fun crc16(bytes: ByteArray, offset: Int, length: Int): Int {
        val table = intArrayOf(
            0x0000, 0xCC01, 0xD801, 0x1400, 0xF001, 0x3C00, 0x2800, 0xE401,
            0xA001, 0x6C00, 0x7800, 0xB401, 0x5000, 0x9C01, 0x8801, 0x4400
        )
        var crc = 0
        for (i in offset until offset + length) {
            val b = bytes[i].toInt() and 0xFF
            var tmp = table[crc and 0x0F]
            crc = (crc shr 4) and 0x0FFF
            crc = crc xor tmp
            tmp = table[crc and 0x0F]
            crc = (crc shr 4) and 0x0FFF
            crc = crc xor tmp
            tmp = table[(crc xor (b and 0x0F)) and 0x0F]
            crc = (crc shr 4) and 0x0FFF
            crc = crc xor tmp
            tmp = table[(crc xor ((b shr 4) and 0x0F)) and 0x0F]
            crc = (crc shr 4) and 0x0FFF
            crc = crc xor tmp
        }
        return crc and 0xFFFF
    }
}
