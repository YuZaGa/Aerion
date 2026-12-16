package app.aerion.ui.history

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.data.CyclingSession
import app.aerion.data.HrSample
import app.aerion.data.RideAnalytics
import app.aerion.data.WatchWorkout
import app.aerion.ui.components.AerionPageFrame
import app.aerion.ui.components.AerionScrollPage
import app.aerion.ui.ride.HrTraceChart
import app.aerion.ui.ride.ZoneDistributionBar
import app.aerion.ui.theme.AerionColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HistoryScreen(
    sessions: List<CyclingSession>,
    watchWorkouts: List<WatchWorkout> = emptyList(),
    loadSamples: (Long) -> List<HrSample>,
    onExportCsv: (CyclingSession) -> Unit,
    onExportFit: (CyclingSession, List<HrSample>) -> Unit = { _, _ -> },
    onUpdateNotes: (Long, Int?, String?, String) -> Unit,
    onDeleteSession: (Long) -> Unit
) {
    var selectedSessionId by remember { mutableStateOf<Long?>(null) }
    var searchQuery by remember { mutableStateOf("") }

    // Always resolve the live record from the latest sessions list so background
    // updates (e.g. HRR saved after a ride) show up in an already-open detail view.
    val detail = selectedSessionId?.let { id -> sessions.firstOrNull { it.id == id } }
    if (detail != null) {
        val samples = remember(detail.id) { loadSamples(detail.id) }
        val sessionWithSamples = detail.copy(samples = samples)
        SessionDetailView(
            session = sessionWithSamples,
            onBack = { selectedSessionId = null },
            onExportCsv = { onExportCsv(sessionWithSamples) },
            onExportFit = { onExportFit(sessionWithSamples, samples) },
            onSaveNotes = { rpe, talk, notes ->
                onUpdateNotes(detail.id, rpe, talk, notes)
            },
            onDelete = {
                onDeleteSession(detail.id)
                selectedSessionId = null
            }
        )
        return
    }

    AerionPageFrame {
        Text("Rides", color = AerionColors.TextPrimary, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Spacer(Modifier.height(6.dp))
        val weekStart = RideAnalytics.startOfWeekMs(System.currentTimeMillis())
        val weekSessions = sessions.filter { it.startedAtMs >= weekStart }
        if (sessions.isNotEmpty()) {
            Text(
                text = "This week: ${weekSessions.size} rides · ${weekSessions.sumOf { it.durationSeconds } / 60} min total · ${sessions.size} all-time",
                color = AerionColors.TextMuted,
                fontSize = 12.sp
            )
            Spacer(Modifier.height(10.dp))
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text("Filter rides by notes or BPM") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
        Spacer(Modifier.height(12.dp))
        val filtered = remember(sessions, searchQuery) {
            val q = searchQuery.trim().lowercase()
            if (q.isEmpty()) sessions else sessions.filter {
                it.notes.lowercase().contains(q) ||
                    it.avgHr.toString().contains(q) ||
                    (it.talkTest?.lowercase()?.contains(q) == true)
            }
        }
        val filteredWorkouts = remember(watchWorkouts, searchQuery) {
            val q = searchQuery.trim().lowercase()
            if (q.isEmpty()) watchWorkouts else watchWorkouts.filter {
                it.activityName.lowercase().contains(q) ||
                    it.avgHr?.toString()?.contains(q) == true ||
                    it.calories?.toString()?.contains(q) == true ||
                    it.steps?.toString()?.contains(q) == true
            }
        }
        if (filtered.isEmpty() && filteredWorkouts.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
            ) {
                Text(
                    text = when {
                        sessions.isEmpty() && watchWorkouts.isEmpty() -> "Your finished rides will appear here automatically with full HR traces, zones, and CSV/FIT export."
                        else -> "No rides or workouts match “${searchQuery.trim()}”. Try clearing the filter."
                    },
                    color = AerionColors.TextMuted,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(20.dp)
                )
            }
        } else {
            val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
            val dayKeyFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
            val headerFmt = remember { SimpleDateFormat("EEEE, MMM d", Locale.getDefault()) }
            val todayKey = remember { dayKeyFmt.format(Date()) }
            val yesterdayKey = remember {
                dayKeyFmt.format(Date(System.currentTimeMillis() - 24L * 60 * 60 * 1000))
            }
            val grouped = remember(filtered, todayKey) {
                filtered.groupBy { dayKeyFmt.format(Date(it.startedAtMs)) }
            }
            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                if (filtered.isEmpty() && (sessions.isNotEmpty() || watchWorkouts.isNotEmpty())) {
                    item(key = "no_match") {
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(24.dp),
                            colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
                        ) {
                            Text(
                                text = "No rides or workouts match “${searchQuery.trim()}”. Try clearing the filter.",
                                color = AerionColors.TextMuted,
                                fontSize = 14.sp,
                                modifier = Modifier.padding(20.dp)
                            )
                        }
                    }
                }
                grouped.forEach { (dayKey, daySessions) ->
                    item(key = "header_$dayKey") {
                        val label = when (dayKey) {
                            todayKey -> "TODAY"
                            yesterdayKey -> "YESTERDAY"
                            else -> headerFmt.format(Date(daySessions.first().startedAtMs)).uppercase(Locale.getDefault())
                        }
                        Text(
                            text = label,
                            color = AerionColors.TextMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.8.sp,
                            modifier = Modifier.padding(top = 4.dp, start = 4.dp)
                        )
                    }
                    items(daySessions, key = { it.id }) { session ->
                        Card(
                            modifier = Modifier.fillMaxWidth().clickable { selectedSessionId = session.id },
                            shape = RoundedCornerShape(22.dp),
                            colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
                        ) {
                            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                    Text("Indoor Cycling", color = AerionColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                    Text(timeFmt.format(Date(session.startedAtMs)), color = AerionColors.TextMuted, fontSize = 12.sp)
                                }
                                Text(
                                    text = buildString {
                                        append("${RideAnalytics.formatDuration(session.durationSeconds)} · Avg ${session.avgHr} bpm · Max ${session.maxHr}")
                                        append(" · Drift ${RideAnalytics.formatDrift(session.cardiacDriftPercent)}")
                                        session.hrr60s?.let { append(" · HRR −$it") }
                                    },
                                    color = AerionColors.TextMuted,
                                    fontSize = 13.sp,
                                    style = TextStyle(fontFeatureSettings = "tnum")
                                )
                                if (session.notes.isNotBlank()) {
                                    Text(
                                        text = session.notes,
                                        color = AerionColors.TextMuted,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                ZoneDistributionBar(session.timeBelowSeconds, session.timeInTargetSeconds, session.timeAboveSeconds)
                            }
                        }
                    }
                }
                if (filteredWorkouts.isNotEmpty()) {
                    item(key = "watch_workouts_header") {
                        Spacer(Modifier.height(6.dp))
                        Text(
                            text = "WATCH WORKOUTS · ${filteredWorkouts.size}",
                            color = AerionColors.TextMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.8.sp,
                            modifier = Modifier.padding(top = 4.dp, start = 4.dp)
                        )
                        Text(
                            text = "Decoded from watch sports summary + GPS files (measured).",
                            color = AerionColors.TextMuted,
                            fontSize = 11.sp,
                            modifier = Modifier.padding(start = 4.dp, top = 2.dp)
                        )
                    }
                    items(filteredWorkouts, key = { "ww_${it.startMs}" }) { workout ->
                        WatchWorkoutCard(workout)
                    }
                }
            }
        }
    }
}

