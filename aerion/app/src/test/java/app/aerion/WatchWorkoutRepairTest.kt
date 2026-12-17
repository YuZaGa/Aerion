package app.aerion

import app.aerion.data.WatchGpsPoint
import app.aerion.data.WatchWorkout
import app.aerion.data.WatchWorkoutRepair
import app.aerion.data.WorkoutDetailSample
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.File
import java.nio.file.Files

class WatchWorkoutRepairTest {
    private fun hex(s: String): ByteArray =
        s.trim().split(Regex("\\s+")).map { it.toInt(16).toByte() }.toByteArray()

    private val realSummaryBytes = hex(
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

    @Test
    fun repairsCorruptSummaryAndMergesPlaceholder() {
        val dir = Files.createTempDirectory("aerion-workout-repair").toFile()
        try {
            val rawSummary = File(dir, "1796624034_1_2_1_v4.bin")
            rawSummary.writeBytes(realSummaryBytes)
            val realStart = 1796624034_000L
            val bogusStart = 374_252_280_000L

            val corrupt = WatchWorkout(
                startMs = bogusStart,
                endMs = bogusStart + 311_296_000L,
                subtypeCode = 2,
                version = 4,
                activityName = "Outdoor walk",
                activeSeconds = 186_987,
                distanceMeters = 311_296,
                rawFile = rawSummary.absolutePath
            )
            val detail = WorkoutDetailSample(timestampMs = realStart + 1000L, hr = 132)
            val gps = WatchGpsPoint(timestampMs = realStart + 1000L, latitude = 46.3, longitude = 48.0)
            val placeholder = WatchWorkout(
                startMs = realStart,
                endMs = realStart + 730_000L,
                activityName = "Workout",
                detailSamples = listOf(detail),
                gpsPoints = listOf(gps),
                rawFile = File(dir, "1796624034_1_2_0_v1.bin").absolutePath
            )

            val plan = WatchWorkoutRepair.planSummaryRepair(dir, listOf(corrupt, placeholder))

            assertEquals(listOf(bogusStart), plan.deletes)
            assertEquals(1, plan.upserts.size)
            val repaired = plan.upserts.single()
            assertEquals(realStart, repaired.startMs)
            assertEquals(1796624772_000L, repaired.endMs)
            assertEquals(730, repaired.activeSeconds)
            assertEquals(1216, repaired.distanceMeters)
            assertEquals(103, repaired.calories)
            assertEquals(1493, repaired.steps)
            assertEquals(132, repaired.avgHr)
            assertEquals(156, repaired.maxHr)
            assertEquals(106, repaired.minHr)
            assertEquals(listOf(detail), repaired.detailSamples)
            assertEquals(listOf(gps), repaired.gpsPoints)
            assertEquals(rawSummary.absolutePath, repaired.rawFile)
            assertTrue(plan.deletes.none { it == realStart })
        } finally {
            dir.deleteRecursively()
        }
    }
}
