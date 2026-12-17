package app.aerion.data

import android.content.Context
import android.util.Log
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Local archive of every watch sleep file received by Aerion.
 *
 * For each raw watch sleep file we store:
 *  - <key>.bin   exact bytes from the watch (file header + sensor packets + CRC)
 *  - <key>.json  parsed session summary + per-minute stage timeline (labels)
 *  - index.jsonl append-only summary line for quick inspection
 *
 * This lets the tablet sync sleep from the watch for weeks without a laptop.
 * Pull `filesDir/sleep_archive/` (plus aerion.db if desired) when ready to train.
 */
object SleepArchive {
    private const val TAG = "AerionSleepArchive"
    const val DIR_NAME = "sleep_archive"

    fun dir(context: Context): File = File(context.filesDir, DIR_NAME).apply { mkdirs() }

    fun rawFileCount(context: Context): Int =
        dir(context).listFiles { f -> f.isFile && f.name.endsWith(".bin") }?.size ?: 0

    fun rawBytes(context: Context): Long =
        dir(context).listFiles { f -> f.isFile && f.name.endsWith(".bin") }?.sumOf { it.length() } ?: 0L

    @Synchronized
    fun archive(
        context: Context,
        data: ByteArray,
        fileId: XiaomiActivityFileId,
        session: SleepSession?,
        stages: List<SleepStageSample>
    ): File? {
        return runCatching {
            val dir = dir(context)
            val key = "${fileId.timestampMs / 1000L}_${fileId.timezone}_" +
                "t${fileId.typeCode}_s${fileId.subtypeCode}_d${fileId.detailTypeCode}_v${fileId.version}"
            val rawName = "$key.bin"
            val rawFile = File(dir, rawName)
            val rawTmp = File(dir, "$rawName.tmp")
            rawTmp.writeBytes(data)
            if (!rawTmp.renameTo(rawFile)) {
                rawFile.writeBytes(data)
                rawTmp.delete()
            }

            val crcOk = isValidCrc(data)
            val now = System.currentTimeMillis()
            val meta = JSONObject().apply {
                put("schema", "aerion-sleep-archive-v1")
                put("rawFile", rawName)
                put("rawSize", data.size)
                put("crcOk", crcOk)
                put("archivedAtMs", now)
                put("fileId", JSONObject().apply {
                    put("timestampMs", fileId.timestampMs)
                    put("timezone", fileId.timezone)
                    put("typeCode", fileId.typeCode)
                    put("subtypeCode", fileId.subtypeCode)
                    put("detailTypeCode", fileId.detailTypeCode)
                    put("version", fileId.version)
                })
                if (session != null) {
                    put("session", JSONObject().apply {
                        put("startMs", session.startMs)
                        put("endMs", session.endMs)
                        put("dateIso", session.dateIso)
                        put("totalMinutes", session.totalMinutes)
                        putOpt("deepMinutes", session.deepMinutes)
                        putOpt("lightMinutes", session.lightMinutes)
                        putOpt("remMinutes", session.remMinutes)
                        putOpt("awakeMinutes", session.awakeMinutes)
                        putOpt("inBedMinutes", session.inBedMinutes)
                        putOpt("avgSleepingHr", session.avgSleepingHr)
                        putOpt("minSleepingHr", session.minSleepingHr)
                        putOpt("maxSleepingHr", session.maxSleepingHr)
                        putOpt("spo2Avg", session.spo2Avg)
                        putOpt("spo2Min", session.spo2Min)
                        putOpt("spo2Max", session.spo2Max)
                        putOpt("avgRespiratoryRate", session.avgRespiratoryRate)
                        putOpt("hrvRmssdMs", session.hrvRmssdMs)
                        putOpt("snoreAvg", session.snoreAvg)
                        putOpt("sleepQuality", session.sleepQuality)
                        putOpt("wakeUps", session.wakeUps)
                        putOpt("isFinalized", session.isFinalized)
                        putOpt("modelVersion", session.modelVersion)
                    })
                } else {
                    put("session", JSONObject.NULL)
                }
                put("stageCount", stages.size)
                put("stages", JSONArray().apply {
                    stages.forEach { s ->
                        put(JSONArray().put(s.timestampMs).put(s.stage))
                    }
                })
            }
            val jsonName = "$key.json"
            val jsonFile = File(dir, jsonName)
            val jsonTmp = File(dir, "$jsonName.tmp")
            jsonTmp.writeText(meta.toString(2))
            if (!jsonTmp.renameTo(jsonFile)) {
                jsonFile.writeText(meta.toString(2))
                jsonTmp.delete()
            }

            val indexLine = JSONObject().apply {
                put("archivedAtMs", now)
                put("rawFile", rawName)
                put("rawSize", data.size)
                put("crcOk", crcOk)
                put("timestampMs", fileId.timestampMs)
                putOpt("dateIso", session?.dateIso)
                putOpt("totalMinutes", session?.totalMinutes)
                putOpt("deepMinutes", session?.deepMinutes)
                putOpt("lightMinutes", session?.lightMinutes)
                putOpt("remMinutes", session?.remMinutes)
                putOpt("awakeMinutes", session?.awakeMinutes)
                putOpt("modelVersion", session?.modelVersion)
                putOpt("stageCount", if (session != null) stages.size else null)
            }
            runCatching { File(dir, "index.jsonl").appendText(indexLine.toString() + "\n") }

            Log.i(TAG, "Archived sleep raw ${data.size}B -> $rawName (stages=${stages.size}, parsed=${session != null})")
            rawFile
        }.onFailure {
            Log.w(TAG, "Failed to archive sleep file", it)
        }.getOrNull()
    }

    private fun JSONObject.putOpt(key: String, value: Any?) {
        if (value == null) put(key, JSONObject.NULL) else put(key, value)
    }

    private fun isValidCrc(data: ByteArray): Boolean {
        if (data.size < 4) return false
        return runCatching {
            val crc = java.util.zip.CRC32()
            crc.update(data, 0, data.size - 4)
            val expected = java.nio.ByteBuffer.wrap(data, data.size - 4, 4)
                .order(java.nio.ByteOrder.LITTLE_ENDIAN).int.toLong() and 0xFFFFFFFFL
            crc.value == expected
        }.getOrDefault(false)
    }
}
