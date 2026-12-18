package app.aerion

import app.aerion.data.HealthInsights
import app.aerion.data.ParsedHealthFile
import app.aerion.data.SleepSession
import app.aerion.data.XiaomiHealthParser
import app.aerion.sleep.CompactSleepModel
import app.aerion.sleep.SleepModelV11
import app.aerion.sleep.SleepV11FeatureExtractor
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.nio.ByteBuffer
import java.nio.ByteOrder
import java.util.zip.CRC32
import kotlin.math.abs

class SleepModelV11Test {
    private data class Golden(
        val n: Int,
        val f: Int,
        val hrT: DoubleArray,
        val hrV: DoubleArray,
        val bucket: ByteArray,
        val features: Array<FloatArray>,
        val probs: Array<FloatArray>,
        val viterbiClasses: IntArray,
        val aerionStages: IntArray
    )

    private fun parseDouble(s: String): Double = when (s) {
        "NaN" -> Double.NaN
        "Inf" -> Double.POSITIVE_INFINITY
        "-Inf" -> Double.NEGATIVE_INFINITY
        else -> s.toDouble()
    }

    private fun parseFloat(s: String): Float = when (s) {
        "NaN" -> Float.NaN
        "Inf" -> Float.POSITIVE_INFINITY
        "-Inf" -> Float.NEGATIVE_INFINITY
        else -> s.toFloat()
    }

    private fun loadGolden(): Golden {
        val stream = Thread.currentThread().contextClassLoader?.getResourceAsStream("sleep_v11_golden.txt")
            ?: error("missing sleep_v11_golden.txt test resource")
        val lines = stream.bufferedReader().use { it.readLines() }.iterator()
        fun expect(prefix: String) {
            val line = lines.next().trim()
            require(line.startsWith(prefix)) { "expected $prefix but got $line" }
        }
        val n = lines.next().trim().split(Regex("\\s+"))[1].toInt()
        val f = lines.next().trim().split(Regex("\\s+"))[1].toInt()
        val hrCount = lines.next().trim().split(Regex("\\s+"))[1].toInt()
        val hrT = DoubleArray(hrCount)
        val hrV = DoubleArray(hrCount)
        for (i in 0 until hrCount) {
            val p = lines.next().trim().split(Regex("\\s+"))
            hrT[i] = parseDouble(p[0])
            hrV[i] = parseDouble(p[1])
        }
        expect("BUCKET")
        val bucket = lines.next().trim().split(Regex("\\s+")).map { it.toInt().toByte() }.toByteArray()
        expect("FEATURES")
        val features = Array(n) {
            lines.next().trim().split(Regex("\\s+")).map { parseFloat(it) }.toFloatArray()
        }
        expect("PROBS")
        val probs = Array(n) {
            lines.next().trim().split(Regex("\\s+")).map { parseFloat(it) }.toFloatArray()
        }
        expect("VITERBI_CLASSES")
        val viterbi = lines.next().trim().split(Regex("\\s+")).map { it.toInt() }.toIntArray()
        expect("AERION_STAGES")
        val stages = lines.next().trim().split(Regex("\\s+")).map { it.toInt() }.toIntArray()
        return Golden(n, f, hrT, hrV, bucket, features, probs, viterbi, stages)
    }

    private fun locateAsset(): File {
        val name = SleepModelV11.ASSET_NAME
        var dir: File? = File(System.getProperty("user.dir") ?: ".").absoluteFile
        while (dir != null) {
            for (candidate in listOf(
                File(dir, "src/main/assets/$name"),
                File(dir, "app/src/main/assets/$name"),
                File(dir, "aerion/app/src/main/assets/$name")
            )) {
                if (candidate.isFile) return candidate
            }
            dir = dir.parentFile
        }
        error("could not locate $name from ${System.getProperty("user.dir")}")
    }

    private fun loadModel(): CompactSleepModel {
        val file = locateAsset()
        val stream = file.inputStream()
        return SleepModelV11.load(stream)
    }

