package app.aerion.ui.trends

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.data.CyclingSession
import app.aerion.data.RideAnalytics
import app.aerion.ui.theme.AerionColors
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun TrendsScreen(sessions: List<CyclingSession>) {
    val chronological = sessions.sortedBy { it.startedAtMs }
    val avgHrs = chronological.map { it.avgHr }
    val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val minutesByDay = sessions.groupBy { dayFmt.format(Date(it.startedAtMs)) }
        .mapValues { (_, list) -> list.sumOf { it.durationSeconds } / 60 }

    val last28Days = (27 downTo 0).map { daysAgo ->
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -daysAgo)
        val key = dayFmt.format(cal.time)
        minutesByDay[key] ?: 0
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AerionColors.Background)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Trends", color = AerionColors.TextPrimary, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Text("Progression across your saved sessions", color = AerionColors.TextMuted, fontSize = 14.sp)

        // Average HR across rides bar chart
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text("AVG HR ACROSS RIDES", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                if (avgHrs.isEmpty()) {
                    Text("Complete a ride to see progression trends.", color = AerionColors.TextMuted, fontSize = 13.sp)
                } else {
                    Canvas(modifier = Modifier.fillMaxWidth().height(120.dp)) {
                        val maxHr = (avgHrs.maxOrNull() ?: 160).coerceAtLeast(100).toFloat()
                        val minHr = ((avgHrs.minOrNull() ?: 90) - 10).coerceAtLeast(40).toFloat()
                        val range = (maxHr - minHr).coerceAtLeast(10f)
                        val barWidth = (size.width / avgHrs.size) * 0.6f
                        val gap = size.width / avgHrs.size
                        avgHrs.forEachIndexed { idx, hr ->
                            val frac = ((hr - minHr) / range).coerceIn(0.1f, 1f)
                            val h = size.height * frac
                            drawRect(
                                color = AerionColors.TargetGreen,
                                topLeft = Offset(idx * gap + (gap - barWidth) / 2f, size.height - h),
                                size = Size(barWidth, h)
                            )
                        }
                    }
                    Text(
                        text = "Latest avg: ${avgHrs.last()} bpm · All-time avg: ${avgHrs.average().toInt()} bpm",
                        color = AerionColors.TextMuted,
                        fontSize = 12.sp,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
            }
        }

        // 28-day consistency heatmap
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("28-DAY CONSISTENCY", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    last28Days.chunked(7).forEach { week ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            week.forEach { mins ->
                                val cellColor = when {
                                    mins == 0 -> AerionColors.SurfaceElevated
                                    mins < 20 -> AerionColors.TargetGreen.copy(alpha = 0.35f)
                                    mins < 40 -> AerionColors.TargetGreen.copy(alpha = 0.65f)
                                    else -> AerionColors.TargetGreen
                                }
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .aspectRatio(1f)
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(cellColor)
                                )
                            }
                        }
                    }
                }
                Text("Darker green = more cycling minutes that day.", color = AerionColors.TextMuted, fontSize = 11.sp)
            }
        }

        // Ride A vs Ride B comparison with selectable ride cycling
        if (sessions.size >= 2) {
            var idxA by remember(sessions.size) { mutableIntStateOf(1.coerceAtMost(sessions.lastIndex)) }
            var idxB by remember(sessions.size) { mutableIntStateOf(0) }
            val rideA = sessions[idxA.coerceIn(0, sessions.lastIndex)]
            val rideB = sessions[idxB.coerceIn(0, sessions.lastIndex)]
            val dateFmt = remember { SimpleDateFormat("MMM d", Locale.getDefault()) }

            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("COMPARE RIDES (TAP TO CYCLE)", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text("Metric", color = AerionColors.TextMuted, fontSize = 12.sp, modifier = Modifier.weight(1f))
                        Text(
                            text = "A: ${dateFmt.format(Date(rideA.startedAtMs))} ↻",
                            color = AerionColors.BelowSky,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f).clickable { idxA = (idxA + 1) % sessions.size }
                        )
                        Text(
                            text = "B: ${dateFmt.format(Date(rideB.startedAtMs))} ↻",
                            color = AerionColors.TargetGreen,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f).clickable { idxB = (idxB + 1) % sessions.size }
                        )
                    }
                    CompareRow("Duration", RideAnalytics.formatDuration(rideA.durationSeconds), RideAnalytics.formatDuration(rideB.durationSeconds))
                    CompareRow("Avg HR", "${rideA.avgHr} bpm", "${rideB.avgHr} bpm")
                    CompareRow("In Target", RideAnalytics.formatDuration(rideA.timeInTargetSeconds), RideAnalytics.formatDuration(rideB.timeInTargetSeconds))
                    CompareRow("Drift*", RideAnalytics.formatDrift(rideA.cardiacDriftPercent), RideAnalytics.formatDrift(rideB.cardiacDriftPercent))
                    CompareRow("HRR 60s", rideA.hrr60s?.let { "−$it bpm" } ?: "--", rideB.hrr60s?.let { "−$it bpm" } ?: "--")
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))
    }
}

@Composable
private fun CompareRow(label: String, a: String, b: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = AerionColors.TextMuted, fontSize = 13.sp, modifier = Modifier.weight(1f))
        Text(a, color = AerionColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        Text(b, color = AerionColors.TargetGreen, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
    }
}
