package app.aerion.ui.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.aerion.data.CyclingSession
import app.aerion.data.HealthDashboardState
import app.aerion.data.HealthFormat
import app.aerion.data.RideAnalytics
import app.aerion.ui.theme.AerionColors
import java.util.Locale

@Composable
fun AerionCoachSheet(
    sessions: List<CyclingSession>,
    health: HealthDashboardState,
    weeklyGoalMinutes: Int,
    insights: List<String>,
    onDismiss: () -> Unit,
    onOpenRide: () -> Unit,
    onOpenHealth: () -> Unit,
    onOpenTrends: () -> Unit
) {
    var prompt by remember { mutableStateOf("week") }
    val weekStart = remember { RideAnalytics.startOfWeekMs(System.currentTimeMillis()) }
    val weekly = remember(sessions, weekStart) { sessions.filter { it.startedAtMs >= weekStart } }
    val weeklyMin = weekly.sumOf { it.durationSeconds } / 60
    val inTarget = weekly.sumOf { it.timeInTargetSeconds } / 60
    val today = health.today
    val sleep = health.lastSleep
    val recentDays = remember(health.recentDays) {
        health.recentDays.filter { it.restingHr != null }.sortedByDescending { it.dateIso }
    }
    val weekRhr = recentDays.take(7).mapNotNull { it.restingHr }.takeIf { it.isNotEmpty() }?.average()?.let { Math.round(it).toInt() }
    val priorRhr = recentDays.drop(7).take(7).mapNotNull { it.restingHr }.takeIf { it.isNotEmpty() }?.average()?.let { Math.round(it).toInt() }
    val ordered = remember(sessions) { sessions.sortedByDescending { it.startedAtMs } }

    val title = when (prompt) {
        "rhr" -> "Resting HR"
        "sleep" -> "Sleep"
        "compare" -> "Last two rides"
        else -> "This week"
    }
    val body = when (prompt) {
        "rhr" -> buildString {
            if (weekRhr != null) {
                append("Resting HR averaged $weekRhr bpm over the last 7 days")
                if (priorRhr != null) {
                    val delta = weekRhr - priorRhr
                    append(", " + (if (delta == 0) "unchanged from" else "${if (delta > 0) "+" else ""}$delta bpm vs") + " the prior week ($priorRhr bpm)")
                }
                append(".")
            } else append("No resting HR readings yet — sync your watch to see the trend.")
        }
        "sleep" -> buildString {
            if (sleep != null) {
                append("Last sleep was ${HealthFormat.formatMinutes(sleep.totalMinutes)}")
                sleep.efficiencyPercent?.let { append(" with $it% efficiency") }
                append(".")
                if (sleep.totalMinutes < 360) append(" That is a short night; an earlier bedtime is the simplest place to start.")
            } else append("No sleep data yet — sync your watch after waking.")
        }
        "compare" -> {
            val b = ordered.getOrNull(0)
            val a = ordered.getOrNull(1)
            if (a != null && b != null) {
                buildString {
                    append("Your last two rides were ${RideAnalytics.formatDuration(a.durationSeconds)} (Avg HR ${a.avgHr}) and ${RideAnalytics.formatDuration(b.durationSeconds)} (Avg HR ${b.avgHr}).")
                    val durDiff = b.durationSeconds - a.durationSeconds
                    if (kotlin.math.abs(durDiff) > 120) {
                        append(" The ${if (durDiff > 0) "longer" else "shorter"} duration and workload mean HR alone is not a like-for-like fitness comparison.")
                    } else {
                        append(" Workload is similar; still treat a single pair of rides as context, not proof.")
                    }
                }
            } else "Record at least two rides to compare them."
        }
        else -> buildString {
            append("You rode ${weekly.size} ${if (weekly.size == 1) "time" else "times"} for ${weeklyMin / 60}h ${(weeklyMin % 60).toString().padStart(2, '0')}m this week")
            val safeGoal = weeklyGoalMinutes.coerceAtLeast(1)
            if (weeklyMin < safeGoal) append(", ${safeGoal - weeklyMin} min from your $safeGoal-min goal.") else append(" — your $safeGoal-min goal is covered.")
            weekRhr?.let { rhr ->
                append(" Resting HR averaged $rhr bpm")
                if (priorRhr != null) {
                    val d = rhr - priorRhr
                    append(if (d <= -1) ", ${-d} bpm below the prior week." else if (d >= 1) ", $d bpm above the prior week." else ", level with the prior week.")
                } else append(".")
            }
            sleep?.let { append(" Last sleep ${HealthFormat.formatMinutes(it.totalMinutes)}.") }
        }
    }

    val chips = when (prompt) {
        "rhr" -> listOf(weekRhr?.let { "7-day $it bpm" }, priorRhr?.let { "Prior $it bpm" }).filterNotNull()
        "sleep" -> listOfNotNull(sleep?.let { HealthFormat.formatMinutes(it.totalMinutes) }, sleep?.efficiencyPercent?.let { "$it% efficiency" })
        "compare" -> ordered.take(2).map { "${RideAnalytics.formatDuration(it.durationSeconds)} · ${it.avgHr} bpm" }
        else -> listOf("${weekly.size} rides", "${weeklyMin} min", "$inTarget min in target")
    }

    Dialog(onDismissRequest = onDismiss, properties = DialogProperties(usePlatformDefaultWidth = false)) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xAA02060A))
                .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) { onDismiss() },
            contentAlignment = Alignment.BottomCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    .background(AerionColors.Surface)
                    .border(1.dp, AerionColors.Border, RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    .clickable(interactionSource = remember { MutableInteractionSource() }, indication = null) {}
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Box(
                    Modifier
                        .align(Alignment.CenterHorizontally)
                        .widthIn(min = 38.dp, max = 38.dp)
                        .padding(vertical = 2.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xFF2A3B48))
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column {
                        Text("Home · Today", color = AerionColors.TextMuted, fontSize = 12.sp)
                        Text("Aerion Coach", color = AerionColors.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
                    }
                    AerionPill(text = "Close", color = AerionColors.TextMuted, modifier = Modifier.clickable { onDismiss() })
                }
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 12.dp)
                        .horizontalScroll(rememberScrollState()),
                    horizontalArrangement = Arrangement.spacedBy(6.dp)
                ) {
                    listOf("week" to "Summarize my week", "rhr" to "Resting HR trend", "sleep" to "Sleep", "compare" to "Compare last 2 rides")
                        .forEach { (key, label) ->
                            val active = prompt == key
                            AerionPill(
                                text = label,
                                color = if (active) AerionColors.Brand else AerionColors.TextMuted,
                                background = if (active) AerionColors.Brand.copy(alpha = 0.13f) else AerionColors.Surface,
                                modifier = Modifier.clickable { prompt = key }
                            )
                        }
                }
                AerionCard(
                    modifier = Modifier.padding(top = 12.dp),
                    containerColor = AerionColors.Surface,
                    padding = PaddingValues(14.dp)
                ) {
                    Text(title, color = AerionColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = body,
                        color = AerionColors.TextPrimary,
                        fontSize = 14.sp,
                        lineHeight = 20.sp,
                        modifier = Modifier.padding(top = 6.dp)
                    )
                    if (chips.isNotEmpty()) {
                        Row(
                            modifier = Modifier.padding(top = 10.dp),
                            horizontalArrangement = Arrangement.spacedBy(6.dp)
                        ) {
                            chips.forEach { chip ->
                                AerionPill(text = chip, color = AerionColors.TextPrimary, background = AerionColors.SurfaceRaised)
                            }
                        }
                    }
                    val extraInsights = remember(insights) {
                        insights.filterNot { it.equals(body, ignoreCase = false) }.take(2)
                    }
                    if (prompt == "week" && extraInsights.isNotEmpty()) {
                        extraInsights.forEach { line ->
                            Text(
                                text = "• $line",
                                color = AerionColors.TextMuted,
                                fontSize = 12.sp,
                                lineHeight = 17.sp,
                                modifier = Modifier.padding(top = 6.dp)
                            )
                        }
                    }
                    Row(
                        modifier = Modifier.padding(top = 10.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Text("View in Ride →", color = AerionColors.Brand, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { onOpenRide() })
                        Text("Health →", color = AerionColors.Brand, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { onOpenHealth() })
                        Text("Trends →", color = AerionColors.Brand, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.clickable { onOpenTrends() })
                    }
                }
                Text(
                    text = "On-device · No cloud · Nothing leaves this device",
                    color = AerionColors.TextSubtle,
                    fontSize = 11.sp,
                    modifier = Modifier.align(Alignment.CenterHorizontally).padding(vertical = 12.dp)
                )
            }
        }
    }
}