    @Test
    fun featureExtractorAndModelMatchPythonGolden() {
        val g = loadGolden()
        assertEquals(127, g.f)
        assertEquals(SleepV11FeatureExtractor.N_FEATURES, g.f)
        val model = loadModel()
        assertEquals(127, model.featureNames.size)
        assertTrue(model.featureNames.contentEquals(SleepV11FeatureExtractor.FEATURE_NAMES))
        assertTrue(model.classNames.contentEquals(arrayOf("Wake", "Light", "Deep", "REM")))
        assertTrue(model.classAerionCodes.contentEquals(intArrayOf(5, 3, 2, 4)))

        val gotFeatures = SleepV11FeatureExtractor.extract(g.bucket, g.hrT, g.hrV, g.n)
        assertEquals(g.n, gotFeatures.size)
        var maxFeatureDiff = 0.0
        for (e in 0 until g.n) {
            assertEquals(g.f, gotFeatures[e].size)
            for (j in 0 until g.f) {
                val exp = g.features[e][j]
                val act = gotFeatures[e][j]
                if (exp.isNaN()) {
                    assertTrue("feature NaN mismatch at epoch=$e feature=${SleepV11FeatureExtractor.FEATURE_NAMES[j]}", act.isNaN())
                } else {
                    val diff = abs(act.toDouble() - exp.toDouble())
                    if (diff > maxFeatureDiff) maxFeatureDiff = diff
                    val tol = 2e-4 + 2e-4 * abs(exp.toDouble())
                    assertTrue(
                        "feature mismatch epoch=$e feature=${SleepV11FeatureExtractor.FEATURE_NAMES[j]} exp=$exp act=$act",
                        diff <= tol
                    )
                }
            }
        }
        assertTrue("max feature diff $maxFeatureDiff", maxFeatureDiff < 1e-3)

        val gotProbs = SleepModelV11.predictProbabilities(model, gotFeatures)
        var maxProbDiff = 0.0
        for (e in 0 until g.n) {
            for (c in 0..3) {
                val d = abs(gotProbs[e][c].toDouble() - g.probs[e][c].toDouble())
                if (d > maxProbDiff) maxProbDiff = d
            }
        }
        assertTrue("prob parity diff $maxProbDiff", maxProbDiff < 2e-3)
        val gotClasses = model.decodeNightClasses(gotFeatures.asList())
        assertTrue(gotClasses.contentEquals(g.viterbiClasses))
        val result = SleepModelV11.estimateFromModel(
            model, 1_700_000_000_000L, 1_700_000_000_000L + g.n * 60_000L, g.bucket, g.hrT, g.hrV
        )
        assertNotNull(result)
        assertTrue(result!!.aerionStages.contentEquals(g.aerionStages))
        assertEquals(g.n, result.deepMinutes + result.lightMinutes + result.remMinutes + result.awakeMinutes)
        assertEquals(result.totalSleepMinutes, result.deepMinutes + result.lightMinutes + result.remMinutes)
    }

    @Test
    fun shortSessionWithMissingHrProducesValidStagesWithoutNapFallback() {
        val model = loadModel()
        val bucket = ByteArray(3 * 60) { i -> if (i in 70..95) 2 else 0 }
        val result = SleepModelV11.estimateFromModel(
            model, 1_000_000L, 1_000_000L + 3 * 60_000L, bucket, DoubleArray(0), DoubleArray(0)
        )
        assertNotNull(result)
        assertEquals(3, result!!.aerionStages.size)
        assertTrue(result.aerionStages.all { it in 2..5 })
        assertEquals(3, result.deepMinutes + result.lightMinutes + result.remMinutes + result.awakeMinutes)
    }

    @Test
    fun canonicalMotionMappingAndDisabledNapFallback() {
        assertEquals(2, SleepModelV11.canonicalMotionBucket(0).toInt())
        assertEquals(1, SleepModelV11.canonicalMotionBucket(1).toInt())
        assertEquals(0, SleepModelV11.canonicalMotionBucket(2).toInt())
        assertEquals(3, SleepModelV11.canonicalMotionBucket(3).toInt())
        assertTrue(!SleepModelV11.NAP_FALLBACK_ENABLED)
        assertEquals("aerion-sleep-v1.2", SleepModelV11.MODEL_VERSION)

        val model = loadModel()
        val noMotion = ByteArray(10 * 60) { -1 }
        assertNull(
            SleepModelV11.estimateFromModel(
                model, 0L, 10 * 60_000L, noMotion, DoubleArray(0), DoubleArray(0)
            )
        )
    }

    private fun leShort(v: Int): ByteArray = ByteBuffer.allocate(2).order(ByteOrder.LITTLE_ENDIAN).putShort(v.toShort()).array()
    private fun leInt(v: Int): ByteArray = ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(v).array()
    private fun leLong(v: Long): ByteArray = ByteBuffer.allocate(8).order(ByteOrder.LITTLE_ENDIAN).putLong(v).array()

