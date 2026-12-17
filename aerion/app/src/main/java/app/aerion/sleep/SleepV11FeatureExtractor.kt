package app.aerion.sleep

import kotlin.math.abs
import kotlin.math.ln
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sqrt

/**
 * Pure-Kotlin port of the frozen Aerion Sleep v1.1 60-second-epoch feature schema
 * (127 features: multi-scale motion, timestamped HR, context; missing values are NaN).
 *
 * Input:
 *  - bucket: dense 1 Hz canonical motion buckets over the session (-1 missing, 0 still, 1 low, 2 medium, 3 high)
 *  - hrTimesSec: HR sample timestamps in seconds relative to session start
 *  - hrValues: HR sample values in bpm
 *  - nEpochs: number of 60-second epochs in the session
 *
 * Must stay numerically in sync with sleep-research/aerion-sleep-v1.1/src/features.py.
 */
object SleepV11FeatureExtractor {
    val SCALES = intArrayOf(1, 2, 5, 15, 30, 60)

    val FEATURE_NAMES: Array<String> = """
        mot_1m_valid
        mot_1m_mean
        mot_1m_std
        mot_1m_nz
        mot_1m_b1
        mot_1m_b2
        mot_1m_b3
        mot_1m_burstpm
        mot_1m_transpm
        mot_1m_adiff
        mot_1m_stillsec
        mot_1m_ent
        mot_2m_valid
        mot_2m_mean
        mot_2m_std
        mot_2m_nz
        mot_2m_b1
        mot_2m_b2
        mot_2m_b3
        mot_2m_burstpm
        mot_2m_transpm
        mot_2m_adiff
        mot_2m_stillsec
        mot_2m_ent
        mot_5m_valid
        mot_5m_mean
        mot_5m_std
        mot_5m_nz
        mot_5m_b1
        mot_5m_b2
        mot_5m_b3
        mot_5m_burstpm
        mot_5m_transpm
        mot_5m_adiff
        mot_5m_stillsec
        mot_5m_ent
        mot_15m_valid
        mot_15m_mean
        mot_15m_std
        mot_15m_nz
        mot_15m_b1
        mot_15m_b2
        mot_15m_b3
        mot_15m_burstpm
        mot_15m_transpm
        mot_15m_adiff
        mot_15m_stillsec
        mot_15m_ent
        mot_30m_valid
        mot_30m_mean
        mot_30m_std
        mot_30m_nz
        mot_30m_b1
        mot_30m_b2
        mot_30m_b3
        mot_30m_burstpm
        mot_30m_transpm
        mot_30m_adiff
        mot_30m_stillsec
        mot_30m_ent
        mot_60m_valid
        mot_60m_mean
        mot_60m_std
        mot_60m_nz
        mot_60m_b1
        mot_60m_b2
        mot_60m_b3
        mot_60m_burstpm
        mot_60m_transpm
        mot_60m_adiff
        mot_60m_stillsec
        mot_60m_ent
        hr_epoch_missing
        hr_epoch_gap_sec
        hr_night_median
        hr_night_mad
        hr_epoch_dev_scaled
        hr_1m_n
        hr_1m_mean
        hr_1m_std
        hr_1m_min
        hr_1m_max
        hr_1m_slope
        hr_1m_devnight
        hr_2m_n
        hr_2m_mean
        hr_2m_std
        hr_2m_min
        hr_2m_max
        hr_2m_slope
        hr_2m_devnight
        hr_5m_n
        hr_5m_mean
        hr_5m_std
        hr_5m_min
        hr_5m_max
        hr_5m_slope
        hr_5m_devnight
        hr_15m_n
        hr_15m_mean
        hr_15m_std
        hr_15m_min
        hr_15m_max
        hr_15m_slope
        hr_15m_devnight
        hr_30m_n
        hr_30m_mean
        hr_30m_std
        hr_30m_min
        hr_30m_max
        hr_30m_slope
        hr_30m_devnight
        hr_60m_n
        hr_60m_mean
        hr_60m_std
        hr_60m_min
        hr_60m_max
        hr_60m_slope
        hr_60m_devnight
        hr_delta_1m_5m
        hr_delta_5m_30m
        ctx_epoch
        ctx_min_since_start
        ctx_frac_elapsed
        ctx_night_minutes
        ctx_phase_sin
        ctx_phase_cos
    """.trimIndent().lines().map { it.trim() }.toTypedArray()

