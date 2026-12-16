package app.aerion.data

import android.content.Context
import android.util.Log
import androidx.health.connect.client.HealthConnectClient
import androidx.health.connect.client.PermissionController
import androidx.health.connect.client.permission.HealthPermission
import androidx.health.connect.client.records.ExerciseSessionRecord
import androidx.health.connect.client.records.HeartRateRecord
import androidx.health.connect.client.records.OxygenSaturationRecord
import androidx.health.connect.client.records.Record
import androidx.health.connect.client.records.SleepSessionRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.records.metadata.Metadata
import androidx.health.connect.client.units.Percentage
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * One-way export of Aerion's local measured health data to Android Health Connect.
 * Steps, background heart-rate samples, sleep sessions/stages, manual SpO2 spot checks
 * and cycling exercise sessions are written when the user taps Sync.
 */
object HealthConnectSync {
    val PERMISSIONS: Set<String> = setOf(
        HealthPermission.getWritePermission(StepsRecord::class),
        HealthPermission.getWritePermission(HeartRateRecord::class),
        HealthPermission.getWritePermission(SleepSessionRecord::class),
        HealthPermission.getWritePermission(OxygenSaturationRecord::class),
        HealthPermission.getWritePermission(ExerciseSessionRecord::class)
    )

    fun permissionRequestContract() = PermissionController.createRequestPermissionResultContract()

    fun availabilityMessage(context: Context): String? = when (HealthConnectClient.getSdkStatus(context)) {
        HealthConnectClient.SDK_AVAILABLE -> null
        HealthConnectClient.SDK_UNAVAILABLE_PROVIDER_UPDATE_REQUIRED ->
            "Health Connect app is missing or needs an update on this device."
        else -> "Health Connect is not available on this device."
    }

    suspend fun sync(context: Context, db: AerionDatabase): String {
        availabilityMessage(context)?.let { return it }
        val client = HealthConnectClient.getOrCreate(context)
        val granted = client.permissionController.getGrantedPermissions()
        if (!granted.containsAll(PERMISSIONS)) {
            return "Health Connect permissions not granted"
        }
        val records: List<Record> = buildRecords(db)
        if (records.isEmpty()) return "No local health data to write to Health Connect"
        client.insertRecords(records)
        Log.i("AerionHealthConnect", "Wrote ${records.size} records to Health Connect")
        return "Wrote ${records.size} records to Health Connect"
    }

    private fun localDateRange(dateIso: String): Pair<Instant, Instant>? {
        return runCatching {
            val date = LocalDate.parse(dateIso)
            val zone = ZoneId.systemDefault()
            val start = date.atStartOfDay(zone).toInstant()
            val end = date.plusDays(1).atStartOfDay(zone).toInstant()
            start to end
        }.getOrNull()
    }

