package app.aerion.data

import java.nio.BufferUnderflowException
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32

sealed interface ParsedWorkoutFile {
    data class Summary(val workout: WatchWorkout) : ParsedWorkoutFile
    data class Gps(val workout: WatchWorkout) : ParsedWorkoutFile
    data class Details(val startKeyMs: Long, val samples: List<WorkoutDetailSample>) : ParsedWorkoutFile
}

/**
 * Pure-Kotlin port of the Gadgetbridge Xiaomi workout summary + GPS parsers
 * for the common Redmi Watch 2 Lite sports files.
 *
 * Per-second workout detail records are intentionally not decoded here; summary
 * metrics and GPS tracks are persisted in watch_workouts.
 */
object XiaomiWorkoutParser {
    private const val TYPE_SPORTS = 1
    private const val DETAIL_DETAILS = 0
    private const val DETAIL_SUMMARY = 1
    private const val DETAIL_GPS = 2

    private const val SUB_OUTDOOR_RUNNING = 0x01
    private const val SUB_OUTDOOR_WALKING_V1 = 0x02
    private const val SUB_OUTDOOR_CYCLING_V2 = 0x06
    private const val SUB_INDOOR_CYCLING = 0x07
    private const val SUB_FREESTYLE = 0x08
    private const val SUB_POOL_SWIMMING = 0x09
    private const val SUB_ELLIPTICAL = 0x0B
    private const val SUB_HIIT = 0x10
    private const val SUB_OUTDOOR_WALKING_V2 = 0x16
    private const val SUB_OUTDOOR_CYCLING = 0x17

    fun parse(data: ByteArray): ParsedWorkoutFile? {
        if (data.size < 13) return null
        if (!hasValidCrc(data)) return null
        val fileId = XiaomiActivityFileId.fromBytes(data, 0)
        if (fileId.typeCode != TYPE_SPORTS) return null
        return runCatching {
            when (fileId.detailTypeCode) {
                DETAIL_DETAILS -> XiaomiWorkoutDetailsParser.parse(fileId, data)
                DETAIL_SUMMARY -> parseSummary(fileId, data)
                DETAIL_GPS -> parseGps(fileId, data)
                else -> null
            }
        }.getOrNull()
    }

