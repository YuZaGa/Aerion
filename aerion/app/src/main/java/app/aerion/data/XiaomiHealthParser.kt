package app.aerion.data

import android.content.Context
import android.util.Log
import app.aerion.sleep.StageEngine
import app.aerion.sleep.StageSegment
import app.aerion.sleep.StageSummary
import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.zip.CRC32

/**
 * Pure-Kotlin port of the Gadgetbridge Xiaomi activity parsers needed for
 * Redmi Watch 2 Lite health sync:
 *  - ACTIVITY_DAILY details (1-min HR/steps/calories/stress/SpO2)
 *  - ACTIVITY_DAILY summary (resting HR, stress, SpO2, calories, steps)
 *  - ACTIVITY_MANUAL_SAMPLES v1/v2 (spot HR/SpO2/stress/temperature)
 *  - ACTIVITY_SLEEP / ACTIVITY_SLEEP_STAGES (bedtime, sleep totals, stages)
 *
 * Source reference: Gadgetbridge Xiaomi activity parsers (AGPL-3.0).
 */
data class XiaomiActivityFileId(
    val timestampMs: Long,
    val timezone: Int,
    val typeCode: Int,
    val subtypeCode: Int,
    val detailTypeCode: Int,
    val version: Int
) : Comparable<XiaomiActivityFileId> {
    fun toBytes(): ByteArray {
        val buf = ByteBuffer.allocate(7).order(ByteOrder.LITTLE_ENDIAN)
        buf.putInt((timestampMs / 1000L).toInt())
        buf.put(timezone.toByte())
        buf.put(version.toByte())
        buf.put(((typeCode shl 7) or (subtypeCode shl 2) or detailTypeCode).toByte())
        return buf.array()
    }

    private fun fetchOrder(): Int = when (detailTypeCode) {
        1 -> 0 // summary first
        0 -> 1 // details
        2 -> 2 // gps
        else -> 3
    }

    override fun compareTo(other: XiaomiActivityFileId): Int {
        compareValues(timestampMs, other.timestampMs).let { if (it != 0) return it }
        compareValues(timezone, other.timezone).let { if (it != 0) return it }
        compareValues(typeCode, other.typeCode).let { if (it != 0) return it }
        compareValues(subtypeCode, other.subtypeCode).let { if (it != 0) return it }
        compareValues(fetchOrder(), other.fetchOrder()).let { if (it != 0) return it }
        return compareValues(version, other.version)
    }

    companion object {
        fun fromBytes(bytes: ByteArray, offset: Int = 0): XiaomiActivityFileId {
            val buf = ByteBuffer.wrap(bytes, offset, 7).order(ByteOrder.LITTLE_ENDIAN)
            val ts = buf.int.toLong() and 0xFFFFFFFFL
            val tz = buf.get().toInt() and 0xFF
            val version = buf.get().toInt() and 0xFF
            val flags = buf.get().toInt() and 0xFF
            val type = (flags shr 7) and 1
            val subtype = (flags and 127) shr 2
            val detail = flags and 3
            return XiaomiActivityFileId(ts * 1000L, tz, type, subtype, detail, version)
        }
    }
}

sealed interface ParsedHealthFile {
    data class DailyDetails(val dateIso: String, val samples: List<HealthSample>) : ParsedHealthFile
    data class DailySummary(val daily: DailyHealth) : ParsedHealthFile
    data class ManualSamples(val samples: List<ManualSample>) : ParsedHealthFile
    data class Sleep(
        val session: SleepSession,
        val stages: List<SleepStageSample> = emptyList()
    ) : ParsedHealthFile
}

object XiaomiHealthParser {
    private const val TAG = "AerionHealthParser"
    private const val TYPE_ACTIVITY = 0
    private const val SUBTYPE_DAILY = 0
    private const val SUBTYPE_SLEEP_STAGES = 3
    private const val SUBTYPE_MANUAL_SAMPLES = 6
    private const val SUBTYPE_SLEEP = 8
    private const val DETAIL_DETAILS = 0
    private const val DETAIL_SUMMARY = 1

    fun parse(data: ByteArray, context: Context? = null): ParsedHealthFile? {
        if (data.size < 13) return null
        if (!hasValidCrc(data)) return null
        val fileId = XiaomiActivityFileId.fromBytes(data, 0)
        if (fileId.typeCode != TYPE_ACTIVITY) return null

        return runCatching {
            when {
                fileId.subtypeCode == SUBTYPE_DAILY && fileId.detailTypeCode == DETAIL_DETAILS ->
                    parseDailyDetails(fileId, data)
                fileId.subtypeCode == SUBTYPE_DAILY && fileId.detailTypeCode == DETAIL_SUMMARY ->
                    parseDailySummary(fileId, data)
                fileId.subtypeCode == SUBTYPE_SLEEP_STAGES && fileId.detailTypeCode == DETAIL_DETAILS ->
                    parseSleepStages(fileId, data)
                fileId.subtypeCode == SUBTYPE_MANUAL_SAMPLES && fileId.detailTypeCode == DETAIL_DETAILS ->
                    parseManualSamples(fileId, data)
                fileId.subtypeCode == SUBTYPE_SLEEP ->
                    parseSleepDetails(fileId, data, context)
                else -> null
            }
        }.getOrNull()
    }