    const val N_FEATURES = 127

    init {
        require(FEATURE_NAMES.size == N_FEATURES) { "feature schema size mismatch: ${FEATURE_NAMES.size}" }
    }

    private data class HrStats(
        val n: Int,
        val mean: Double,
        val std: Double,
        val min: Double,
        val max: Double,
        val slope: Double
    )

    fun extract(
        bucket: ByteArray,
        hrTimesSec: DoubleArray,
        hrValues: DoubleArray,
        nEpochs: Int
    ): Array<FloatArray> {
        require(nEpochs > 0) { "nEpochs must be positive" }
        require(hrTimesSec.size == hrValues.size) { "HR time/value size mismatch" }
        val n = nEpochs
        val cols = ArrayList<DoubleArray>(N_FEATURES)
        fun add(col: DoubleArray) { cols.add(col) }

        // ---------- Motion features ----------
        val epValid = DoubleArray(n)
        val epB = DoubleArray(n)
        val epB2 = DoubleArray(n)
        val epNz = DoubleArray(n)
        val epC1 = DoubleArray(n)
        val epC2 = DoubleArray(n)
        val epC3 = DoubleArray(n)
        val epStarts = DoubleArray(n)
        val epTrans = DoubleArray(n)
        val epAdiff = DoubleArray(n)
        val stillEpoch = IntArray(n)
        var prevValid = false
        var prevActive = false
        var prevB = 0.0
        for (e in 0 until n) {
            var run = 0
            var best = 0
            for (j in 0 until 60) {
                val sec = e * 60 + j
                val raw = if (sec < bucket.size) bucket[sec].toInt() else -1
                val valid = raw >= 0
                val b = if (valid) raw.toDouble() else 0.0
                val active = valid && b >= 1.0
                if (valid) {
                    epValid[e] += 1.0
                    epB[e] += b
                    epB2[e] += b * b
                    if (b >= 1.0) epNz[e] += 1.0
                    if (b == 1.0) epC1[e] += 1.0
                    if (b == 2.0) epC2[e] += 1.0
                    if (b == 3.0) epC3[e] += 1.0
                }
                if (active && !(prevValid && prevActive)) epStarts[e] += 1.0
                if (valid && prevValid && b != prevB) epTrans[e] += 1.0
                if (valid && prevValid) epAdiff[e] += abs(b - prevB)
                prevValid = valid
                prevActive = active
                prevB = b
                if (b == 0.0) {
                    run++
                    if (run > best) best = run
                } else {
                    run = 0
                }
            }
            stillEpoch[e] = best
        }

        val ep = arrayOf(epValid, epB, epB2, epNz, epC1, epC2, epC3, epStarts, epTrans, epAdiff)
        for (w in SCALES) {
            val prefix = Array(ep.size) { k -> prefix(ep[k]) }
            val sums = Array(ep.size) { k -> windowSums(prefix[k], w, n) }
            val sB = sums[1]
            val sB2 = sums[2]
            val sV = sums[0]
            val mean = DoubleArray(n) { Double.NaN }
            val std = DoubleArray(n) { Double.NaN }
            val validFrac = DoubleArray(n) { Double.NaN }
            val nz = DoubleArray(n) { Double.NaN }
            val f1 = DoubleArray(n) { Double.NaN }
            val f2 = DoubleArray(n) { Double.NaN }
            val f3 = DoubleArray(n) { Double.NaN }
            val burstPm = DoubleArray(n) { Double.NaN }
            val transPm = DoubleArray(n) { Double.NaN }
            val adiffMean = DoubleArray(n) { Double.NaN }
            val stillMax = DoubleArray(n)
            val ent = DoubleArray(n) { Double.NaN }
            for (e in 0 until n) {
                val s0 = e - w / 2
                val startEpoch = max(0, s0).coerceAtMost(n)
                val endEpoch = (s0 + w).coerceIn(0, n)
                val vsec = sV[e]
                val totalSec = (endEpoch - startEpoch) * 60.0
                if (totalSec > 0) validFrac[e] = vsec / totalSec
                var bestStill = 0
                if (endEpoch > startEpoch) {
                    for (ee in startEpoch until endEpoch) if (stillEpoch[ee] > bestStill) bestStill = stillEpoch[ee]
                }
                stillMax[e] = bestStill.toDouble()
                if (vsec > 0) {
                    val m = sB[e] / vsec
                    val m2 = sB2[e] / vsec
                    mean[e] = m
                    std[e] = sqrt(max(0.0, m2 - m * m))
                    val denom = max(vsec, 1.0)
                    nz[e] = sums[3][e] / denom
                    f1[e] = sums[4][e] / denom
                    f2[e] = sums[5][e] / denom
                    f3[e] = sums[6][e] / denom
                    val validMin = max(vsec / 60.0, 1e-9)
                    burstPm[e] = sums[7][e] / validMin
                    transPm[e] = sums[8][e] / validMin
                    adiffMean[e] = sums[9][e] / vsec
                    val p0 = (1.0 - nz[e]).coerceIn(1e-12, 1.0)
                    val p1 = f1[e].coerceIn(1e-12, 1.0)
                    val p2 = f2[e].coerceIn(1e-12, 1.0)
                    val p3 = f3[e].coerceIn(1e-12, 1.0)
                    ent[e] = -(p0 * ln(p0) + p1 * ln(p1) + p2 * ln(p2) + p3 * ln(p3))
                }
            }
            add(validFrac)
            add(mean)
            add(std)
            add(nz)
            add(f1)
            add(f2)
            add(f3)
            add(burstPm)
            add(transPm)
            add(adiffMean)
            add(stillMax)
            add(ent)
        }

        // ---------- HR features ----------
        val points = ArrayList<Pair<Double, Double>>(hrTimesSec.size)
        val limitSec = n * 60.0
        for (i in hrTimesSec.indices) {
            val t = hrTimesSec[i]
            val v = hrValues[i]
            if (t >= 0.0 && t < limitSec && v.isFinite() && v > 20.0 && v < 250.0) {
                points.add(t to v)
            }
        }
        points.sortBy { it.first }
        val ht = DoubleArray(points.size) { points[it].first }
        val hv = DoubleArray(points.size) { points[it].second }
        val nightMed = median(hv)
        val nightMad = if (hv.isEmpty()) Double.NaN else {
            val dev = DoubleArray(hv.size) { abs(hv[it] - nightMed) }
            median(dev)
        }

        val epMean = DoubleArray(n)
        val epN = DoubleArray(n)
        val epGap = DoubleArray(n)
        for (e in 0 until n) {
            val a = e * 60.0
            val b = a + 60.0
            val s = lowerBound(ht, a)
            val en = lowerBound(ht, b)
            val st = hrStats(ht, hv, s, en)
            epMean[e] = st.mean
            epN[e] = st.n.toDouble()
            if (ht.isNotEmpty()) {
                val center = a + 30.0
                val pos = lowerBound(ht, center)
                val d1 = if (pos < ht.size) abs(ht[pos] - center) else 1e9
                val d2 = if (pos > 0) abs(ht[pos - 1] - center) else 1e9
                epGap[e] = min(d1, d2)
            } else {
                epGap[e] = Double.NaN
            }
        }
        val missing = DoubleArray(n) { if (epN[it] == 0.0) 1.0 else 0.0 }
        val gapClip = DoubleArray(n) { if (epGap[it].isNaN()) Double.NaN else min(epGap[it], 3600.0) }
        val nightMedCol = DoubleArray(n) { nightMed }
        val nightMadCol = DoubleArray(n) { nightMad }
        val devScaled = DoubleArray(n) { Double.NaN }
        if (nightMed.isFinite()) {
            val denom = max(nightMad * 1.4826, 2.0)
            for (e in 0 until n) {
                if (!epMean[e].isNaN()) devScaled[e] = (epMean[e] - nightMed) / denom
            }
        }
        add(missing)
        add(gapClip)
        add(nightMedCol)
        add(nightMadCol)
        add(devScaled)

        val hourWindowMeans = HashMap<Int, DoubleArray>()
        for (w in SCALES) {
            val nCol = DoubleArray(n)
            val mean = DoubleArray(n) { Double.NaN }
            val std = DoubleArray(n) { Double.NaN }
            val mn = DoubleArray(n) { Double.NaN }
            val mx = DoubleArray(n) { Double.NaN }
            val slope = DoubleArray(n) { Double.NaN }
            val dev = DoubleArray(n) { Double.NaN }
            for (e in 0 until n) {
                val s0 = e - w / 2
                val startEpoch = max(0, s0).coerceAtMost(n)
                val endEpoch = (s0 + w).coerceIn(0, n)
                val a = startEpoch * 60.0
                val b = endEpoch * 60.0
                val s = lowerBound(ht, a)
                val en = lowerBound(ht, b)
                val st = hrStats(ht, hv, s, en)
                nCol[e] = st.n.toDouble()
                mean[e] = st.mean
                std[e] = st.std
                mn[e] = st.min
                mx[e] = st.max
                slope[e] = st.slope
                if (!st.mean.isNaN() && nightMed.isFinite()) dev[e] = st.mean - nightMed
            }
            add(nCol)
            add(mean)
            add(std)
            add(mn)
            add(mx)
            add(slope)
            add(dev)
            hourWindowMeans[w] = mean
        }
        val m1 = hourWindowMeans.getValue(1)
        val m5 = hourWindowMeans.getValue(5)
        val m30 = hourWindowMeans.getValue(30)
        add(DoubleArray(n) { m1[it] - m5[it] })
        add(DoubleArray(n) { m5[it] - m30[it] })

        // ---------- Context features ----------
        val ctxEpoch = DoubleArray(n) { it.toDouble() }
        val frac = DoubleArray(n) { (it + 0.5) / max(n, 1) }
        add(ctxEpoch)
        add(ctxEpoch.copyOf())
        add(frac)
        add(DoubleArray(n) { n.toDouble() })
        add(DoubleArray(n) { kotlin.math.sin(2.0 * Math.PI * frac[it]) })
        add(DoubleArray(n) { kotlin.math.cos(2.0 * Math.PI * frac[it]) })

        require(cols.size == N_FEATURES) { "expected $N_FEATURES feature columns, got ${cols.size}" }
        return Array(n) { e -> FloatArray(N_FEATURES) { c -> cols[c][e].toFloat() } }
    }

