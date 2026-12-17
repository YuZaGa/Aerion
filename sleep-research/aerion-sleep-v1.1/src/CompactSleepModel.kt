package app.aerion.research.sleepv11

import java.io.DataInputStream
import java.io.InputStream
import java.util.zip.GZIPInputStream
import kotlin.math.exp
import kotlin.math.ln
import kotlin.math.max

/**
 * Lightweight pure-Kotlin loader + GBDT tree walker + Viterbi decoder for the
 * gzipped binary Aerion Sleep v1.1 model asset (format "ASM1", version 1).
 *
 * Asset layout (big-endian DataInput):
 *   magic "ASM1", version=1, numFeatures, numClasses, epochSeconds,
 *   lambda (double), transitionMatrix[numClasses*numClasses] (double row-major),
 *   classNames (UTF strings), classAerionCodes (int[]),
 *   featureNames (UTF strings), numTrees,
 *   treeClasses (byte[]), treeOffsets (int[numTrees+1]),
 *   nodes: feature (signed byte, -1 leaf), left (byte local), right (byte local),
 *          flags (byte: bit0=default_left, bit1=missing_type None => NaN treated as 0.0),
 *          node payload in node order: float64 threshold for internal nodes, float32 leaf value for leaves.
 *
 * For each node: NaN -> defaultLeft; otherwise value <= threshold goes left.
 */
class CompactSleepModel(input: InputStream) {
    val featureNames: Array<String>
    val classNames: Array<String>
    val classAerionCodes: IntArray
    val epochSeconds: Int

    private val numFeatures: Int
    private val numClasses: Int
    private val lambdaValue: Double
    private val transitionLog: Array<DoubleArray>
    private val numTrees: Int
    private val treeClasses: ByteArray
    private val treeOffsets: IntArray
    private val nodeFeature: ByteArray
    private val nodeLeft: ByteArray
    private val nodeRight: ByteArray
    private val nodeFlags: ByteArray
    private val nodeThreshold: DoubleArray
    private val nodeLeaf: FloatArray

    init {
        val din = DataInputStream(GZIPInputStream(input))
        val magic = ByteArray(4)
        din.readFully(magic)
        require(String(magic, Charsets.US_ASCII) == "ASM1") { "bad magic" }
        val version = din.readInt()
        require(version == 1) { "unsupported version $version" }
        numFeatures = din.readInt()
        numClasses = din.readInt()
        epochSeconds = din.readInt()
        lambdaValue = din.readDouble()
        transitionLog = Array(numClasses) { DoubleArray(numClasses) }
        for (i in 0 until numClasses) {
            for (j in 0 until numClasses) {
                transitionLog[i][j] = ln(max(din.readDouble(), 1e-12))
            }
        }
        classNames = Array(numClasses) { readString(din) }
        classAerionCodes = IntArray(numClasses) { din.readInt() }
        featureNames = Array(numFeatures) { readString(din) }
        numTrees = din.readInt()
        treeClasses = ByteArray(numTrees).also { din.readFully(it) }
        treeOffsets = IntArray(numTrees + 1) { din.readInt() }
        val totalNodes = treeOffsets[numTrees]
        nodeFeature = ByteArray(totalNodes).also { din.readFully(it) }
        nodeLeft = ByteArray(totalNodes).also { din.readFully(it) }
        nodeRight = ByteArray(totalNodes).also { din.readFully(it) }
        nodeFlags = ByteArray(totalNodes).also { din.readFully(it) }
        nodeThreshold = DoubleArray(totalNodes)
        nodeLeaf = FloatArray(totalNodes)
        for (i in 0 until totalNodes) {
            if (nodeFeature[i].toInt() < 0) nodeLeaf[i] = din.readFloat() else nodeThreshold[i] = din.readDouble()
        }
        din.close()
    }

    fun featureIndex(name: String): Int = featureNames.indexOf(name)

    fun predictEpochProbabilities(features: FloatArray): FloatArray {
        require(features.size == numFeatures) { "expected $numFeatures features, got ${features.size}" }
        val raw = DoubleArray(numClasses)
        for (t in 0 until numTrees) {
            val base = treeOffsets[t]
            var node = base
            while (true) {
                val f = nodeFeature[node].toInt()
                if (f < 0) {
                    raw[treeClasses[t].toInt()] += nodeLeaf[node].toDouble()
                    break
                }
                val v = features[f]
                val goLeft = if (v.isNaN()) {
                    val flags = nodeFlags[node].toInt() and 0xFF
                    if ((flags and 2) != 0) 0.0 <= nodeThreshold[node] else (flags and 1) != 0
                } else {
                    v.toDouble() <= nodeThreshold[node]
                }
                val local = if (goLeft) nodeLeft[node].toInt() else nodeRight[node].toInt()
                node = base + local
            }
        }
        var maxRaw = raw[0]
        for (c in 1 until numClasses) if (raw[c] > maxRaw) maxRaw = raw[c]
        var sum = 0.0
        val probs = FloatArray(numClasses)
        for (c in 0 until numClasses) {
            val e = exp(raw[c] - maxRaw)
            probs[c] = e.toFloat()
            sum += e
        }
        for (c in 0 until numClasses) probs[c] = (probs[c].toDouble() / sum).toFloat()
        return probs
    }

    fun decodeNightClasses(epochFeatures: List<FloatArray>): IntArray {
        val n = epochFeatures.size
        if (n == 0) return IntArray(0)
        val dp = Array(n) { DoubleArray(numClasses) }
        val back = Array(n) { IntArray(numClasses) }
        val p0 = predictEpochProbabilities(epochFeatures[0])
        for (c in 0 until numClasses) dp[0][c] = ln(max(p0[c].toDouble(), 1e-12))
        for (i in 1 until n) {
            val p = predictEpochProbabilities(epochFeatures[i])
            for (c in 0 until numClasses) {
                var best = Double.NEGATIVE_INFINITY
                var bestPrev = 0
                for (prev in 0 until numClasses) {
                    val score = dp[i - 1][prev] + lambdaValue * transitionLog[prev][c]
                    if (score > best) { best = score; bestPrev = prev }
                }
                dp[i][c] = best + ln(max(p[c].toDouble(), 1e-12))
                back[i][c] = bestPrev
            }
        }
        var cur = 0
        for (c in 1 until numClasses) if (dp[n - 1][c] > dp[n - 1][cur]) cur = c
        val out = IntArray(n)
        for (i in n - 1 downTo 0) {
            out[i] = cur
            cur = back[i][cur]
        }
        return out
    }

    fun decodeNightAerionStages(epochFeatures: List<FloatArray>): IntArray {
        val cls = decodeNightClasses(epochFeatures)
        return IntArray(cls.size) { classAerionCodes[cls[it]] }
    }

    private fun readString(din: DataInputStream): String {
        val len = din.readUnsignedShort()
        val buf = ByteArray(len)
        din.readFully(buf)
        return String(buf, Charsets.UTF_8)
    }
}