@Composable
private fun WatchWorkoutCard(workout: WatchWorkout) {
    val dateFmt = remember { SimpleDateFormat("MMM d · HH:mm", Locale.getDefault()) }
    val durationSec = workout.activeSeconds ?: ((workout.endMs - workout.startMs) / 1000L).toInt().coerceAtLeast(0)
    Card(
        modifier = Modifier.fillMaxWidth(),
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(workout.activityName, color = AerionColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                Text(dateFmt.format(Date(workout.startMs)), color = AerionColors.TextMuted, fontSize = 12.sp)
            }
            Text(
                text = buildString {
                    append(RideAnalytics.formatDuration(durationSec))
                    workout.distanceMeters?.takeIf { it > 0 }?.let { append(" · %.2f km".format(it / 1000.0)) }
                    workout.calories?.let { append(" · $it kcal") }
                    workout.avgHr?.let { append(" · Avg $it bpm") }
                    workout.maxHr?.let { append(" · Max $it") }
                    workout.steps?.takeIf { it > 0 }?.let { append(" · $it steps") }
                },
                color = AerionColors.TextMuted,
                fontSize = 13.sp,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
            if (workout.gpsPoints.size >= 2) {
                val points = workout.gpsPoints
                androidx.compose.foundation.Canvas(
                    modifier = Modifier.fillMaxWidth().height(90.dp)
                ) {
                    val minLat = points.minOf { it.latitude }
                    val maxLat = points.maxOf { it.latitude }
                    val minLon = points.minOf { it.longitude }
                    val maxLon = points.maxOf { it.longitude }
                    val latRange = (maxLat - minLat).coerceAtLeast(0.00001)
                    val lonRange = (maxLon - minLon).coerceAtLeast(0.00001)
                    val pad = 8f
                    val path = androidx.compose.ui.graphics.Path()
                    points.forEachIndexed { idx, p ->
                        val x = pad + ((p.longitude - minLon) / lonRange).toFloat() * (size.width - 2 * pad)
                        val y = size.height - pad - ((p.latitude - minLat) / latRange).toFloat() * (size.height - 2 * pad)
                        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(
                        path,
                        AerionColors.BelowSky,
                        style = androidx.compose.ui.graphics.drawscope.Stroke(width = 5f)
                    )
                }
                Text(
                    "GPS route · ${workout.gpsPoints.size} points",
                    color = AerionColors.TextMuted,
                    fontSize = 10.sp
                )
            } else {
                Text("No GPS route recorded for this workout", color = AerionColors.TextMuted, fontSize = 10.sp)
            }
            val detail = workout.detailSamples
            val hrPoints = detail.mapNotNull { s -> s.hr?.takeIf { it in 25..250 }?.let { s.timestampMs to it } }
            if (hrPoints.size >= 2) {
                Text(
                    "PER-SECOND HEART RATE · ${hrPoints.size} samples",
                    color = AerionColors.TextMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp
                )
                val minHr = hrPoints.minOf { it.second }
                val maxHr = hrPoints.maxOf { it.second }
                androidx.compose.foundation.Canvas(modifier = Modifier.fillMaxWidth().height(100.dp)) {
                    val hrRange = (maxHr - minHr).coerceAtLeast(10).toFloat()
                    val minT = hrPoints.first().first
                    val tRange = (hrPoints.last().first - minT).coerceAtLeast(1L).toFloat()
                    val path = androidx.compose.ui.graphics.Path()
                    hrPoints.forEachIndexed { idx, (t, hr) ->
                        val x = size.width * ((t - minT) / tRange).coerceIn(0f, 1f)
                        val y = size.height * (1f - (hr - minHr) / hrRange).coerceIn(0f, 1f)
                        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, AerionColors.TargetGreen, style = androidx.compose.ui.graphics.drawscope.Stroke(width = 4f))
                }
                val avgDetailHr = hrPoints.map { it.second }.average().toInt()
                val avgCadence = detail.mapNotNull { it.cadence?.takeIf { c -> c > 0 } }
                    .takeIf { it.isNotEmpty() }?.average()?.toInt()
                val peakSpeed = detail.mapNotNull { it.speedMps }
                    .maxOrNull()?.times(3.6f)?.toInt()
                Text(
                    text = buildList {
                        add("HR $minHr–$maxHr · avg $avgDetailHr bpm")
                        avgCadence?.let { add("cadence $it spm") }
                        peakSpeed?.let { if (it > 0) add("peak $it km/h") }
                    }.joinToString(" · "),
                    color = AerionColors.TextPrimary,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
            }
            workout.rawFile?.let {
                Text("Raw file retained: ${java.io.File(it).name}", color = AerionColors.TextMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SessionDetailView(
    session: CyclingSession,
    onBack: () -> Unit,
    onExportCsv: () -> Unit,
    onExportFit: () -> Unit,
    onSaveNotes: (Int?, String?, String) -> Unit,
    onDelete: () -> Unit
) {
    var notes by remember(session.id) { mutableStateOf(session.notes) }
    var rpeText by remember(session.id) { mutableStateOf(session.rpe?.toString() ?: "") }
    var confirmDelete by remember { mutableStateOf(false) }
    val dateFmt = remember { SimpleDateFormat("EEEE, MMM d · HH:mm", Locale.getDefault()) }

    AerionScrollPage {
        Text("← Back to Rides", color = AerionColors.TargetGreen, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { onBack() })
        Text("Indoor Cycling", color = AerionColors.TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text(
            text = "${dateFmt.format(Date(session.startedAtMs))} · ${RideAnalytics.formatDuration(session.durationSeconds)}",
            color = AerionColors.TextMuted,
            fontSize = 15.sp,
            style = TextStyle(fontFeatureSettings = "tnum")
        )

        Card(Modifier.fillMaxWidth().height(170.dp), shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)) {
            if (session.samples.size >= 2) {
                HrTraceChart(
                    samples = session.samples.map { it.bpm },
                    targetLow = session.targetLow,
                    targetHigh = session.targetHigh,
                    lineColor = AerionColors.TargetGreen,
                    showAxisLabels = true,
                    modifier = Modifier.fillMaxSize().padding(16.dp)
                )
            } else {
                Column(
                    modifier = Modifier.fillMaxSize().padding(18.dp),
                    verticalArrangement = Arrangement.Center,
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text("No HR samples recorded", color = AerionColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Spacer(Modifier.height(4.dp))
                    Text("Manual workouts store summary values only.", color = AerionColors.TextMuted, fontSize = 12.sp)
                }
            }
        }

        ZoneDistributionBar(session.timeBelowSeconds, session.timeInTargetSeconds, session.timeAboveSeconds)

        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StatLine("Avg / Min / Max HR", "${session.avgHr} / ${session.minHr} / ${session.maxHr} bpm")
                StatLine("In Target (${session.targetLow}–${session.targetHigh})", RideAnalytics.formatDuration(session.timeInTargetSeconds))
                StatLine("Below / Above Target", "${RideAnalytics.formatDuration(session.timeBelowSeconds)} / ${RideAnalytics.formatDuration(session.timeAboveSeconds)}")
                StatLine("Cardiac Drift (est.)", RideAnalytics.formatDrift(session.cardiacDriftPercent))
                StatLine("HR Recovery 60s", session.hrr60s?.let { "−$it bpm" } ?: "--")
                StatLine("TRIMP Load (est.)", "%.1f".format(session.trimp))
                session.resistanceLabel?.let { StatLine("Resistance", it) }
            }
        }

        OutlinedTextField(
            value = rpeText,
            onValueChange = { rpeText = it.filter(Char::isDigit).take(2) },
            label = { Text("RPE (1–10)") },
            singleLine = true,
            isError = rpeText.isNotEmpty() && (rpeText.toIntOrNull()?.let { it !in 1..10 } ?: true),
            modifier = Modifier.fillMaxWidth()
        )
        OutlinedTextField(
            value = notes,
            onValueChange = { notes = it },
            label = { Text("Session notes / talk-test") },
            modifier = Modifier.fillMaxWidth()
        )
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(
                onClick = {
                    onSaveNotes(
                        rpeText.toIntOrNull()?.takeIf { it in 1..10 },
                        session.talkTest,
                        notes.trim()
                    )
                },
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(24.dp),
                colors = ButtonDefaults.buttonColors(containerColor = AerionColors.TargetGreen, contentColor = AerionColors.Background)
            ) {
                Text("Save Notes", fontWeight = FontWeight.Bold)
            }
            OutlinedButton(onClick = onExportCsv, modifier = Modifier.weight(1f), shape = RoundedCornerShape(24.dp)) {
                Text("Export CSV", color = AerionColors.TextPrimary)
            }
        }
        OutlinedButton(onClick = onExportFit, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
            Text("Export FIT", color = AerionColors.BelowSky, fontWeight = FontWeight.SemiBold)
        }
        OutlinedButton(onClick = { confirmDelete = true }, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
            Text("Delete Session", color = AerionColors.AboveCoral)
        }
        Spacer(Modifier.height(4.dp))
    }

    if (confirmDelete) {
        AlertDialog(
            onDismissRequest = { confirmDelete = false },
            title = { Text("Delete session?") },
            text = { Text("This permanently removes the ride and its HR samples from this device.") },
            confirmButton = {
                TextButton(onClick = {
                    confirmDelete = false
                    onDelete()
                }) {
                    Text("Delete", color = AerionColors.AboveCoral)
                }
            },
            dismissButton = {
                TextButton(onClick = { confirmDelete = false }) { Text("Cancel") }
            }
        )
    }
}

@Composable
private fun StatLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = AerionColors.TextMuted, fontSize = 13.sp)
        Text(value, color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, style = TextStyle(fontFeatureSettings = "tnum"))
    }
}
