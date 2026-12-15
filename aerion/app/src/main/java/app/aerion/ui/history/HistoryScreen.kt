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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.data.CyclingSession
import app.aerion.data.HrSample
import app.aerion.data.RideAnalytics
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
    var selectedSession by remember { mutableStateOf<CyclingSession?>(null) }
    var searchQuery by remember { mutableStateOf("") }

    val detail = selectedSession
    if (detail != null) {
        val samples = remember(detail.id) { loadSamples(detail.id) }
        SessionDetailView(
            session = detail.copy(samples = samples),
            onBack = { selectedSession = null },
            onExportCsv = { onExportCsv(detail.copy(samples = samples)) },
            onSaveNotes = { rpe, talk, notes ->
                onUpdateNotes(detail.id, rpe, talk, notes)
                selectedSession = detail.copy(rpe = rpe, talkTest = talk, notes = notes)
            },
            onDelete = {
                onDeleteSession(detail.id)
                selectedSession = null
            }
        )
        return
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AerionColors.Background)
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Text("History", color = AerionColors.TextPrimary, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        val weekAgo = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
        val weekSessions = sessions.filter { it.startedAtMs >= weekAgo }
        if (sessions.isNotEmpty()) {
            Text(
                text = "This week: ${weekSessions.size} rides · ${weekSessions.sumOf { it.durationSeconds } / 60} min total · ${sessions.size} all-time",
                color = AerionColors.TextMuted,
                fontSize = 12.sp
            )
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                label = { Text("Filter by notes or BPM") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth()
            )
        }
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
                    text = "Your finished rides will appear here automatically with full HR traces, zones, and CSV export.",
                    color = AerionColors.TextMuted,
                    fontSize = 14.sp,
                    modifier = Modifier.padding(20.dp)
                )
            }
        } else {
            val fmt = remember { SimpleDateFormat("MMM d · HH:mm", Locale.getDefault()) }
            LazyColumn(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                items(filtered, key = { it.id }) { session ->
                    Card(
                        modifier = Modifier.fillMaxWidth().clickable { selectedSession = session },
                        shape = RoundedCornerShape(22.dp),
                        colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
                    ) {
                        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                                Text("Indoor Cycling", color = AerionColors.TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
                                Text(fmt.format(Date(session.startedAtMs)), color = AerionColors.TextMuted, fontSize = 12.sp)
                            }
                            Text(
                                text = "${RideAnalytics.formatDuration(session.durationSeconds)} · Avg ${session.avgHr} bpm · Max ${session.maxHr} · Drift ${RideAnalytics.formatDrift(session.cardiacDriftPercent)}",
                                color = AerionColors.TextMuted,
                                fontSize = 13.sp,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                            ZoneDistributionBar(session.timeBelowSeconds, session.timeInTargetSeconds, session.timeAboveSeconds)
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

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AerionColors.Background)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("← Back to History", color = AerionColors.TargetGreen, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { onBack() })
        Text("Indoor Cycling", color = AerionColors.TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
        Text(RideAnalytics.formatDuration(session.durationSeconds), color = AerionColors.TextMuted, fontSize = 16.sp, style = TextStyle(fontFeatureSettings = "tnum"))

        Card(Modifier.fillMaxWidth().height(160.dp), shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)) {
            HrTraceChart(
                samples = session.samples.map { it.bpm },
                targetLow = session.targetLow,
                targetHigh = session.targetHigh,
                lineColor = AerionColors.TargetGreen,
                modifier = Modifier.fillMaxSize().padding(16.dp)
            )
        }

        ZoneDistributionBar(session.timeBelowSeconds, session.timeInTargetSeconds, session.timeAboveSeconds)

        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                StatLine("Avg / Min / Max HR", "${session.avgHr} / ${session.minHr} / ${session.maxHr} bpm")
                StatLine("In Target (${session.targetLow}–${session.targetHigh})", RideAnalytics.formatDuration(session.timeInTargetSeconds))
                StatLine("Cardiac Drift (est.)", RideAnalytics.formatDrift(session.cardiacDriftPercent))
                StatLine("HR Recovery 60s", session.hrr60s?.let { "−$it bpm" } ?: "--")
                StatLine("TRIMP Load (est.)", "%.1f".format(session.trimp))
            }
        }

        OutlinedTextField(
            value = rpeText,
            onValueChange = { rpeText = it.filter(Char::isDigit).take(2) },
            label = { Text("RPE (1–10)") },
            singleLine = true,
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
                onClick = { onSaveNotes(rpeText.toIntOrNull()?.coerceIn(1, 10), session.talkTest, notes.trim()) },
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
        OutlinedButton(onClick = onDelete, modifier = Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp)) {
            Text("Delete Session", color = AerionColors.AboveCoral)
        }
        Spacer(Modifier.height(8.dp))
    }
}

@Composable
private fun StatLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
        Text(label, color = AerionColors.TextMuted, fontSize = 13.sp)
        Text(value, color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, style = TextStyle(fontFeatureSettings = "tnum"))
    }
}
