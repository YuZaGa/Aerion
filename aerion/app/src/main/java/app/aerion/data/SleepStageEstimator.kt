package app.aerion.data

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * On-device sleep-stage estimator for Xiaomi sleep details files that carry raw
 * motion + heart-rate/RR signals but no explicit stage packets (e.g. Redmi Watch 2
 * Lite v2 sleep files, which only contain 1 Hz motion packets, RR intervals, sparse
 * breathing-like readouts and 1/min heart rate).
 *
 * Uses the measured motion bursts (1 Hz packet type 0), per-minute HR, cleaned RR
 * interval HR/RMSSD features and a conservative ultradian prior (deep sleep early in
 * the night, REM later), smoothed with a small Viterbi decoder over 1-minute epochs.
 * Output stage codes match the rest of Aerion: 2 deep, 3 light, 4 REM, 5 awake.
 *
 * Purely on-device and deterministic; no network or LLM involved.
 */
object SleepStageEstimator {
    const val STAGE_DEEP = 2
    const val STAGE_LIGHT = 3
    const val STAGE_REM = 4
    const val STAGE_AWAKE = 5

    data class Result(
        val stages: List<SleepStageSample>,
        val deepMinutes: Int,
        val lightMinutes: Int,
        val remMinutes: Int,
        val awakeMinutes: Int
    ) {
        val totalSleepMinutes: Int get() = deepMinutes + lightMinutes + remMinutes
    }

