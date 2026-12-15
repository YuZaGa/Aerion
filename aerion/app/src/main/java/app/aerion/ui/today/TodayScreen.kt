package app.aerion.ui.today

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.data.CyclingSession
import app.aerion.data.DailyCheckIn
import app.aerion.data.RideAnalytics
import app.aerion.ui.theme.AerionColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TodayScreen(
    sessions: List<CyclingSession>,
    weeklyGoalMinutes: Int = 150,
    todayCheckIn: DailyCheckIn?,
    onSaveCheckIn: (DailyCheckIn) -> Unit,
    onAddManualRide: (durationMin: Int, avgHr: Int, notes: String) -> Unit = { _, _, _ -> },
    onStartRide: () -> Unit
) {
    val weekAgo = System.currentTimeMillis() - 7L * 24 * 60 * 60 * 1000
    val weeklySessions = sessions.filter { it.startedAtMs >= weekAgo }
    val weeklyTargetMinutes = weeklySessions.sumOf { it.timeInTargetSeconds } / 60
    val weeklyTrimp = weeklySessions.sumOf { it.trimp.toDouble() }.toFloat()
    val latestSession = sessions.firstOrNull()
    val todayIso = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }

    var rested by remember(todayCheckIn) { mutableIntStateOf(todayCheckIn?.restedScore ?: 3) }
    var energy by remember(todayCheckIn) { mutableIntStateOf(todayCheckIn?.energyScore ?: 3) }
    var note by remember(todayCheckIn) { mutableStateOf(todayCheckIn?.fatigueNote ?: "") }
    var savedBanner by remember { mutableStateOf(false) }
    var showManualDialog by remember { mutableStateOf(false) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AerionColors.Background)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text(
            text = "Today",
            color = AerionColors.TextPrimary,
            fontSize = 32.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = SimpleDateFormat("EEEE, MMM d", Locale.getDefault()).format(Date()),
            color = AerionColors.TextMuted,
            fontSize = 14.sp
        )

        // Weekly Zone 2 progress card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("WEEKLY TARGET TIME", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                    Text("${weeklySessions.size} rides", color = AerionColors.TargetGreen, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    text = "$weeklyTargetMinutes / $weeklyGoalMinutes min",
                    color = AerionColors.TextPrimary,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
                LinearProgressIndicator(
                    progress = { (weeklyTargetMinutes.toFloat() / weeklyGoalMinutes).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                    color = AerionColors.TargetGreen,
                    trackColor = AerionColors.SurfaceElevated
                )
            }
        }

        // Underlying metrics grid (no opaque single score)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SummaryCard(
                label = "LOAD (EST.)",
                value = "%.0f".format(weeklyTrimp),
                sub = "7-day TRIMP",
                accent = AerionColors.LoadAmber,
                modifier = Modifier.weight(1f)
            )
            SummaryCard(
                label = "AVG HR (LAST)",
                value = latestSession?.avgHr?.let { "$it bpm" } ?: "--",
                sub = latestSession?.let { RideAnalytics.formatDuration(it.durationSeconds) } ?: "No rides yet",
                accent = AerionColors.BelowSky,
                modifier = Modifier.weight(1f)
            )
        }

        // Recent ride card
        Card(
            modifier = Modifier.fillMaxWidth().clickable { onStartRide() },
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("LATEST ACTIVITY", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                if (latestSession != null) {
                    Text("Indoor Cycling", color = AerionColors.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "${RideAnalytics.formatDuration(latestSession.durationSeconds)} · Avg ${latestSession.avgHr} bpm · In Target ${RideAnalytics.formatDuration(latestSession.timeInTargetSeconds)}",
                        color = AerionColors.TextMuted,
                        fontSize = 13.sp
                    )
                } else {
                    Text("No rides recorded yet", color = AerionColors.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.SemiBold)
                    Text("Tap here to start your first live Zone 2 session.", color = AerionColors.TargetGreen, fontSize = 13.sp)
                }
            }
        }

        // Subjective Daily Check-In (clearly non-medical)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("DAILY CHECK-IN · SUBJECTIVE", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                ScoreRow("Rested", rested) { rested = it; savedBanner = false }
                ScoreRow("Energy", energy) { energy = it; savedBanner = false }
                OutlinedTextField(
                    value = note,
                    onValueChange = { note = it; savedBanner = false },
                    label = { Text("Fatigue / soreness note") },
                    modifier = Modifier.fillMaxWidth(),
                    singleLine = true
                )
                Button(
                    onClick = {
                        onSaveCheckIn(DailyCheckIn(todayIso, rested, energy, note.trim()))
                        savedBanner = true
                    },
                    shape = RoundedCornerShape(20.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = AerionColors.SleepIndigo, contentColor = AerionColors.Background)
                ) {
                    Text(if (savedBanner) "Saved" else "Save Check-In", fontWeight = FontWeight.Bold)
                }
            }
        }

        OutlinedButton(
            onClick = { showManualDialog = true },
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp)
        ) {
            Text("+ Log Manual Workout", color = AerionColors.TargetGreen, fontWeight = FontWeight.SemiBold)
        }

        if (showManualDialog) {
            var durText by remember { mutableStateOf("30") }
            var hrText by remember { mutableStateOf("128") }
            var noteText by remember { mutableStateOf("") }
            AlertDialog(
                onDismissRequest = { showManualDialog = false },
                title = { Text("Log Manual Workout") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(value = durText, onValueChange = { durText = it.filter(Char::isDigit).take(3) }, label = { Text("Duration (min)") }, singleLine = true)
                        OutlinedTextField(value = hrText, onValueChange = { hrText = it.filter(Char::isDigit).take(3) }, label = { Text("Avg HR (bpm)") }, singleLine = true)
                        OutlinedTextField(value = noteText, onValueChange = { noteText = it }, label = { Text("Notes / resistance") }, singleLine = true)
                    }
                },
                confirmButton = {
                    TextButton(onClick = {
                        val d = durText.toIntOrNull()?.coerceIn(1, 300) ?: 30
                        val h = hrText.toIntOrNull()?.coerceIn(45, 220) ?: 125
                        onAddManualRide(d, h, noteText.trim())
                        showManualDialog = false
                    }) { Text("Save") }
                },
                dismissButton = {
                    TextButton(onClick = { showManualDialog = false }) { Text("Cancel") }
                }
            )
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun SummaryCard(
    label: String,
    value: String,
    sub: String,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(label, color = AerionColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
            Text(value, color = accent, fontSize = 24.sp, fontWeight = FontWeight.Bold, style = TextStyle(fontFeatureSettings = "tnum"))
            Text(sub, color = AerionColors.TextMuted, fontSize = 12.sp)
        }
    }
}

@Composable
private fun ScoreRow(label: String, value: Int, onSelect: (Int) -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (i in 1..5) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(10.dp))
                        .background(if (i == value) AerionColors.TargetGreen else AerionColors.SurfaceElevated)
                        .clickable { onSelect(i) }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = "$i",
                        color = if (i == value) AerionColors.Background else AerionColors.TextMuted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
