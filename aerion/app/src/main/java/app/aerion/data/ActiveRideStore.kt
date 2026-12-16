package app.aerion.data

import android.content.Context
import java.io.BufferedInputStream
import java.io.BufferedOutputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream

data class ActiveRideSnapshot(
    val startedAtMs: Long,
    val accumulatedMs: Long,
    val elapsedSeconds: Int,
    val timeBelowSeconds: Int,
    val timeInTargetSeconds: Int,
    val timeAboveSeconds: Int,
    val targetLow: Int,
    val targetHigh: Int,
    val resistanceLevel: Int,
    val routeId: String,
    val completedKm: Double,
    val startJourneyKm: Double,
    val samples: List<HrSample>
)

/**
 * Lightweight crash-safe checkpoint for an in-progress ride. Written every few
 * seconds while riding so an OS process kill does not lose the session; cleared
 * on Finish/Discard. Uses a tiny binary format to keep writes cheap.
 */
class ActiveRideStore(context: Context) {
    private val file = File(context.filesDir, FILE_NAME)
    private val tmpFile = File(context.filesDir, "$FILE_NAME.tmp")

    @Synchronized
    fun save(snapshot: ActiveRideSnapshot) {
        runCatching {
            DataOutputStream(BufferedOutputStream(FileOutputStream(tmpFile))).use { out ->
                out.writeInt(FORMAT_VERSION)
                out.writeLong(snapshot.startedAtMs)
                out.writeLong(snapshot.accumulatedMs)
                out.writeInt(snapshot.elapsedSeconds)
                out.writeInt(snapshot.timeBelowSeconds)
                out.writeInt(snapshot.timeInTargetSeconds)
                out.writeInt(snapshot.timeAboveSeconds)
                out.writeInt(snapshot.targetLow)
                out.writeInt(snapshot.targetHigh)
                out.writeInt(snapshot.resistanceLevel)
                out.writeUTF(snapshot.routeId.take(200))
                out.writeDouble(snapshot.completedKm)
                out.writeDouble(snapshot.startJourneyKm)
                out.writeInt(snapshot.samples.size)
                snapshot.samples.forEach { sample ->
                    out.writeLong(sample.timestampMs)
                    out.writeInt(sample.bpm)
                    out.writeInt(sample.steps)
                }
                out.flush()
            }
            if (file.exists()) file.delete()
            if (!tmpFile.renameTo(file)) {
                tmpFile.copyTo(file, overwrite = true)
                tmpFile.delete()
            }
        }
    }

    @Synchronized
    fun load(): ActiveRideSnapshot? {
        if (!file.isFile) return null
        val loaded = runCatching {
            DataInputStream(BufferedInputStream(FileInputStream(file))).use { input ->
                val version = input.readInt()
                if (version != FORMAT_VERSION) return@runCatching null
                val startedAtMs = input.readLong()
                val accumulatedMs = input.readLong()
                val elapsedSeconds = input.readInt()
                val below = input.readInt()
                val inTarget = input.readInt()
                val above = input.readInt()
                val targetLow = input.readInt()
                val targetHigh = input.readInt()
                val resistance = input.readInt()
                val routeId = input.readUTF()
                val completedKm = input.readDouble()
                val startJourneyKm = input.readDouble()
                val sampleCount = input.readInt()
                if (sampleCount !in 0..MAX_SAMPLES ||
                    elapsedSeconds < 0 ||
                    accumulatedMs < 0 ||
                    startedAtMs <= 0L
                ) {
                    return@runCatching null
                }
                val samples = ArrayList<HrSample>(sampleCount)
                repeat(sampleCount) {
                    val ts = input.readLong()
                    val bpm = input.readInt()
                    val steps = input.readInt()
                    if (bpm !in 0..300) return@runCatching null
                    samples.add(HrSample(ts, bpm, steps))
                }
                ActiveRideSnapshot(
                    startedAtMs = startedAtMs,
                    accumulatedMs = accumulatedMs,
                    elapsedSeconds = elapsedSeconds,
                    timeBelowSeconds = below.coerceAtLeast(0),
                    timeInTargetSeconds = inTarget.coerceAtLeast(0),
                    timeAboveSeconds = above.coerceAtLeast(0),
                    targetLow = targetLow,
                    targetHigh = targetHigh,
                    resistanceLevel = resistance.coerceIn(1, 8),
                    routeId = routeId,
                    completedKm = completedKm.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0,
                    startJourneyKm = startJourneyKm.takeIf { it.isFinite() }?.coerceAtLeast(0.0) ?: 0.0,
                    samples = samples
                )
            }
        }.getOrNull()
        if (loaded == null) {
            file.delete()
            tmpFile.delete()
        }
        return loaded
    }

    @Synchronized
    fun clear() {
        file.delete()
        tmpFile.delete()
    }

    companion object {
        private const val FILE_NAME = "active_ride.bin"
        private const val FORMAT_VERSION = 1
        private const val MAX_SAMPLES = 200_000
    }
}
