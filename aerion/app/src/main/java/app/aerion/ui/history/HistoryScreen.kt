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
    loadSamples: (Long) -> List<HrSample>,
    onExportCsv: (CyclingSession) -> Unit,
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
        if (filtered.isEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
            ) {
                Text(
                    text = when {
                        sessions.isEmpty() -> "Your finished rides will appear here automatically with full HR traces, zones, and CSV export."
                        else -> "No rides match “${searchQuery.trim()}”. Try clearing the filter."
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
            }
        }
    }
}

@Composable
private fun SessionDetailView(
    session: CyclingSession,
    onBack: () -> Unit,
    onExportCsv: () -> Unit,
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
