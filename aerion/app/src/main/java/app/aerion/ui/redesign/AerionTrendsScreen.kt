package app.aerion.ui.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.data.CyclingSession
import app.aerion.data.HealthDashboardState
import app.aerion.data.HealthFormat
import app.aerion.data.HealthInsights
import app.aerion.data.RideAnalytics
import app.aerion.ui.components.AerionScrollPage
import app.aerion.ui.theme.AerionColors
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

@Composable
fun AerionTrendsScreen(
    sessions: List<CyclingSession>,
    health: HealthDashboardState,
    coachEnabled: Boolean = false,
    insights: List<String> = emptyList(),
    onOpenCoach: () -> Unit = {}
) {
    val now = System.currentTimeMillis()
    val chronological = remember(sessions) { sessions.sortedBy { it.startedAtMs } }
    val dayFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    val shortDateFmt = remember { SimpleDateFormat("MMM d", Locale.getDefault()) }

    val recentDays = remember(health.recentDays) { health.recentDays.sortedBy { it.dateIso } }
    val rhrDays = remember(recentDays) { recentDays.mapNotNull { it.restingHr } }
    val last7Rhr = rhrDays.takeLast(7)
    val prior7Rhr = rhrDays.dropLast(7).takeLast(7)
    val weekRhrAvg = last7Rhr.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
    val priorRhrAvg = prior7Rhr.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
    val rhrSeries = remember(rhrDays) { rhrDays.takeLast(14).map { it.toFloat() } }

    val sleepNights = remember(health.recentSleep) {
        HealthInsights.dailySleepSummaries(health.recentSleep).sortedBy { it.dateIso }
    }
    val last7Sleep = sleepNights.takeLast(7)
    val sleepAvg = last7Sleep.map { it.totalMinutes }.takeIf { it.isNotEmpty() }?.average()?.roundToInt()

    val last7Stats = recentDays.takeLast(7)
    val spo2Avg = last7Stats.mapNotNull { it.spo2Avg }.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
    val stressAvg = last7Stats.mapNotNull { it.stressAvg }.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
    val spo2DaysWithData = last7Stats.count { it.spo2Avg != null }

    // Weekly volume (oldest to current week)
    val weekStarts = remember(now) {
        val current = RideAnalytics.startOfWeekMs(now)
        (3 downTo 0).map { current - it * 7L * 24 * 3600 * 1000 }
    }
    val weeklyMinutes = remember(sessions, weekStarts) {
        weekStarts.map { start ->
            sessions.filter { it.startedAtMs >= start && it.startedAtMs < start + 7L * 24 * 3600 * 1000 }
                .sumOf { it.durationSeconds } / 60
        }
    }
    val weekSessions = remember(sessions, weekStarts) {
        val cur = weekStarts.last()
        sessions.filter { it.startedAtMs >= cur }
    }
    val weekInTarget = weekSessions.sumOf { it.timeInTargetSeconds } / 60
    val last5AvgHr = remember(chronological) { chronological.takeLast(5).map { it.avgHr.toFloat() } }
    val last5Labels = remember(chronological) { chronological.takeLast(5).map { shortDateFmt.format(Date(it.startedAtMs)) } }

    // Consistency: last 28 days of activity (rides minutes or steps)
    val consistency = remember(sessions, recentDays, now) {
        val stepsByDate = recentDays.associate { it.dateIso to (it.steps ?: 0) }
        val minutesByDate = sessions.groupBy { dayFmt.format(Date(it.startedAtMs)) }
            .mapValues { (_, list) -> list.sumOf { it.durationSeconds } / 60 }
        (27 downTo 0).map { daysAgo ->
            val cal = Calendar.getInstance().apply { timeInMillis = now; add(Calendar.DAY_OF_YEAR, -daysAgo) }
            val iso = dayFmt.format(cal.time)
            val steps = stepsByDate[iso] ?: 0
            val rideMin = minutesByDate[iso] ?: 0
            if (steps > 0 || rideMin > 0) (steps / 800f + rideMin).coerceAtLeast(1f) else 0f
        }
    }
    val activeDays = consistency.count { it > 0f }

    var rideAIndex by remember(chronological.size) { mutableIntStateOf((chronological.size - 2).coerceAtLeast(0)) }
    var rideBIndex by remember(chronological.size) { mutableIntStateOf((chronological.size - 1).coerceAtLeast(0)) }
    val rideA = chronological.getOrNull(rideAIndex.coerceIn(0, (chronological.size - 1).coerceAtLeast(0)))
    val rideB = chronological.getOrNull(rideBIndex.coerceIn(0, (chronological.size - 1).coerceAtLeast(0)))

    AerionScrollPage(maxWidth = 1080.dp) {
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text("Trends", color = AerionColors.TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold, letterSpacing = (-0.5).sp)
            Text("How you're progressing over time", color = AerionColors.TextMuted, fontSize = 13.sp)
        }

        AerionSectionHeader(title = "Health trends", actionLabel = "Last 14 days")
        AerionCard(padding = PaddingValues(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column {
                    Text("Resting HR", color = AerionColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 4.dp)) {
                        Text(
                            text = weekRhrAvg?.toString() ?: "--",
                            color = AerionColors.Heart,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                            style = AerionTabular
                        )
                        Text(" bpm · 7-day avg", color = AerionColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(bottom = 4.dp))
                    }
                }
                if (weekRhrAvg != null && priorRhrAvg != null) {
                    val delta = weekRhrAvg - priorRhrAvg
                    AerionPill(
                        text = when {
                            delta <= -1 -> "−${-delta} bpm vs prior week"
                            delta >= 1 -> "+$delta bpm vs prior week"
                            else -> "Level with prior week"
                        },
                        color = if (delta <= 0) AerionColors.Brand else AerionColors.TextMuted,
                        background = if (delta <= 0) AerionColors.Brand.copy(alpha = 0.13f) else AerionColors.SurfaceRaised
                    )
                }
            }
            if (rhrSeries.size >= 2) {
                AerionLineChart(
                    values = rhrSeries,
                    color = AerionColors.Heart,
                    modifier = Modifier.padding(top = 8.dp),
                    height = 120.dp
                )
                Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Older", color = AerionColors.TextSubtle, fontSize = 10.sp)
                    Text(if (priorRhrAvg != null) "Prior 7-day avg $priorRhrAvg bpm" else "Daily resting HR", color = AerionColors.TextSubtle, fontSize = 10.sp)
                    Text("Today", color = AerionColors.TextSubtle, fontSize = 10.sp)
                }
            } else {
                Text("No resting HR history yet — sync your watch for a few days to see the trend.", color = AerionColors.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
            }
        }

        AerionCard(padding = PaddingValues(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column {
                    Text("Sleep", color = AerionColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 4.dp)) {
                        Text(
                            text = sleepAvg?.let { HealthFormat.formatMinutes(it) } ?: "--",
                            color = AerionColors.Sleep,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                            style = AerionTabular
                        )
                        Text(" 7-night avg", color = AerionColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(bottom = 4.dp))
                    }
                }
            }
            if (last7Sleep.isNotEmpty()) {
                AerionBarChart(
                    values = last7Sleep.map { it.totalMinutes.toFloat() },
                    color = AerionColors.Sleep,
                    modifier = Modifier.padding(top = 8.dp),
                    height = 120.dp
                )
                Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text(last7Sleep.first().dateIso.takeLast(5), color = AerionColors.TextSubtle, fontSize = 10.sp)
                    Text("Nights", color = AerionColors.TextSubtle, fontSize = 10.sp)
                    Text(last7Sleep.last().dateIso.takeLast(5), color = AerionColors.TextSubtle, fontSize = 10.sp)
                }
            } else {
                Text("No sleep data yet — sync your watch after waking.", color = AerionColors.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
            }
        }

        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            AerionCard(modifier = Modifier.weight(1f), padding = PaddingValues(14.dp), onClick = onOpenCoach) {
                Text("Blood oxygen", color = AerionColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 3.dp)) {
                    Text(spo2Avg?.toString() ?: "--", color = AerionColors.TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, style = AerionTabular)
                    Text(" % avg", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 3.dp))
                }
                Text(if (spo2Avg != null) "Spot checks · $spo2DaysWithData of 7 days" else "No spot checks yet", color = AerionColors.TextMuted, fontSize = 11.sp)
            }
            AerionCard(modifier = Modifier.weight(1f), padding = PaddingValues(14.dp)) {
                Text("Stress", color = AerionColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 3.dp)) {
                    Text(stressAvg?.toString() ?: "--", color = AerionColors.TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold, style = AerionTabular)
                    Text(" / 100 avg", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 3.dp))
                }
                Text(if (stressAvg != null) HealthFormat.stressLabel(stressAvg) + " · device estimate" else "No stress data yet", color = AerionColors.TextMuted, fontSize = 11.sp)
            }
        }

        AerionSectionHeader(title = "Cycling trends", actionLabel = "4 weeks")
        AerionCard(padding = PaddingValues(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column {
                    Text("Cycling volume", color = AerionColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 4.dp)) {
                        Text(
                            text = formatMinutesTotal(weeklyMinutes.lastOrNull() ?: 0),
                            color = AerionColors.Brand,
                            fontSize = 28.sp,
                            fontWeight = FontWeight.Bold,
                            style = AerionTabular
                        )
                        Text(" this week · ${weekSessions.size} ${if (weekSessions.size == 1) "ride" else "rides"}", color = AerionColors.TextMuted, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
                    }
                }
            }
            Text("$weekInTarget min in target this week", color = AerionColors.TextMuted, fontSize = 12.sp, modifier = Modifier.padding(top = 2.dp))
            AerionBarChart(
                values = weeklyMinutes.map { it.toFloat() },
                color = AerionColors.Brand,
                modifier = Modifier.padding(top = 8.dp),
                height = 110.dp
            )
            Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("3 weeks ago", color = AerionColors.TextSubtle, fontSize = 10.sp)
                Text("This week", color = AerionColors.TextSubtle, fontSize = 10.sp)
            }
        }

        AerionCard(padding = PaddingValues(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column {
                    Text("Avg HR across rides", color = AerionColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    val avg = last5AvgHr.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
                    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 4.dp)) {
                        Text(avg?.toString() ?: "--", color = AerionColors.TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold, style = AerionTabular)
                        Text(" bpm · last 5 rides", color = AerionColors.TextMuted, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
                    }
                }
            }
            if (last5AvgHr.isNotEmpty()) {
                AerionBarChart(
                    values = last5AvgHr,
                    color = AerionColors.Spo2,
                    modifier = Modifier.padding(top = 8.dp),
                    height = 110.dp
                )
                if (last5Labels.size >= 2) {
                    Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                        last5Labels.forEach { label ->
                            Text(label, color = AerionColors.TextSubtle, fontSize = 10.sp, style = AerionTabular)
                        }
                    }
                }
            } else {
                Text("No rides yet — your ride averages will appear here.", color = AerionColors.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 8.dp))
            }
        }

        AerionCard(padding = PaddingValues(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Top) {
                Column {
                    Text("Consistency", color = AerionColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 4.dp)) {
                        Text(activeDays.toString(), color = AerionColors.TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold, style = AerionTabular)
                        Text(" active days · last 28", color = AerionColors.TextMuted, fontSize = 12.sp, modifier = Modifier.padding(bottom = 4.dp))
                    }
                }
            }
            AerionDotGrid(values = consistency, modifier = Modifier.padding(top = 12.dp), columns = 7)
            Text("Any active minutes — steps or rides", color = AerionColors.TextMuted, fontSize = 11.sp, modifier = Modifier.padding(top = 8.dp))
        }

        AerionSectionHeader(title = "Ride comparison", actionLabel = "Trends only")
        if (rideA != null && rideB != null) {
            AerionCard(padding = PaddingValues(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    ComparisonSelector(
                        label = "Ride A",
                        session = rideA,
                        modifier = Modifier.weight(1f),
                        onClick = { rideAIndex = (rideAIndex + 1) % chronological.size }
                    )
                    Text("→", color = AerionColors.TextSubtle, fontSize = 16.sp)
                    ComparisonSelector(
                        label = "Ride B",
                        session = rideB,
                        modifier = Modifier.weight(1f),
                        onClick = { rideBIndex = (rideBIndex + 1) % chronological.size }
                    )
                }
                Column(modifier = Modifier.padding(top = 10.dp)) {
                    ComparisonHeaderRow()
                    ComparisonRow("Duration", RideAnalytics.formatDuration(rideA.durationSeconds), RideAnalytics.formatDuration(rideB.durationSeconds))
                    ComparisonRow("Avg HR", "${rideA.avgHr} bpm", "${rideB.avgHr} bpm")
                    ComparisonRow("Max HR", "${rideA.maxHr} bpm", "${rideB.maxHr} bpm")
                    ComparisonRow("Time in target", RideAnalytics.formatDuration(rideA.timeInTargetSeconds), RideAnalytics.formatDuration(rideB.timeInTargetSeconds))
                    ComparisonRow("Resistance", rideA.resistanceLabel ?: "—", rideB.resistanceLabel ?: "—")
                    ComparisonRow("Estimated load", "%.0f".format(rideA.trimp), "%.0f".format(rideB.trimp))
                }
                val comparable = abs(rideA.durationSeconds - rideB.durationSeconds) <= 180 &&
                    rideA.resistanceLabel == rideB.resistanceLabel &&
                    abs(rideA.timeInTargetSeconds - rideB.timeInTargetSeconds) <= 180
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 10.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(AerionColors.Stress.copy(alpha = 0.09f))
                        .border(1.dp, AerionColors.Stress.copy(alpha = 0.22f), RoundedCornerShape(14.dp))
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.spacedBy(7.dp)
                ) {
                    Text("ⓘ", color = AerionColors.Stress, fontSize = 12.sp)
                    Text(
                        text = if (!comparable) {
                            "Duration, workload or resistance differs between these rides. A lower HR alone does not prove improved fitness."
                        } else {
                            "Workload is similar, but a single pair of rides is still context — not proof of a fitness change."
                        },
                        color = Color(0xFFEBD6A2),
                        fontSize = 11.5.sp,
                        lineHeight = 16.sp
                    )
                }
            }
        } else {
            AerionCard {
                Text("Ride comparison", color = AerionColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text("Record at least two rides to compare them side by side.", color = AerionColors.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }

        if (coachEnabled) {
            AerionCard(
                onClick = onOpenCoach,
                borderColor = AerionColors.Brand.copy(alpha = 0.22f)
            ) {
                Text("Coach insight", color = AerionColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text("Association, not causation", color = AerionColors.TextMuted, fontSize = 11.sp)
                val line = insights.firstOrNull() ?: "Training volume and resting HR are shown together above. They describe patterns in your data, not proof of cause."
                Text(line, color = AerionColors.TextPrimary, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 8.dp))
                Text("Ask Coach →", color = AerionColors.Brand, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
            }
        }
    }
}

@Composable
private fun ComparisonSelector(
    label: String,
    session: CyclingSession,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(AerionColors.SurfaceRaised)
            .border(1.dp, AerionColors.Border, RoundedCornerShape(16.dp))
            .clickable { onClick() }
            .padding(horizontal = 11.dp, vertical = 10.dp)
    ) {
        Text(label, color = AerionColors.TextMuted, fontSize = 10.5.sp, fontWeight = FontWeight.Bold)
        Text(
            text = SimpleDateFormat("EEE, MMM d", Locale.getDefault()).format(Date(session.startedAtMs)),
            color = AerionColors.TextPrimary,
            fontSize = 13.5.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(top = 2.dp)
        )
        Text(
            text = "${session.resistanceLabel ?: "Indoor"} · ${RideAnalytics.formatDuration(session.durationSeconds)}",
            color = AerionColors.TextMuted,
            fontSize = 11.sp,
            modifier = Modifier.padding(top = 1.dp)
        )
    }
}

@Composable
private fun ComparisonHeaderRow() {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text("Metric", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1.15f))
        Text("Ride A", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
        Text("Ride B", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
    }
}

@Composable
private fun ComparisonRow(label: String, a: String, b: String) {
    Column {
        AerionDivider()
        Row(
            modifier = Modifier.fillMaxWidth().padding(vertical = 9.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(label, color = AerionColors.TextMuted, fontSize = 12.5.sp, modifier = Modifier.weight(1.15f))
            Text(a, color = AerionColors.TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, style = AerionTabular, modifier = Modifier.weight(1f))
            Text(b, color = AerionColors.TextPrimary, fontSize = 12.5.sp, fontWeight = FontWeight.SemiBold, style = AerionTabular, modifier = Modifier.weight(1f))
        }
    }
}

private fun formatMinutesTotal(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return if (h > 0) "${h}h ${m.toString().padStart(2, '0')}m" else "${m}m"
}