    private fun hasValidCrc(data: ByteArray): Boolean {
        return runCatching {
            val crc = CRC32()
            crc.update(data, 0, data.size - 4)
            val expected = ByteBuffer.wrap(data, data.size - 4, 4)
                .order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
            crc.value == expected
        }.getOrDefault(false)
    }

    private fun isoDate(timestampMs: Long): String =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(timestampMs))

    // ---- ACTIVITY_DAILY DETAILS ----

    private class ComplexActivityParser(
        private val header: ByteArray,
        private val buf: ByteBuffer
    ) {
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
            if ((currentNibble() and 8) == 0) return false
            currentGroupBits = nBits
            currentVal = consume(nBits)
            return (currentNibble() and 8) != 0
        }

        private fun consume(nBits: Int): Int = when (nBits) {
            8 -> buf.get().toInt() and 0xFF
            16 -> buf.short.toInt() and 0xFFFF
            32 -> buf.int
            else -> throw IllegalArgumentException("Unsupported bits $nBits")
        }

        private fun currentNibble(): Int {
            val headerByte = currentGroup / 2
            return if (currentGroup % 2 == 0) {
                (header[headerByte].toInt() and 0xF0) shr 4
            } else {
                header[headerByte].toInt() and 0x0F
            }
        }

        fun hasFirst(): Boolean = isValid(0)
        fun hasSecond(): Boolean = isValid(1)
        fun hasThird(): Boolean = isValid(2)
        private fun isValid(idx: Int): Boolean = (currentNibble() and (1 shl (2 - idx))) != 0
        fun get(idx: Int, nBits: Int): Int {
            val shift = currentGroupBits - idx - nBits
            val mask = ((1 shl nBits) - 1) shl shift
            return (currentVal and mask) ushr shift
        }
    }

    private fun parseDailyDetails(fileId: XiaomiActivityFileId, data: ByteArray): ParsedHealthFile? {
        val headerSize = when (fileId.version) {
            1, 2 -> 4
            3 -> 5
            4 -> 6
            else -> return null
        }
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        buf.limit(data.size - 4)
        buf.position(7)
        val padding = buf.get()
        if (padding.toInt() != 0) return null
        if (buf.remaining() < headerSize) return null
        val header = ByteArray(headerSize)
        buf.get(header)
        val parser = ComplexActivityParser(header, buf)
        val samples = ArrayList<HealthSample>()
        var timestamp = fileId.timestampMs
        val firstDate = isoDate(timestamp)
        while (buf.hasRemaining()) {
            val startPos = buf.position()
            parser.reset()

            var steps: Int? = null
            var activeCalories: Int? = null
            var distanceCm: Int? = null
            var heartRate: Int? = null
            var energy: Int? = null
            var stress: Int? = null
            var spo2: Int? = null
            var includeExtraEntry = 0

            if (parser.nextGroup(16)) {
                if (parser.hasSecond()) includeExtraEntry = parser.get(1, 1)
                if (parser.hasThird()) steps = parser.get(2, 14)
            }
            if (parser.nextGroup(8)) {
                if (parser.hasSecond()) activeCalories = parser.get(2, 6)
            }
            if (parser.nextGroup(8)) {
                // activity type (not stored)
            }
            if (parser.nextGroup(16)) {
                if (parser.hasFirst()) distanceCm = parser.get(0, 16) * 100
            }
            if (parser.nextGroup(8)) {
                if (parser.hasFirst()) heartRate = parser.get(0, 8)
            }
            if (parser.nextGroup(8)) {
                if (parser.hasFirst()) energy = parser.get(0, 8)
            }
            if (parser.nextGroup(16)) {
                // reserved
            }
            if (fileId.version >= 3) {
                if (parser.nextGroup(8)) {
                    if (parser.hasFirst()) spo2 = parser.get(0, 8)
                }
                if (parser.nextGroup(8)) {
                    if (parser.hasFirst()) {
                        val s = parser.get(0, 8)
                        if (s != 255) stress = s
                    }
                }
            }
            if (includeExtraEntry == 1) {
                if (!buf.hasRemaining()) break
                buf.get()
            }
            if (fileId.version >= 4) {
                parser.nextGroup(16) // light
                parser.nextGroup(16) // body momentum
            }
            if (buf.position() == startPos) break

            val sample = HealthSample(
                timestampMs = timestamp,
                steps = steps?.takeIf { it > 0 },
                activeCalories = activeCalories?.takeIf { it > 0 },
                distanceCm = distanceCm?.takeIf { it > 0 },
                heartRate = heartRate?.takeIf { it in 1..250 },
                stress = stress?.takeIf { it in 1..100 },
                spo2 = spo2?.takeIf { it in 50..100 },
                energy = energy?.takeIf { it > 0 }
            )
            if (sample.steps != null || sample.activeCalories != null || sample.heartRate != null ||
                sample.stress != null || sample.spo2 != null || sample.distanceCm != null
            ) {
                samples.add(sample)
            }
            timestamp += 60_000L
        }
        if (samples.isEmpty()) return null
        return ParsedHealthFile.DailyDetails(firstDate, samples)
    }

    // ---- ACTIVITY_DAILY SUMMARY ----

    private fun parseDailySummary(fileId: XiaomiActivityFileId, data: ByteArray): ParsedHealthFile? {
        val version = fileId.version
        val headerSize = when (version) {
            2 -> 2
            3, 4 -> 3
            5 -> 4
            else -> return null
        }
        val slotCount = when (version) {
            2 -> 15
            5 -> 32
            else -> 21
        }
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        buf.position(7)
        if (buf.get().toInt() != 0) return null
        if (buf.remaining() < headerSize) return null
        val header = ByteArray(headerSize)
        buf.get(header)
        if (header.all { it.toInt() == 0 }) return null

        fun valid(slot: Int): Boolean {
            val idx = slot / 8
            if (idx < 0 || idx >= header.size) return false
            return (header[idx].toInt() and (1 shl (7 - (slot % 8)))) != 0
        }

        var steps: Int? = null
        var activeCalories: Int? = null
        var restingHr: Int? = null
        var maxHr: Int? = null
        var minHr: Int? = null
        var avgHr: Int? = null
        var hrMaxTsMs: Long? = null
        var hrMinTsMs: Long? = null
        var stressAvg: Int? = null
        var stressMax: Int? = null
        var stressMin: Int? = null
        var standingHoursBitmap: Int? = null
        var totalCalories: Int? = null
        var recoveryHours: Int? = null
        var spo2Max: Int? = null
        var spo2MaxTsMs: Long? = null
        var spo2Min: Int? = null
        var spo2MinTsMs: Long? = null
        var spo2Avg: Int? = null
        var trainingLoadDay: Int? = null
        var trainingLoadWeek: Int? = null
        var trainingLoadLevel: Int? = null
        var vitalityLight: Int? = null
        var vitalityModerate: Int? = null
        var vitalityHigh: Int? = null
        var vitalityCurrent: Int? = null

        try {
            for (slot in 0 until slotCount) {
                val ok = valid(slot)
                when (slot) {
                    0 -> { val v = buf.int; if (ok && v >= 0) steps = v }
                    1 -> { val v = buf.short.toInt() and 0xFFFF; if (ok) activeCalories = v }
                    2 -> buf.get()
                    3 -> { val v = buf.get().toInt() and 0xFF; if (ok && v in 30..240) restingHr = v }
                    4 -> { val v = buf.get().toInt() and 0xFF; if (ok && v in 30..240) maxHr = v }
                    5 -> { val v = buf.int; if (ok && v > 0) hrMaxTsMs = v.toLong() * 1000L }
                    6 -> { val v = buf.get().toInt() and 0xFF; if (ok && v in 30..240) minHr = v }
                    7 -> { val v = buf.int; if (ok && v > 0) hrMinTsMs = v.toLong() * 1000L }
                    8 -> { val v = buf.get().toInt() and 0xFF; if (ok && v in 30..240) avgHr = v }
                    9 -> { val v = buf.get().toInt() and 0xFF; if (ok && v in 1..100) stressAvg = v }
                    10 -> { val v = buf.get().toInt() and 0xFF; if (ok && v in 1..100) stressMax = v }
                    11 -> { val v = buf.get().toInt() and 0xFF; if (ok && v in 1..100) stressMin = v }
                    12 -> {
                        val b0 = buf.get().toInt() and 0xFF
                        val b1 = buf.get().toInt() and 0xFF
                        val b2 = buf.get().toInt() and 0xFF
                        if (ok) standingHoursBitmap = b0 or (b1 shl 8) or (b2 shl 16)
                    }
                    13 -> { val v = buf.short.toInt() and 0xFFFF; if (ok && v > 0) totalCalories = v }
                    14 -> { val v = buf.short.toInt() and 0xFFFF; if (ok) recoveryHours = v }
                    15 -> buf.get()
                    16 -> { val v = buf.get().toInt() and 0xFF; if (ok && v in 50..100) spo2Max = v }
                    17 -> { val v = buf.int; if (ok && v > 0) spo2MaxTsMs = v.toLong() * 1000L }
                    18 -> { val v = buf.get().toInt() and 0xFF; if (ok && v in 50..100) spo2Min = v }
                    19 -> { val v = buf.int; if (ok && v > 0) spo2MinTsMs = v.toLong() * 1000L }
                    20 -> { val v = buf.get().toInt() and 0xFF; if (ok && v in 50..100) spo2Avg = v }
                    21 -> { val v = buf.short.toInt() and 0xFFFF; if (ok) trainingLoadDay = v }
                    22 -> { val v = buf.short.toInt() and 0xFFFF; if (ok) trainingLoadWeek = v }
                    23 -> { val v = buf.get().toInt() and 0xFF; if (ok) trainingLoadLevel = v }
                    24 -> { val v = buf.get().toInt() and 0xFF; if (ok) vitalityLight = v }
                    25 -> { val v = buf.get().toInt() and 0xFF; if (ok) vitalityModerate = v }
                    26 -> { val v = buf.get().toInt() and 0xFF; if (ok) vitalityHigh = v }
                    27 -> { val v = buf.short.toInt() and 0xFFFF; if (ok) vitalityCurrent = v }
                    28, 29 -> buf.get()
                    30, 31 -> buf.short
                }
            }
        } catch (_: BufferUnderflowException) {
            return null
        }

        val daily = DailyHealth(
            dateIso = isoDate(fileId.timestampMs),
            timestampMs = fileId.timestampMs,
            steps = steps,
            activeCalories = activeCalories,
            totalCalories = totalCalories,
            restingHr = restingHr,
            minHr = minHr,
            maxHr = maxHr,
            avgHr = avgHr,
            stressAvg = stressAvg,
            stressMax = stressMax,
            stressMin = stressMin,
            spo2Avg = spo2Avg,
            spo2Min = spo2Min,
            spo2Max = spo2Max,
            hrMaxTsMs = hrMaxTsMs,
            hrMinTsMs = hrMinTsMs,
            spo2MaxTsMs = spo2MaxTsMs,
            spo2MinTsMs = spo2MinTsMs,
            standingHoursBitmap = standingHoursBitmap,
            recoveryHours = recoveryHours,
            trainingLoadDay = trainingLoadDay,
            trainingLoadWeek = trainingLoadWeek,
            trainingLoadLevel = trainingLoadLevel,
            vitalityCurrent = vitalityCurrent,
            vitalityLight = vitalityLight,
            vitalityModerate = vitalityModerate,
            vitalityHigh = vitalityHigh,
            source = "watch summary"
        )
        return ParsedHealthFile.DailySummary(daily)
    }

    // ---- ACTIVITY_MANUAL_SAMPLES ----

    private fun parseManualSamples(fileId: XiaomiActivityFileId, data: ByteArray): ParsedHealthFile? {
        return if (fileId.version == 1) parseManualV1(data) else if (fileId.version == 2) parseManualV2(data) else null
    }

    private fun parseManualV1(data: ByteArray): ParsedHealthFile? {
        if (data.size == 13) {
            val b = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
            b.limit(9)
            b.position(7)
            if (b.get().toInt() == 0 && b.remaining() == 1) {
                val h = b.get().toInt() and 0xFF
                if (h == 0xFF || h == 0xE0) return ParsedHealthFile.ManualSamples(emptyList())
            }
            return null
        }
        if (data.size < 19) return null
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        buf.limit(data.size - 4)
        buf.position(7)
        if (buf.get().toInt() != 0) return null
        val header = buf.get().toInt() and 0xFF
        if (header != 0xFF && header != 0xE0) return null
        if (buf.remaining() == 0 || buf.remaining() % 6 != 0) return null
        val samples = ArrayList<ManualSample>()
        while (buf.hasRemaining()) {
            val ts = (buf.int.toLong() and 0xFFFFFFFFL) * 1000L
            val type = buf.get().toInt() and 0xFF
            val value = buf.get().toInt() and 0xFF
            val maxValue = when (type) {
                1 -> 254
                2, 3 -> 100
                else -> continue
            }
            if (value == 0 || value > maxValue) continue
            samples.add(ManualSample(ts, type, value))
        }
        return ParsedHealthFile.ManualSamples(samples)
    }

    private fun parseManualV2(data: ByteArray): ParsedHealthFile? {
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        buf.limit(data.size - 4)
        buf.position(7)
        if (buf.get().toInt() != 0) return null
        val samples = ArrayList<ManualSample>()
        while (buf.remaining() >= 5) {
            val ts = (buf.int.toLong() and 0xFFFFFFFFL) * 1000L
            val typeAndLength = buf.get().toInt() and 0xFF
            val length = typeAndLength shr 4
            val measurement = typeAndLength and 0x0F
            if (length > buf.remaining()) break
            val typeCode = when (measurement) {
                1 -> 1
                2 -> 2
                3 -> 3
                4 -> 4
                else -> {
                    buf.position(buf.position() + length)
                    continue
                }
            }
            val value: Int = when {
                typeCode == 4 -> {
                    if (length != 4) {
                        buf.position(buf.position() + length)
                        continue
                    }
                    buf.int
                }
                length == 1 -> buf.get().toInt() and 0xFF
                length == 2 -> buf.short.toInt() and 0xFFFF
                else -> {
                    buf.position(buf.position() + length)
                    continue
                }
            }
            if (value != 0) samples.add(ManualSample(ts, typeCode, value))
        }
        return ParsedHealthFile.ManualSamples(samples)
    }

    // ---- ACTIVITY_SLEEP_STAGES (v2) ----

    private fun parseSleepStages(fileId: XiaomiActivityFileId, data: ByteArray): ParsedHealthFile? {
        if (fileId.version != 2) return null
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        buf.limit(data.size - 4)
        buf.position(7)
        if (buf.get().toInt() != 0) return null
        if (buf.remaining() < 7 + 2 + 4 + 4 + 3 + 8 + 1) return null
        buf.position(buf.position() + 7)
        val total = buf.short.toInt() and 0xFFFF
        val bedTime = buf.int
        val wakeupTime = buf.int
        buf.position(buf.position() + 3)
        val deep = buf.short.toInt() and 0xFFFF
        val light = buf.short.toInt() and 0xFFFF
        val rem = buf.short.toInt() and 0xFFFF
        val awake = buf.short.toInt() and 0xFFFF
        buf.get() // unknown
        val stages = ArrayList<SleepStageSample>()
        while (buf.remaining() >= 5) {
            val time = (buf.int.toLong() and 0xFFFFFFFFL) * 1000L
            val phase = buf.get().toInt() and 0xFF
            if (time > 0) stages.add(SleepStageSample(time, phase))
        }
        if (bedTime <= 0 || wakeupTime <= bedTime || total <= 0) return null
        val startMs = bedTime.toLong() * 1000L
        val endMs = wakeupTime.toLong() * 1000L
        val inBed = maxOf(total, ((endMs - startMs) / 60_000L).toInt())
        val session = SleepSession(
            startMs = startMs,
            endMs = endMs,
            dateIso = isoDate(endMs),
            totalMinutes = total,
            deepMinutes = deep,
            lightMinutes = light,
            remMinutes = rem,
            awakeMinutes = awake,
            inBedMinutes = inBed
        )
        return ParsedHealthFile.Sleep(session, stages)
    }

    // ---- ACTIVITY_SLEEP details/summary (versions 1..5) ----

    private fun parseSleepDetails(fileId: XiaomiActivityFileId, data: ByteArray, context: Context?): ParsedHealthFile? {
        val version = fileId.version
        val headerSize = when (version) {
            1, 2, 3, 4 -> 1
            5 -> 2
            else -> return null
        }
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        buf.limit(data.size - 4)
        buf.position(7)
        if (buf.get().toInt() != 0) return null
        if (buf.remaining() < headerSize + 9) return null
        val header = ByteArray(headerSize)
        buf.get(header)
        var headerIdx = 0

        fun valid(index: Int): Boolean = (header[index / 8].toInt() and (1 shl (7 - (index % 8)))) != 0

        val isAwake = buf.get().toInt() and 0xFF
        headerIdx++
        val bedTime = buf.int
        headerIdx++
        val wakeupTime = buf.int
        headerIdx++

        var sleepQuality: Int? = null
        if (version >= 4) {
            if (valid(headerIdx)) sleepQuality = buf.get().toInt() and 0xFF
            headerIdx++
        }

        var intoBedMs: Long? = null
        if (version >= 5) {
            if (buf.remaining() < 17) return null
            buf.position(buf.position() + 9)
            val bedTime2 = buf.int
            buf.int // wakeupTime2
            intoBedMs = bedTime2.toLong() * 1000L
            headerIdx += 5
        }

        val sleepHrSamples = ArrayList<Int>()
        val sleepHrTimesSec = ArrayList<Long>()
        val sleepSpo2Samples = ArrayList<Int>()
        val snoreSamples = ArrayList<Float>()

        val sessionStartMs = bedTime.toLong() * 1000L
        val sessionEndMs = wakeupTime.toLong() * 1000L
        val epochCount = ((sessionEndMs - sessionStartMs) / 60_000L).toInt().coerceAtLeast(0)
        val motionPerMinute = IntArray(epochCount)
        val hrPerMinute = IntArray(epochCount) { -1 }
        val rrByMinute = arrayOfNulls<MutableList<Int>>(epochCount)

        try {
            // Heart-rate samples section
            if (valid(headerIdx)) {
                val hrUnit = buf.short.toInt() and 0xFFFF
                val count = buf.short.toInt() and 0xFFFF
                if (count > 0) {
                    val firstRecordTime: Long = if (version >= 2) {
                        (buf.int.toLong() and 0xFFFFFFFFL)
                    } else {
                        bedTime.toLong() and 0xFFFFFFFFL
                    }
                    if (buf.remaining() < count) return null
                    for (i in 0 until count) {
                        val v = buf.get().toInt() and 0xFF
                        if (v in 20..250) {
                            sleepHrSamples.add(v)
                            sleepHrTimesSec.add(firstRecordTime + i.toLong() * hrUnit.coerceAtLeast(1).toLong())
                        }
                    }
                }
            }
            headerIdx++

            // SpO2 samples section
            if (valid(headerIdx)) {
                buf.short
                val count = buf.short.toInt() and 0xFFFF
                if (count > 0) {
                    if (version >= 2) buf.int
                    if (buf.remaining() < count) return null
                    repeat(count) {
                        val v = buf.get().toInt() and 0xFF
                        if (v in 50..100) sleepSpo2Samples.add(v)
                    }
                }
            }
            headerIdx++

            // Snore samples section
            if (version >= 3) {
                if (valid(headerIdx)) {
                    buf.short
                    val count = buf.short.toInt() and 0xFFFF
                    if (count > 0) {
                        if (version >= 2) buf.int
                        val bytes = count * 4
                        if (buf.remaining() < bytes) return null
                        repeat(count) {
                            val f = buf.float
                            if (f.isFinite() && f >= 0f) snoreSamples.add(f)
                        }
                    }
                }
                headerIdx++
            }
        } catch (_: BufferUnderflowException) {
            return null
        }

        var total: Int? = null
        var awakeMin: Int? = null
        var lightMin: Int? = null
        var remMin: Int? = null
        var deepMin: Int? = null
        var wakeCount: Int? = null
        val stages = ArrayList<SleepStageSample>()
        val rrIntervalsMs = ArrayList<Int>()
        val respiratoryRates = ArrayList<Int>()
        val packetSearchStart = buf.position()

        try {
            while (buf.remaining() >= 17) {
                if (!seekStagePacketHeader(buf)) break
                buf.get() // header length (usually 17)
                val ts = buf.long
                buf.get() // parity
                val type = buf.get().toInt() and 0xFF
                val dataLen = ((buf.get().toInt() and 0xFF) shl 8) or (buf.get().toInt() and 0xFF)
                if (type == 0x2 || type == 0x3 || type == 0x9 || type == 0xc || type == 0xd ||
                    type == 0xe || type == 0xf || type == 0x12
                ) {
                    continue
                }
                if (dataLen < 0 || dataLen > buf.remaining()) break
                val payload = ByteArray(dataLen)
                buf.get(payload)
                val db = ByteBuffer.wrap(payload).order(ByteOrder.BIG_ENDIAN)
                when (type) {
                    0 -> {
                        // 1 Hz motion stream, 2 bits per sample, 600 samples (10 min) per packet.
                        // Packet timestamp is the end of the 10-minute window.
                        if (payload.isNotEmpty() && epochCount > 0) {
                            val sampleCount = payload.size * 4
                            val blockEndMs = normalizePacketTimestampMs(ts)
                            val blockStartMs = blockEndMs - sampleCount * 1000L
                            for (i in 0 until sampleCount) {
                                val b = payload[i / 4].toInt() and 0xFF
                                val value = (b shr (6 - 2 * (i % 4))) and 3
                                if (value != 2) {
                                    val sampleTs = blockStartMs + i * 1000L
                                    val minute = ((sampleTs - sessionStartMs) / 60_000L).toInt()
                                    if (minute in 0 until epochCount) motionPerMinute[minute]++
                                }
                            }
                        }
                    }
                    1 -> {
                        // Beat intervals: 1 byte = 10 ms units; packet timestamp = first beat.
                        val packetStartMs = normalizePacketTimestampMs(ts)
                        var cursorMs = packetStartMs
                        while (db.remaining() >= 1) {
                            val ms = (db.get().toInt() and 0xFF) * 10
                            if (ms in 250..3000) rrIntervalsMs.add(ms)
                            cursorMs += ms
                            val minute = ((cursorMs - sessionStartMs) / 60_000L).toInt()
                            if (minute in 0 until epochCount) {
                                val list = rrByMinute[minute] ?: ArrayList<Int>().also { rrByMinute[minute] = it }
                                list.add(ms)
                            }
                        }
                    }
                    16 -> {
                        if (payload.size >= 13) {
                            val d0 = db.get().toInt() and 0xFF
                            wakeCount = d0 and 0x0F
                            total = db.short.toInt() and 0xFFFF
                            awakeMin = db.short.toInt() and 0xFFFF
                            lightMin = db.short.toInt() and 0xFFFF
                            remMin = db.short.toInt() and 0xFFFF
                            deepMin = db.short.toInt() and 0xFFFF
                        }
                    }
                    17 -> {
                        val baseTime = normalizePacketTimestampMs(ts)
                        var currentTime = baseTime
                        while (db.remaining() >= 2) {
                            val v = db.short.toInt() and 0xFFFF
                            val rawStage = v shr 12
                            val offsetMinutes = v and 0x0FFF
                            stages.add(SleepStageSample(currentTime, decodeSleepStage(rawStage)))
                            currentTime += offsetMinutes * 60_000L
                        }
                    }
                    0x0A -> {
                        val recordCount = dataLen / 4
                        for (i in 0 until recordCount) {
                            db.get() // motion / amplitude
                            val rate = db.get().toInt() and 0xFF
                            db.get()
                            db.get()
                            if (rate in 1..40) respiratoryRates.add(rate)
                        }
                    }
                }
            }
        } catch (_: BufferUnderflowException) {
            // Keep whatever summary we already decoded
        }

        if (bedTime <= 0 || wakeupTime <= bedTime) return null
        val startMs = sessionStartMs
        val endMs = sessionEndMs
        val windowMin = ((endMs - startMs) / 60_000L).toInt().coerceAtLeast(0)

        // Redmi Watch 2 Lite v2 sleep files contain no explicit stage packets (no summary
        // type 16, no stage timeline type 17), only 1 Hz motion + HR + RR data. Use the
        // on-device stage engine when available, otherwise derive a local heuristic estimate.
        if (stages.isEmpty() && deepMin == null && lightMin == null && remMin == null && epochCount > 0) {
            val engineResult = context?.let { runStageEngine(it, data, packetSearchStart) }
            if (engineResult != null) {
                stages.addAll(engineResult.stages)
                deepMin = engineResult.deepMinutes
                lightMin = engineResult.lightMinutes
                remMin = engineResult.remMinutes
                awakeMin = engineResult.awakeMinutes
                total = engineResult.totalMinutes
                if (engineResult.wakeCount != null) wakeCount = engineResult.wakeCount
                Log.i(
                    TAG,
                    "StageEngine: deep=${engineResult.deepMinutes} light=${engineResult.lightMinutes} " +
                        "rem=${engineResult.remMinutes} awake=${engineResult.awakeMinutes} " +
                        "total=${engineResult.totalMinutes} segments=${engineResult.stages.size}"
                )
            } else {
                for (i in sleepHrSamples.indices) {
                    val minute = ((sleepHrTimesSec[i] * 1000L - sessionStartMs) / 60_000L).toInt()
                    if (minute in 0 until epochCount) hrPerMinute[minute] = sleepHrSamples[i]
                }
                val estimate = SleepStageEstimator.estimate(
                    startMs = sessionStartMs,
                    endMs = sessionEndMs,
                    motionPerMinute = motionPerMinute,
                    watchHrPerMinute = hrPerMinute,
                    rrIntervalsByMinute = rrByMinute
                )
                if (estimate != null) {
                    stages.addAll(estimate.stages)
                    deepMin = estimate.deepMinutes
                    lightMin = estimate.lightMinutes
                    remMin = estimate.remMinutes
                    awakeMin = estimate.awakeMinutes
                    total = estimate.totalSleepMinutes
                }
            }
        }

        val sleepTotal = total?.takeIf { it > 0 } ?: windowMin
        val inBed = maxOf(
            sleepTotal,
            intoBedMs?.let { ((endMs - it) / 60_000L).toInt().coerceAtLeast(0) } ?: windowMin
        )

        val avgSleepHr = sleepHrSamples.takeIf { it.isNotEmpty() }?.average()?.toInt()
            ?: rrIntervalsMs.takeIf { it.isNotEmpty() }?.let { 60_000.0 / it.average() }?.toInt()
        // Whole-night raw RMSSD from these beat intervals is artifact-prone on this watch
        // (e.g. 266 ms on a normal night) and is not a validated HRV measurement; leave unset.
        val hrvRmssd: Float? = null
        val rawRespRate = respiratoryRates.takeIf { it.isNotEmpty() }?.average()?.toInt()
        val avgRespRate = rawRespRate?.takeIf { it in 8..30 }

        val session = SleepSession(
            startMs = startMs,
            endMs = endMs,
            dateIso = isoDate(endMs),
            totalMinutes = sleepTotal,
            deepMinutes = deepMin,
            lightMinutes = lightMin,
            remMinutes = remMin,
            awakeMinutes = awakeMin,
            inBedMinutes = inBed,
            avgSleepingHr = avgSleepHr,
            minSleepingHr = sleepHrSamples.minOrNull(),
            maxSleepingHr = sleepHrSamples.maxOrNull(),
            spo2Avg = sleepSpo2Samples.takeIf { it.isNotEmpty() }?.average()?.toInt(),
            spo2Min = sleepSpo2Samples.minOrNull(),
            spo2Max = sleepSpo2Samples.maxOrNull(),
            avgRespiratoryRate = avgRespRate,
            hrvRmssdMs = hrvRmssd,
            snoreAvg = snoreSamples.takeIf { it.isNotEmpty() }?.average()?.toFloat(),
            sleepQuality = sleepQuality,
            wakeUps = wakeCount,
            isFinalized = isAwake != 0
        )
        return ParsedHealthFile.Sleep(session, stages)
    }

    /** Xiaomi packet timestamps are seen in ns, ms or seconds depending on packet type. */
    private fun normalizePacketTimestampMs(ts: Long): Long = when {
        ts > 100_000_000_000_000L -> ts / 1_000_000L // nanoseconds -> ms
        ts > 10_000_000_000L -> ts // milliseconds
        else -> ts * 1000L // seconds -> ms
    }

    private fun decodeSleepStage(rawStage: Int): Int = when (rawStage) {
        0 -> 5 // awake
        1 -> 3 // light
        2 -> 2 // deep
        3 -> 4 // rem
        4 -> 0 // not sleep
        else -> 1
    }

    private fun seekStagePacketHeader(buf: ByteBuffer): Boolean {
        while (buf.remaining() >= 17) {
            if (buf.int == 0xFFFCFAFB.toInt()) return true
            buf.position(buf.position() - 3)
        }
        return false
    }

    private data class StageEngineResult(
        val stages: List<SleepStageSample>,
        val deepMinutes: Int,
        val lightMinutes: Int,
        val remMinutes: Int,
        val awakeMinutes: Int,
        val totalMinutes: Int,
        val wakeCount: Int?
    )

    private fun runStageEngine(context: Context, data: ByteArray, searchFrom: Int): StageEngineResult? {
        return runCatching {
            val magic = byteArrayOf(0xFB.toByte(), 0xFA.toByte(), 0xFC.toByte(), 0xFF.toByte())
            val start = findBytes(data, magic, searchFrom.coerceIn(0, data.size))
            if (start < 0 || start >= data.size - 4) return@runCatching null
            val payload = data.copyOfRange(start, data.size - 4)
            val engine = StageEngine(context)
            engine.run(payload, 30)
            val reports = engine.reports().orEmpty()
            val summary = reports.firstOrNull() as? StageSummary ?: return@runCatching null
            val segments = summary.stages?.filterNotNull().orEmpty()
            if (segments.isEmpty()) return@runCatching null
            val samples = segments.map { seg: StageSegment ->
                SleepStageSample(seg.startTime * 1000L, seg.state)
            }.filter { it.timestampMs > 0L && it.stage in 2..5 }
            if (samples.isEmpty()) return@runCatching null
            val deep = summary.deepDuration.toInt().coerceAtLeast(0)
            val light = summary.lightDuration.toInt().coerceAtLeast(0)
            val rem = summary.remDuration.toInt().coerceAtLeast(0)
            val awake = summary.wakeDuration.toInt().coerceAtLeast(0)
            StageEngineResult(
                stages = samples,
                deepMinutes = deep,
                lightMinutes = light,
                remMinutes = rem,
                awakeMinutes = awake,
                totalMinutes = if (summary.sleepDuration > 0) summary.sleepDuration else deep + light + rem,
                wakeCount = summary.wakeCount.toInt().takeIf { it >= 0 }
            )
        }.onFailure {
            Log.w(TAG, "StageEngine failed; falling back to heuristic estimate", it)
        }.getOrNull()
    }

    private fun findBytes(haystack: ByteArray, needle: ByteArray, from: Int): Int {
        if (needle.isEmpty()) return -1
        var i = from.coerceAtLeast(0)
        val last = haystack.size - needle.size
        while (i <= last) {
            var j = 0
            while (j < needle.size && haystack[i + j] == needle[j]) j++
            if (j == needle.size) return i
            i++
        }
        return -1
    }
}