    fun estimate(
        startMs: Long,
        endMs: Long,
        motionPerMinute: IntArray,
        watchHrPerMinute: IntArray,
        rrIntervalsByMinute: Array<out List<Int>?>
    ): Result? {
        val n = ((endMs - startMs) / 60_000L).toInt()
        if (n < 10 || motionPerMinute.size < n) return null

        var totalMotion = 0
        for (m in 0 until n) totalMotion += motionPerMinute[m]
        if (totalMotion <= 0) return null

        // ---- RR interval features per minute (cleaned) ----
        val rrHr = FloatArray(n) { Float.NaN }
        val rrRmssd = FloatArray(n) { Float.NaN }
        for (m in 0 until n) {
            val raw = rrIntervalsByMinute.getOrNull(m) ?: continue
            var vals = raw.filter { it in 300..1800 }
            if (vals.size >= 5) {
                val med = medianInt(vals)
                vals = vals.filter { abs(it - med) <= 0.35 * med }
            }
            if (vals.size >= 8) {
                val mean = vals.sumOf { it.toDouble() } / vals.size
                rrHr[m] = (60_000.0 / mean).toFloat()
                var sumSq = 0.0
                for (i in 1 until vals.size) {
                    val d = (vals[i] - vals[i - 1]).toDouble()
                    sumSq += d * d
                }
                rrRmssd[m] = sqrt(sumSq / (vals.size - 1)).toFloat()
            }
        }

        // ---- Combine watch HR + RR-derived HR; fill gaps by nearest known minute ----
        val hr = FloatArray(n) { Float.NaN }
        for (m in 0 until n) {
            val watch = watchHrPerMinute.getOrElse(m) { -1 }
            hr[m] = if (watch > 0) watch.toFloat() else rrHr[m]
        }
        val known = (0 until n).filter { !hr[it].isNaN() }
        if (known.isEmpty()) {
            for (m in 0 until n) hr[m] = 62f
        } else {
            for (m in 0 until n) {
                if (hr[m].isNaN()) {
                    var best = known[0]
                    var bestDist = abs(known[0] - m)
                    for (k in known) {
                        val d = abs(k - m)
                        if (d < bestDist) { best = k; bestDist = d }
                    }
                    hr[m] = hr[best]
                }
            }
        }

        // Centered 9-minute median HR smoothing
        val hrSmooth = FloatArray(n)
        for (m in 0 until n) {
            val from = max(0, m - 4)
            val to = min(n - 1, m + 4)
            val window = ArrayList<Float>(to - from + 1)
            for (k in from..to) window.add(hr[k])
            hrSmooth[m] = medianFloat(window)
        }

        val rmValid = (0 until n).mapNotNull { m -> rrRmssd[m].takeIf { !it.isNaN() } }
        val medRm = if (rmValid.isEmpty()) 100f else medianFloat(rmValid)

        val baseValues = ArrayList<Float>()
        for (m in 0 until n) if (motionPerMinute[m] < 8) baseValues.add(hr[m])
        val baseHr = if (baseValues.isEmpty()) medianFloat(hr.toList()) else medianFloat(baseValues)

        // ---- Raw awake detection from motion bursts + HR context ----
        val rawAwake = BooleanArray(n)
        for (m in 0 until n) {
            val mv = motionPerMinute[m]
            if (m < 15) {
                if (mv >= 6) rawAwake[m] = true
                continue
            }
            val hrHere = hr[m]
            var hrNear = hrHere
            for (k in max(0, m - 1)..min(n - 1, m + 1)) if (hr[k] > hrNear) hrNear = hr[k]
            rawAwake[m] = when {
                mv >= 14 -> true
                mv >= 9 && (hrHere >= baseHr + 4f || hrNear >= baseHr + 6f) -> true
                mv >= 8 && hrSmooth[m] >= baseHr + 4f -> true
                else -> false
            }
        }

        // ---- Emission scores for Deep / Light / REM / Awake ----
        val states = intArrayOf(STAGE_DEEP, STAGE_LIGHT, STAGE_REM, STAGE_AWAKE)
        val scores = Array(n) { DoubleArray(4) }
        for (m in 0 until n) {
            if (rawAwake[m]) {
                scores[m][0] = -1.5
                scores[m][1] = -0.5
                scores[m][2] = -1.0
                scores[m][3] = 4.0
                continue
            }
            val pos = m % 90
            val cycle = m / 90
            val deepDecay = when (cycle) { 0 -> 1.0; 1 -> 0.62; 2 -> 0.05; else -> 0.0 }
            val deepPrior = max(0.0, 1.0 - abs(pos - 36) / 28.0) * deepDecay
            var remPrior = 0.0
            if (m >= 50) {
                val remDecay = when (cycle) { 0 -> 0.75; 1 -> 0.55; else -> 1.0 }
                remPrior = max(0.0, 1.0 - abs(pos - 71) / 24.0) * remDecay
            }
            val hrRel = hrSmooth[m] - baseHr
            val localFrom = max(0, m - 3)
            val localTo = min(n - 1, m + 3)
            val local = FloatArray(localTo - localFrom + 1) { hr[localFrom + it] }
            val hrStd = pstdev(local)
            val nearRm = ArrayList<Float>()
            for (k in max(0, m - 3)..min(n - 1, m + 3)) {
                val v = rrRmssd[k]
                if (!v.isNaN()) nearRm.add(v / medRm)
            }
            val rmRatio = when {
                nearRm.size >= 2 -> medianFloat(nearRm)
                nearRm.size == 1 -> nearRm[0]
                else -> 1.0f
            }.coerceIn(0.6f, 1.8f)

            val quiet = max(motionPerMinute[max(0, m - 1)], max(motionPerMinute[m], motionPerMinute[min(n - 1, m + 1)])) <= 2
            val smallMove = motionPerMinute[m] in 1..9
            val moving = motionPerMinute[m] >= 5

            var deepData = ((-0.10f * hrRel).coerceIn(-0.25f, 0.35f)).toDouble() +
                (if (hrStd <= 1.3f) 0.15 else 0.0) +
                (if (quiet) 0.25 else 0.0) +
                (if (rmRatio >= 1.0f) 0.10 else 0.0)
            var remData = (0.15f * max(0f, hrRel)).coerceIn(0f, 0.7f).toDouble() +
                (0.25f * (rmRatio - 1f)).coerceIn(0f, 0.25f).toDouble() +
                (if (quiet) 0.15 else 0.0) +
                (if (hrStd >= 1.6f) 0.12 else 0.0)
            if (moving) {
                deepData -= 0.7
                remData -= 0.7
            }
            val ds = 1.35 * deepPrior + deepData
            val rs = 1.05 * remPrior + remData
            val ls = 0.80 + (if (smallMove) 0.7 else 0.0) + (if (moving) 0.5 else 0.0)
            scores[m][0] = ds
            scores[m][1] = ls
            scores[m][2] = rs
            scores[m][3] = -2.5
        }

        // ---- Viterbi smoothing with transition constraints ----
        val negInf = -1e9
        val trans = Array(4) { DoubleArray(4) }
        for (i in 0 until 4) {
            for (j in 0 until 4) {
                val a = states[i]
                val b = states[j]
                trans[i][j] = when {
                    i == j -> 0.0
                    (a == STAGE_DEEP && b == STAGE_REM) || (a == STAGE_REM && b == STAGE_DEEP) -> negInf
                    a == STAGE_AWAKE || b == STAGE_AWAKE -> if (a == STAGE_LIGHT || b == STAGE_LIGHT) -1.6 else -2.0
                    else -> -1.3
                }
            }
        }
        val back = Array(n) { IntArray(4) }
        var prev = DoubleArray(4) { scores[0][it] }
        for (m in 1 until n) {
            val cur = DoubleArray(4) { negInf }
            for (si in 0 until 4) {
                var best = negInf
                var bestIdx = 0
                for (pi in 0 until 4) {
                    val v = prev[pi] + trans[pi][si]
                    if (v > best) { best = v; bestIdx = pi }
                }
                cur[si] = best + scores[m][si]
                back[m][si] = bestIdx
            }
            prev = cur
        }
        var state = 0
        for (i in 1 until 4) if (prev[i] > prev[state]) state = i
        val stageByMinute = IntArray(n)
        for (m in n - 1 downTo 0) {
            stageByMinute[m] = states[state]
            if (m > 0) state = back[m][state]
        }

        var deep = 0
        var light = 0
        var rem = 0
        var awake = 0
        val stageSamples = ArrayList<SleepStageSample>(n)
        for (m in 0 until n) {
            val stage = stageByMinute[m]
            when (stage) {
                STAGE_DEEP -> deep++
                STAGE_LIGHT -> light++
                STAGE_REM -> rem++
                else -> awake++
            }
            stageSamples.add(SleepStageSample(startMs + m * 60_000L, stage))
        }
        return Result(stageSamples, deep, light, rem, awake)
    }

    private fun medianInt(values: List<Int>): Double {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid].toDouble()
        else (sorted[mid - 1] + sorted[mid]) / 2.0
    }

    private fun medianFloat(values: List<Float>): Float {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid]
        else (sorted[mid - 1] + sorted[mid]) / 2f
    }

    private fun pstdev(values: FloatArray): Float {
        if (values.size <= 1) return 0f
        var mean = 0f
        for (v in values) mean += v
        mean /= values.size
        var sum = 0f
        for (v in values) {
            val d = v - mean
            sum += d * d
        }
        return sqrt(sum / values.size)
    }
}