    private fun hasValidCrc(data: ByteArray): Boolean = runCatching {
        val crc = CRC32()
        crc.update(data, 0, data.size - 4)
        val expected = ByteBuffer.wrap(data, data.size - 4, 4)
            .order(ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
        crc.value == expected
    }.getOrDefault(false)

    private class Reader(data: ByteArray, headerSize: Int) {
        private val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        init {
            buf.limit(data.size - 4)
            buf.position(7)
            if (buf.hasRemaining()) buf.get() // fileId padding
            val header = ByteArray(headerSize)
            if (buf.remaining() >= headerSize) buf.get(header) else throw BufferUnderflowException()
        }
        fun i(): Int = buf.int
        fun sh(): Int = buf.short.toInt() and 0xFFFF
        fun by(): Int = buf.get().toInt() and 0xFF
        fun fl(): Float = buf.float
        fun skip(n: Int) {
            if (buf.remaining() < n) throw BufferUnderflowException()
            buf.position(buf.position() + n)
        }
        fun hasRemaining(): Boolean = buf.hasRemaining()
    }

    private fun parseSummary(fileId: XiaomiActivityFileId, data: ByteArray): ParsedWorkoutFile? {
        val subtype = fileId.subtypeCode
        val version = fileId.version
        val headerSize = when (subtype) {
            // v3: Mi Watch Color Sport; v4: Redmi Watch 2 Lite. Both use the same
            // compact field layout, but the v4 header is one byte longer.
            SUB_OUTDOOR_RUNNING, SUB_OUTDOOR_WALKING_V1 -> when (version) { 3 -> 4; 4 -> 5; else -> return null }
            SUB_OUTDOOR_CYCLING_V2 -> if (version == 3) 4 else if (version == 4) 5 else return null
            SUB_OUTDOOR_CYCLING -> when (version) { 4, 5 -> 6; 6 -> 7; 8 -> 8; else -> return null }
            SUB_INDOOR_CYCLING -> when (version) { 8 -> 7; 9 -> 8; else -> return null }
            SUB_FREESTYLE -> when (version) { 5 -> 3; 7 -> 5; 8, 9, 10 -> 6; 11 -> 7; else -> return null }
            SUB_OUTDOOR_WALKING_V2 -> when (version) { 1 -> 5; 2 -> 6; 4 -> 7; 5, 6 -> 9; 9 -> 13; else -> return null }
            SUB_HIIT -> when (version) { 5, 6 -> 4; else -> return null }
            SUB_ELLIPTICAL -> when (version) { 3, 4, 5, 6 -> 4; else -> return null }
            SUB_POOL_SWIMMING -> when (version) { 6 -> 4; 7 -> 5; 8 -> 8; else -> return null }
            else -> return null
        }
        val r = runCatching { Reader(data, headerSize) }.getOrNull() ?: return null
        return runCatching {
            var startSec: Int? = null
            var endSec: Int? = null
            var activeSec: Int? = null
            var calories: Int? = null
            var avgHr: Int? = null
            var maxHr: Int? = null
            var minHr: Int? = null
            var distance: Int? = null
            var steps: Int? = null
            var trainingEffect: Float? = null
            var workoutTypeCode: Int? = null

            fun sanityHr(v: Int?): Int? = v?.takeIf { it in 20..250 }
            fun sanityCal(v: Int?): Int? = v?.takeIf { it in 0..10000 }

            when (subtype) {
                SUB_OUTDOOR_RUNNING, SUB_OUTDOOR_WALKING_V1 -> {
                    // Verified on Redmi Watch 2 Lite v4 outdoor walking summaries from
                    // Gadgetbridge issue #7422: the v4 payload is the v3 layout below
                    // after a 5-byte header. The previous v4 branch read 32-bit fields
                    // one byte early, which produced 1d17h durations, ~214 km distances
                    // and overflowing calories/wildly negative steps.
                    startSec = r.i(); endSec = r.i(); activeSec = r.i(); distance = r.i()
                    calories = r.sh()
                    r.i(); r.i() // pace max/min (seconds per km)
                    r.fl() // speed max (km/h)
                    steps = r.i()
                    r.sh() // cadence max
                    avgHr = r.by(); maxHr = r.by(); minHr = r.by()
                }
                SUB_OUTDOOR_CYCLING_V2 -> {
                    if (version == 3) {
                        startSec = r.i(); endSec = r.i(); activeSec = r.i(); distance = r.i()
                        calories = r.sh()
                        r.i(); r.i(); r.fl() // paces, speed max
                        avgHr = r.by(); maxHr = r.by(); minHr = r.by()
                    } else {
                        startSec = r.i(); endSec = r.i(); activeSec = r.i(); distance = r.i()
                        calories = r.sh()
                        r.skip(8); r.fl()
                        avgHr = r.by(); maxHr = r.by(); minHr = r.by()
                    }
                }
                SUB_OUTDOOR_CYCLING -> {
                    workoutTypeCode = r.sh()
                    startSec = r.i(); endSec = r.i(); activeSec = r.i(); r.skip(4)
                    distance = r.i()
                    r.sh() // total calories
                    calories = r.sh()
                    r.i(); r.i()
                    if (version >= 5) r.fl()
                    r.fl()
                    avgHr = r.by(); maxHr = r.by(); minHr = r.by()
                }
                SUB_OUTDOOR_WALKING_V2 -> {
                    workoutTypeCode = r.sh()
                    startSec = r.i(); endSec = r.i(); activeSec = r.i(); r.skip(4)
                    distance = r.i()
                    r.sh() // total calories
                    calories = r.sh()
                    if (version >= 5) r.i() // avg pace
                    r.i(); r.i() // pace max/min
                    if (version >= 5) r.fl()
                    r.fl()
                    steps = r.i()
                    if (version >= 5) { r.sh(); r.sh() }
                    r.sh()
                    avgHr = r.by(); maxHr = r.by(); minHr = r.by()
                }
                SUB_INDOOR_CYCLING -> {
                    startSec = r.i(); endSec = r.i(); activeSec = r.i(); r.skip(4)
                    calories = r.sh()
                    r.skip(4)
                    avgHr = r.by(); maxHr = r.by(); minHr = r.by()
                }
                SUB_FREESTYLE -> {
                    startSec = r.i(); endSec = r.i(); activeSec = r.i()
                    calories = r.sh()
                    avgHr = r.by(); maxHr = r.by(); minHr = r.by()
                }
                SUB_HIIT -> {
                    startSec = r.i(); endSec = r.i(); activeSec = r.i()
                    calories = r.sh()
                    avgHr = r.by(); maxHr = r.by(); minHr = r.by()
                }
                SUB_ELLIPTICAL -> {
                    startSec = r.i(); endSec = r.i(); activeSec = r.i()
                    calories = r.sh()
                    steps = r.i()
                    if (version >= 6) r.sh()
                    r.sh()
                    avgHr = r.by(); maxHr = r.by(); minHr = r.by()
                }
                SUB_POOL_SWIMMING -> {
                    startSec = r.i(); endSec = r.i(); activeSec = r.i(); distance = r.i()
                    calories = r.sh()
                    if (version >= 7) r.i()
                    r.i(); r.i(); r.skip(1); r.sh(); r.sh()
                    r.by(); r.skip(1); r.by(); r.sh(); r.sh(); r.sh(); r.by()
                    r.sh(); r.skip(4)
                }
            }

            val startMs = (startSec ?: (fileId.timestampMs / 1000L).toInt()).toLong() * 1000L
            val endMs = (endSec ?: 0).toLong() * 1000L
            val start = if (startMs > 0) startMs else fileId.timestampMs
            val end = if (endMs > start) endMs else start + ((activeSec ?: 0).toLong() * 1000L)
            val name = workoutTypeName(workoutTypeCode) ?: subtypeName(subtype)
            val workout = WatchWorkout(
                startMs = start,
                endMs = end,
                subtypeCode = subtype,
                version = version,
                activityName = name,
                activeSeconds = activeSec?.takeIf { it in 0..86400 * 2 },
                calories = sanityCal(calories),
                avgHr = sanityHr(avgHr),
                maxHr = sanityHr(maxHr),
                minHr = sanityHr(minHr),
                distanceMeters = distance?.takeIf { it in 0..10_000_000 },
                steps = steps?.takeIf { it in 0..1_000_000 },
                trainingEffect = trainingEffect
            )
            ParsedWorkoutFile.Summary(workout)
        }.getOrNull()
    }

    private fun subtypeName(subtype: Int): String = when (subtype) {
        SUB_OUTDOOR_RUNNING -> "Outdoor run"
        SUB_OUTDOOR_WALKING_V1, SUB_OUTDOOR_WALKING_V2 -> "Outdoor walk"
        SUB_OUTDOOR_CYCLING, SUB_OUTDOOR_CYCLING_V2 -> "Outdoor cycling"
        SUB_INDOOR_CYCLING -> "Indoor cycling"
        SUB_FREESTYLE -> "Freestyle workout"
        SUB_POOL_SWIMMING -> "Pool swimming"
        SUB_ELLIPTICAL -> "Elliptical"
        SUB_HIIT -> "HIIT"
        else -> "Workout"
    }

    private fun workoutTypeName(code: Int?): String? = when (code) {
        null -> null
        1 -> "Outdoor run"
        2 -> "Walking"
        3 -> "Hiking"
        4 -> "Trekking"
        5 -> "Trail run"
        6 -> "Outdoor cycling"
        7 -> "Indoor cycling"
        8 -> "Freestyle workout"
        9 -> "Pool swimming"
        10 -> "Open water swim"
        11 -> "Elliptical"
        12 -> "Yoga"
        13 -> "Rowing machine"
        14 -> "Jump rope"
        15 -> "Outdoor walking"
        16 -> "HIIT"
        17 -> "Triathlon"
        else -> null
    }

    private fun parseGps(fileId: XiaomiActivityFileId, data: ByteArray): ParsedWorkoutFile? {
        val version = fileId.version
        val sampleSize = when (version) {
            1 -> 12
            2 -> 18
            3 -> 26
            else -> return null
        }
        if (data.size < 7 + 1 + 1 + 4) return null
        val buf = ByteBuffer.wrap(data).order(ByteOrder.LITTLE_ENDIAN)
        buf.limit(data.size - 4)
        buf.position(7)
        buf.get() // padding
        buf.get() // header byte
        val points = ArrayList<WatchGpsPoint>()
        while (buf.remaining() >= sampleSize) {
            val ts = buf.int.toLong() and 0xFFFFFFFFL
            val lon = buf.float
            val lat = buf.float
            var altitude: Double? = null
            var speed: Float? = null
            if (version >= 2) {
                buf.float // accuracy meters
                val raw = buf.short.toInt() and 0xFFFF
                speed = ((raw and 0xFFF0) shr 4) / 10.0f
            }
            if (version == 3) {
                altitude = buf.float.toDouble()
                buf.float // hdop
            }
            if (lat in -90.0..90.0 && lon in -180.0..180.0 &&
                !(kotlin.math.abs(lat) < 0.0001 && kotlin.math.abs(lon) < 0.0001)
            ) {
                points.add(
                    WatchGpsPoint(
                        timestampMs = ts * 1000L,
                        latitude = lat.toDouble(),
                        longitude = lon.toDouble(),
                        altitude = altitude?.takeIf { it.isFinite() && it > -500 && it < 9000 },
                        speedMps = speed?.takeIf { it.isFinite() && it >= 0f }
                    )
                )
            }
        }
        if (points.isEmpty()) return null
        return ParsedWorkoutFile.Gps(
            WatchWorkout(
                startMs = fileId.timestampMs,
                endMs = points.last().timestampMs,
                subtypeCode = fileId.subtypeCode,
                version = version,
                activityName = "Workout",
                gpsPoints = points
            )
        )
    }
}
