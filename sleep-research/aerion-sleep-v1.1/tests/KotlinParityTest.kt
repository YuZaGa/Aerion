import app.aerion.research.sleepv11.CompactSleepModel
import java.io.File
import kotlin.system.measureTimeMillis

/** Test harness: read asset + parity rows, print metadata, probabilities, Viterbi outputs, timing. */
fun main(args: Array<String>) {
    val asset = File(args[0]).inputStream()
    val model = CompactSleepModel(asset)
    val rows = File(args[1]).readLines().filter { it.isNotBlank() }
    val dims = rows[0].trim().split(Regex("\\s+"))
    val n = dims[0].toInt()
    val f = dims[1].toInt()
    require(f == model.featureNames.size)
    val vectors = ArrayList<FloatArray>(n)
    for (i in 1..n) {
        val parts = rows[i].trim().split(Regex("\\s+"))
        require(parts.size == f)
        vectors.add(FloatArray(f) { j ->
            if (parts[j] == "NaN") Float.NaN else parts[j].toFloat()
        })
    }
    println("META features=${model.featureNames.size} classes=${model.classNames.joinToString(",")} " +
            "codes=${model.classAerionCodes.joinToString(",")} epoch=${model.epochSeconds} " +
            "firstFeature=${model.featureNames[0]} lastFeature=${model.featureNames.last()}")
    for (i in vectors.indices) {
        val p = model.predictEpochProbabilities(vectors[i])
        println("ROW $i ${p.joinToString(" ")}")
    }
    // Viterbi parity: partition first up to 200 rows into 4 consecutive sequences of up to 50.
    val seqCount = 4
    for (s in 0 until seqCount) {
        val a = s * 50
        val b = minOf((s + 1) * 50, vectors.size)
        if (a >= b) continue
        val seq = vectors.subList(a, b)
        val cls = model.decodeNightClasses(seq)
        println("VIT $s ${cls.joinToString(",")}")
    }
    // Inference timing: repeat all rows 5 times and report mean ms/epoch.
    var totalMs = 0.0
    for (rep in 0 until 5) {
        val ms = measureTimeMillis { for (v in vectors) model.predictEpochProbabilities(v) }
        totalMs += ms
    }
    println("TIME_MS_PER_EPOCH " + (totalMs / (5.0 * vectors.size)))
    val firstStages = model.decodeNightAerionStages(vectors.subList(0, minOf(50, vectors.size))).toSet()
    println("AERION_STAGE_VALUES ${firstStages.sorted().joinToString(",")}")
}
