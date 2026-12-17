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
import app.aerion.data.HealthDashboardState
import app.aerion.data.HealthFormat
import app.aerion.data.RideAnalytics
import app.aerion.ui.components.AerionScrollPage
import app.aerion.ui.theme.AerionColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun TodayScreen(
    sessions: List<CyclingSession>,
    weeklyGoalMinutes: Int = 150,
    health: HealthDashboardState? = null,
    todayCheckIn: DailyCheckIn?,
    onSaveCheckIn: (DailyCheckIn) -> Unit,
    onAddManualRide: (durationMin: Int, avgHr: Int, notes: String) -> Unit = { _, _, _ -> },
    onStartRide: () -> Unit,
    onOpenHealth: () -> Unit = {}
) {
    val weekStart = RideAnalytics.startOfWeekMs(System.currentTimeMillis())
    val weeklySessions = sessions.filter { it.startedAtMs >= weekStart }
    val weeklyRideMinutes = weeklySessions.sumOf { it.durationSeconds } / 60
    val weeklyInTargetMinutes = weeklySessions.sumOf { it.timeInTargetSeconds } / 60
    val safeWeeklyGoal = weeklyGoalMinutes.coerceAtLeast(1)
    val weeklyTrimp = weeklySessions.sumOf { it.trimp.toDouble() }.toFloat()
    val latestSession = sessions.firstOrNull()
    val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())

    var rested by remember(todayCheckIn) { mutableIntStateOf(todayCheckIn?.restedScore ?: 3) }
    var energy by remember(todayCheckIn) { mutableIntStateOf(todayCheckIn?.energyScore ?: 3) }
    var note by remember(todayCheckIn) { mutableStateOf(todayCheckIn?.fatigueNote ?: "") }
    var savedBanner by remember { mutableStateOf(false) }
    var showManualDialog by remember { mutableStateOf(false) }

    AerionScrollPage {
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

        // Weekly target progress card
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("WEEKLY TARGET TIME", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                    Text("${weeklySessions.size} ${if (weeklySessions.size == 1) "ride" else "rides"}", color = AerionColors.TargetGreen, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                Text(
                    text = "$weeklyRideMinutes / $safeWeeklyGoal min",
                    color = AerionColors.TextPrimary,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
                LinearProgressIndicator(
                    progress = { (weeklyRideMinutes.toFloat() / safeWeeklyGoal).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth().height(8.dp).clip(RoundedCornerShape(4.dp)),
                    color = AerionColors.TargetGreen,
                    trackColor = AerionColors.SurfaceElevated
                )
                Text(
                    text = "Total ride time this week · $weeklyInTargetMinutes min in target zone",
                    color = AerionColors.TextMuted,
                    fontSize = 12.sp
                )
            }
        }

        // Watch health summary (from synced ACTIVITY_DAILY / sleep / manual samples)
        Card(
            modifier = Modifier.fillMaxWidth().clickable { onOpenHealth() },
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("HEALTH TODAY · MEASURED", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                    Text("Open Health ›", color = AerionColors.TargetGreen, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                }
                val h = health
                if (h == null || (h.today == null && h.lastSleep == null)) {
                    Text(
                        "Sync your watch on the Health tab to pull sleep, resting HR, stress, SpO2, steps and calories.",
                        color = AerionColors.TextMuted,
                        fontSize = 13.sp
                    )
                } else {
                    val todayHealth = h.today
                    val sleep = h.lastSleep
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        HealthMiniMetric(
                            label = "SLEEP",
                            value = HealthFormat.formatMinutes(sleep?.totalMinutes),
                            sub = sleep?.let {
                                "In bed ${HealthFormat.formatMinutesOrZero(it.inBedMinutes)} · ${HealthFormat.formatMinutesOrZero(it.awakeMinutes)} awake"
                            } ?: "No sleep data",
                            accent = AerionColors.SleepIndigo,
                            modifier = Modifier.weight(1f)
                        )
                        HealthMiniMetric(
                            label = "RESTING HR",
                            value = todayHealth?.restingHr?.let { "$it bpm" } ?: "--",
                            sub = todayHealth?.avgHr?.let { "avg $it bpm" } ?: "No HR data",
                            accent = AerionColors.TargetGreen,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        HealthMiniMetric(
                            label = "STRESS",
                            value = todayHealth?.stressAvg?.let { "$it /100" } ?: "--",
                            sub = todayHealth?.stressAvg?.let { HealthFormat.stressLabel(it) } ?: "No stress data",
                            accent = AerionColors.LoadAmber,
                            modifier = Modifier.weight(1f)
                        )
                        HealthMiniMetric(
                            label = "CALORIES BURNT",
                            value = todayHealth?.activeCalories?.let { "$it kcal" } ?: "--",
                            sub = todayHealth?.steps?.let { "$it steps" } ?: "No activity data",
                            accent = AerionColors.AboveCoral,
                            modifier = Modifier.weight(1f)
                        )
                    }
                    val extras = buildList {
                        todayHealth?.spo2Avg?.let { add("SpO2 $it%") }
                        todayHealth?.distanceMeters?.let { add("Distance ${HealthFormat.formatDistance(it)}") }
                        todayHealth?.totalCalories?.let { add("Total $it kcal") }
                    }
                    if (extras.isNotEmpty()) {
                        Text(
                            text = extras.joinToString(" · "),
                            color = AerionColors.TextMuted,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }

        // Underlying metrics grid (no opaque single score)
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            SummaryCard(
                label = "LOAD (EST.)",
                value = "%.0f".format(weeklyTrimp),
                sub = "This week's TRIMP",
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
                    Text("Tap to open the Ride cockpit and start a live session.", color = AerionColors.TargetGreen, fontSize = 13.sp)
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
            val durValue = durText.toIntOrNull()
            val hrValue = hrText.toIntOrNull()
            val validManual = durValue != null && durValue in 1..300 &&
                hrValue != null && hrValue in 45..220
            AlertDialog(
                onDismissRequest = { showManualDialog = false },
                title = { Text("Log Manual Workout") },
                text = {
                    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        OutlinedTextField(
                            value = durText,
                            onValueChange = { durText = it.filter(Char::isDigit).take(3) },
                            label = { Text("Duration (min)") },
                            singleLine = true,
                            isError = durText.isNotEmpty() && (durValue == null || durValue !in 1..300),
                            supportingText = if (durText.isNotEmpty() && (durValue == null || durValue !in 1..300)) {
                                { Text("Use 1–300 minutes", fontSize = 11.sp) }
                            } else null
                        )
                        OutlinedTextField(
                            value = hrText,
                            onValueChange = { hrText = it.filter(Char::isDigit).take(3) },
                            label = { Text("Avg HR (bpm)") },
                            singleLine = true,
                            isError = hrText.isNotEmpty() && (hrValue == null || hrValue !in 45..220),
                            supportingText = if (hrText.isNotEmpty() && (hrValue == null || hrValue !in 45..220)) {
                                { Text("Use 45–220 bpm", fontSize = 11.sp) }
                            } else null
                        )
                        OutlinedTextField(value = noteText, onValueChange = { noteText = it }, label = { Text("Notes / resistance") }, singleLine = true)
                    }
                },
                confirmButton = {
                    TextButton(
                        enabled = validManual,
                        onClick = {
                            if (durValue != null && hrValue != null) {
                                onAddManualRide(durValue, hrValue, noteText.trim())
                                showManualDialog = false
                            }
                        }
                    ) { Text("Save") }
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
private fun HealthMiniMetric(
    label: String,
    value: String,
    sub: String,
    accent: androidx.compose.ui.graphics.Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(AerionColors.SurfaceElevated)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(label, color = AerionColors.TextMuted, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.7.sp)
        Text(value, color = accent, fontSize = 18.sp, fontWeight = FontWeight.Bold, style = TextStyle(fontFeatureSettings = "tnum"))
        Text(sub, color = AerionColors.TextMuted, fontSize = 11.sp)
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