    private fun buildRecords(db: AerionDatabase): List<Record> {
        val records = ArrayList<Record>()
        val daily = db.getRecentDailyHealth(30)
            .sortedBy { it.dateIso }
            .filter { it.dateIso.matches(Regex("\\d{4}-\\d{2}-\\d{2}")) }
            .takeLast(14)
        daily.forEach { d ->
            val range = localDateRange(d.dateIso) ?: return@forEach
            val steps = d.steps ?: 0
            if (steps > 0) {
                records.add(
                    StepsRecord(
                        startTime = range.first,
                        startZoneOffset = ZoneOffset.systemDefault().rules.getOffset(range.first),
                        endTime = range.second,
                        endZoneOffset = ZoneOffset.systemDefault().rules.getOffset(range.second),
                        count = steps.toLong(),
                        metadata = Metadata.manualEntry("aerion-steps-${d.dateIso}", 1L)
                    )
                )
            }
        }

        // Background HR samples grouped per day into one HeartRateRecord with multiple samples.
        val dayFmt = java.text.SimpleDateFormat("yyyy-MM-dd", java.util.Locale.US)
        val samples = db.getHealthSamples(0L, Long.MAX_VALUE)
            .filter { it.heartRate != null && it.heartRate in 25..240 }
            .groupBy { dayFmt.format(java.util.Date(it.timestampMs)) }
        samples.forEach { (dateIso, list) ->
            val range = localDateRange(dateIso) ?: return@forEach
            val ordered = list.sortedBy { it.timestampMs }
            val hrSamples = ordered.mapNotNull { s ->
                val hr = s.heartRate ?: return@mapNotNull null
                HeartRateRecord.Sample(
                    time = Instant.ofEpochMilli(s.timestampMs),
                    beatsPerMinute = hr.toLong()
                )
            }
            if (hrSamples.isNotEmpty()) {
                records.add(
                    HeartRateRecord(
                        startTime = Instant.ofEpochMilli(ordered.first().timestampMs),
                        startZoneOffset = ZoneOffset.systemDefault().rules.getOffset(range.first),
                        endTime = Instant.ofEpochMilli(ordered.last().timestampMs + 60_000L),
                        endZoneOffset = ZoneOffset.systemDefault().rules.getOffset(range.second),
                        samples = hrSamples,
                        metadata = Metadata.manualEntry("aerion-hr-$dateIso", 1L)
                    )
                )
            }
        }

        // Sleep sessions with stages, when the watch supplied them.
        db.getRecentSleepSessionsAll().take(14).forEach { s ->
            val stages = db.getSleepStages(s.startMs).sortedBy { it.timestampMs }
            val stageRecords = stages.mapIndexedNotNull { idx, st ->
                val nextTs = stages.getOrNull(idx + 1)?.timestampMs ?: s.endMs
                val end = minOf(nextTs, s.endMs)
                if (end <= st.timestampMs) return@mapIndexedNotNull null
                SleepSessionRecord.Stage(
                    startTime = Instant.ofEpochMilli(st.timestampMs),
                    endTime = Instant.ofEpochMilli(end),
                    stage = when (st.stage) {
                        2 -> SleepSessionRecord.STAGE_TYPE_DEEP
                        3 -> SleepSessionRecord.STAGE_TYPE_LIGHT
                        4 -> SleepSessionRecord.STAGE_TYPE_REM
                        5 -> SleepSessionRecord.STAGE_TYPE_AWAKE
                        else -> SleepSessionRecord.STAGE_TYPE_UNKNOWN
                    }
                )
            }
            records.add(
                SleepSessionRecord(
                    startTime = Instant.ofEpochMilli(s.startMs),
                    startZoneOffset = ZoneOffset.systemDefault().rules.getOffset(Instant.ofEpochMilli(s.startMs)),
                    endTime = Instant.ofEpochMilli(s.endMs),
                    endZoneOffset = ZoneOffset.systemDefault().rules.getOffset(Instant.ofEpochMilli(s.endMs)),
                    metadata = Metadata.manualEntry("aerion-sleep-${s.startMs}", 1L),
                    title = "Aerion watch sleep",
                    notes = "Measured by Redmi Watch 2 Lite, synced via Aerion",
                    stages = stageRecords
                )
            )
        }

        // Manual SpO2 spot checks.
        db.getRecentManualSamples(500).filter { it.typeCode == ManualSampleType.SPO2.code }.forEach { m ->
            if (m.value in 70..100) {
                val instant = Instant.ofEpochMilli(m.timestampMs)
                records.add(
                    OxygenSaturationRecord(
                        time = instant,
                        zoneOffset = ZoneOffset.systemDefault().rules.getOffset(instant),
                        percentage = Percentage(m.value.toDouble()),
                        metadata = Metadata.manualEntry("aerion-spo2-${m.timestampMs}", 1L)
                    )
                )
            }
        }

        // Cycling exercise sessions.
        db.getAllSessions().take(50).forEach { s ->
            if (s.durationSeconds >= 60) {
                val start = Instant.ofEpochMilli(s.startedAtMs)
                val end = Instant.ofEpochMilli(s.endedAtMs)
                records.add(
                    ExerciseSessionRecord(
                        startTime = start,
                        startZoneOffset = ZoneOffset.systemDefault().rules.getOffset(start),
                        endTime = end,
                        endZoneOffset = ZoneOffset.systemDefault().rules.getOffset(end),
                        metadata = Metadata.manualEntry("aerion-ride-${s.startedAtMs}", 1L),
                        exerciseType = ExerciseSessionRecord.EXERCISE_TYPE_BIKING_STATIONARY,
                        title = "Aerion Indoor Cycling",
                        notes = s.notes.takeIf { it.isNotBlank() }
                    )
                )
            }
        }
        return records
    }
}