    private fun prefix(arr: DoubleArray): DoubleArray {
        val out = DoubleArray(arr.size + 1)
        for (i in arr.indices) out[i + 1] = out[i] + arr[i]
        return out
    }

    private fun windowSums(pref: DoubleArray, w: Int, n: Int): DoubleArray {
        val out = DoubleArray(n)
        for (e in 0 until n) {
            val s0 = e - w / 2
            val start = s0.coerceIn(0, n)
            val end = (s0 + w).coerceIn(0, n)
            out[e] = pref[end] - pref[start]
        }
        return out
    }

    private fun lowerBound(arr: DoubleArray, value: Double): Int {
        var lo = 0
        var hi = arr.size
        while (lo < hi) {
            val mid = (lo + hi) ushr 1
            if (arr[mid] < value) lo = mid + 1 else hi = mid
        }
        return lo
    }

    private fun hrStats(t: DoubleArray, v: DoubleArray, s: Int, en: Int): HrStats {
        val len = en - s
        if (len <= 0) return HrStats(0, Double.NaN, Double.NaN, Double.NaN, Double.NaN, Double.NaN)
        var sum = 0.0
        var mn = Double.POSITIVE_INFINITY
        var mx = Double.NEGATIVE_INFINITY
        for (i in s until en) {
            val x = v[i]
            sum += x
            if (x < mn) mn = x
            if (x > mx) mx = x
        }
        val mean = sum / len
        val std: Double
        if (len > 1) {
            var ss = 0.0
            for (i in s until en) {
                val d = v[i] - mean
                ss += d * d
            }
            std = sqrt(ss / len)
        } else {
            std = 0.0
        }
        var slope = Double.NaN
        if (len >= 2) {
            var tsum = 0.0
            for (i in s until en) tsum += t[i]
            val tm = tsum / len
            var den = 0.0
            var num = 0.0
            for (i in s until en) {
                val dt = t[i] - tm
                den += dt * dt
                num += dt * (v[i] - mean)
            }
            if (den > 0.0) slope = num / den * 60.0
        }
        return HrStats(len, mean, std, mn, mx, slope)
    }

    private fun median(values: DoubleArray): Double {
        if (values.isEmpty()) return Double.NaN
        val sorted = values.copyOf()
        sorted.sort()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2.0
    }
}
