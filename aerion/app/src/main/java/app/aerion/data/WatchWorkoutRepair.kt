package app.aerion.data

import java.io.File

/**
 * Repairs workout rows stored by earlier builds from their retained raw summary files.
 *
 * Earlier parsers read Redmi Watch 2 Lite v4 walking/running summaries one byte early,
 * producing corrupt durations/distances/calories and a bogus 1970s start timestamp. Those
 * workouts have already been acknowledged on the watch, so they will not be fetched again.
 * The raw summary file is still in [rawDir], so we can re-parse it and merge back any
 * per-second details and GPS points that were stored separately under the real timestamp.
 */
object WatchWorkoutRepair {
    data class Plan(
        val upserts: List<WatchWorkout>,
        val deletes: List<Long>
    )

    private const val MATCH_WINDOW_MS = 5L * 60L * 1000L

    fun planSummaryRepair(rawDir: File, existing: List<WatchWorkout>): Plan {
        if (!rawDir.isDirectory) return Plan(emptyList(), emptyList())
        val files = rawDir.listFiles()
            ?.filter { it.isFile && it.name.endsWith(".bin") }
            .orEmpty()
            .sortedBy { it.name }

        val upserts = ArrayList<WatchWorkout>()
        val deletes = LinkedHashSet<Long>()
        val claimed = HashSet<Long>()

        for (file in files) {
            val parsed = runCatching {
                XiaomiWorkoutParser.parse(file.readBytes())
            }.getOrNull() as? ParsedWorkoutFile.Summary ?: continue
            val fresh = parsed.workout

            val associated = existing.filter { row ->
                row.rawFile == file.absolutePath ||
                    (kotlin.math.abs(row.startMs - fresh.startMs) <= MATCH_WINDOW_MS && (
                        ((row.activityName == "Workout" || row.activityName.isBlank()) &&
                            (row.detailSamples.isNotEmpty() || row.gpsPoints.isNotEmpty())) ||
                            (row.subtypeCode == fresh.subtypeCode &&
                                row.version == fresh.version &&
                                row.rawFile == null)
                        ))
            }
            if (fresh.startMs in claimed || associated.any { it.startMs in claimed }) continue

            // Any existing row for this workout is authoritative for details/GPS, since
            // those tables only depend on the summary's identity (the raw summary is fresh).
            val detail = associated.asSequence()
                .map { it.detailSamples }.firstOrNull { it.isNotEmpty() }.orEmpty()
            val gps = associated.asSequence()
                .map { it.gpsPoints }.firstOrNull { it.isNotEmpty() }.orEmpty()
            val rawPath = associated.asSequence()
                .mapNotNull { it.rawFile }.firstOrNull { it == file.absolutePath } ?: file.absolutePath
            val merged = fresh.copy(
                detailSamples = detail,
                gpsPoints = gps,
                rawFile = rawPath
            )

            val unchanged = associated.any { row ->
                row.startMs == merged.startMs &&
                    row.endMs == merged.endMs &&
                    row.subtypeCode == merged.subtypeCode &&
                    row.version == merged.version &&
                    row.activityName == merged.activityName &&
                    row.activeSeconds == merged.activeSeconds &&
                    row.calories == merged.calories &&
                    row.avgHr == merged.avgHr &&
                    row.maxHr == merged.maxHr &&
                    row.minHr == merged.minHr &&
                    row.distanceMeters == merged.distanceMeters &&
                    row.steps == merged.steps &&
                    row.trainingEffect == merged.trainingEffect &&
                    row.detailSamples == merged.detailSamples &&
                    row.gpsPoints == merged.gpsPoints
            }
            if (!unchanged) {
                val conflict = existing.any { it.startMs == merged.startMs && it !in associated }
                if (!conflict) {
                    associated.forEach { row ->
                        if (row.startMs != merged.startMs) deletes.add(row.startMs)
                    }
                    upserts.add(merged)
                }
            }
            associated.forEach { claimed.add(it.startMs) }
            claimed.add(merged.startMs)
        }
        return Plan(upserts, deletes.toList())
    }
}