    /** Build a minimal v2 ACTIVITY_SLEEP details file with HR header + one 10-min motion packet. */
    private fun buildSyntheticSleepFile(
        bedSec: Int,
        rawSamples: IntArray,
        hrFirstSec: Int,
        hrUnitSec: Int,
        hrValues: IntArray
    ): ByteArray {
        require(rawSamples.size == 600)
        val out = ByteArrayOutputStream()
        val fileId = ByteBuffer.allocate(7).order(ByteOrder.LITTLE_ENDIAN)
            .putInt(bedSec).put(0).put(2)
            .put(((8 shl 2) or 0).toByte())
            .array()
        out.write(fileId)
        out.write(0) // padding checked by parser
        out.write(0x10) // header bit index 3 = HR section present
        out.write(1) // isAwake
        out.write(leInt(bedSec))
        out.write(leInt(bedSec + 600))
        out.write(leShort(hrUnitSec))
        out.write(leShort(hrValues.size))
        out.write(leInt(hrFirstSec))
        for (v in hrValues) out.write(v and 0xFF)
        // Motion packet: magic, header length, ts (seconds, end of 10-min block), parity, type, big-endian length
        out.write(byteArrayOf(0xFB.toByte(), 0xFA.toByte(), 0xFC.toByte(), 0xFF.toByte()))
        out.write(17)
        out.write(leLong((bedSec + 600).toLong()))
        out.write(0)
        out.write(0) // type 0 motion
        val payload = ByteArray(150)
        for (i in 0 until 600) {
            val shift = 6 - 2 * (i % 4)
            payload[i / 4] = (payload[i / 4].toInt() or ((rawSamples[i] and 3) shl shift)).toByte()
        }
        out.write(0)
        out.write(payload.size and 0xFF)
        out.write(payload)
        val body = out.toByteArray()
        val crc = CRC32().apply { update(body) }
        val result = ByteArray(body.size + 4)
        System.arraycopy(body, 0, result, 0, body.size)
        ByteBuffer.wrap(result, body.size, 4).order(ByteOrder.LITTLE_ENDIAN).putInt(crc.value.toInt())
        return result
    }

    @Test
    fun parserRunsV11ModelEndToEndAndRecordsVersion() {
        val model = loadModel()
        val nSec = 600
        val rawSamples = IntArray(nSec) { i ->
            when {
                i in 120..150 || i in 400..430 -> 0 // canonical medium
                i == 300 -> 1 // canonical low
                i == 500 -> 3 // canonical high
                else -> 2 // canonical still
            }
        }
        val hrValues = IntArray(10) { 58 + (it % 4) }
        val bedSec = 1_765_843_200
        val rawFile = buildSyntheticSleepFile(bedSec, rawSamples, bedSec + 20, 60, hrValues)
        val parsed = XiaomiHealthParser.parseWithModel(rawFile, model)
        assertTrue("parser result should be Sleep", parsed is ParsedHealthFile.Sleep)
        val sleep = parsed as ParsedHealthFile.Sleep
        assertEquals(SleepModelV11.MODEL_VERSION, sleep.session.modelVersion)
        assertEquals(10, sleep.stages.size)
        assertEquals(nSec / 60, sleep.stages.size)
        assertTrue(sleep.stages.all { it.stage in 2..5 })
        assertEquals(bedSec * 1000L, sleep.session.startMs)
        assertEquals(bedSec * 1000L + 600_000L, sleep.session.endMs)
        assertEquals(sleep.session.startMs + 9 * 60_000L, sleep.stages.last().timestampMs)
        assertEquals(
            sleep.session.totalMinutes,
            (sleep.session.deepMinutes ?: 0) + (sleep.session.lightMinutes ?: 0) + (sleep.session.remMinutes ?: 0)
        )

        // Direct model call with the same canonical signals must match the parsed result exactly.
        val bucket = ByteArray(nSec) { i -> SleepModelV11.canonicalMotionBucket(rawSamples[i]) }
        val hrT = DoubleArray(hrValues.size) { 20.0 + it * 60.0 }
        val hrV = DoubleArray(hrValues.size) { hrValues[it].toDouble() }
        val direct = SleepModelV11.estimateFromModel(
            model, bedSec * 1000L, bedSec * 1000L + nSec * 1000L, bucket, hrT, hrV
        )
        assertNotNull(direct)
        assertTrue(sleep.stages.map { it.stage }.toIntArray().contentEquals(direct!!.aerionStages))
        assertEquals(direct.deepMinutes, sleep.session.deepMinutes)
        assertEquals(direct.lightMinutes, sleep.session.lightMinutes)
        assertEquals(direct.remMinutes, sleep.session.remMinutes)
        assertEquals(direct.awakeMinutes, sleep.session.awakeMinutes)
    }

    @Test
    fun combinedSleepSessionPreservesModelVersion() {
        val night = SleepSession(
            startMs = 1_000L, endMs = 2_000_000L, dateIso = "2026-12-17", totalMinutes = 240,
            deepMinutes = 50, lightMinutes = 150, remMinutes = 40, awakeMinutes = 20, inBedMinutes = 260,
            modelVersion = SleepModelV11.MODEL_VERSION
        )
        val nap = SleepSession(
            startMs = 3_000_000L, endMs = 4_000_000L, dateIso = "2026-12-17", totalMinutes = 25,
            deepMinutes = 0, lightMinutes = 25, remMinutes = 0, awakeMinutes = 3, inBedMinutes = 28,
            modelVersion = SleepModelV11.MODEL_VERSION
        )
        val combined = HealthInsights.combineSleepSessions("2026-12-17", listOf(night, nap))
        assertNotNull(combined)
        assertEquals(SleepModelV11.MODEL_VERSION, combined!!.modelVersion)
    }
}
