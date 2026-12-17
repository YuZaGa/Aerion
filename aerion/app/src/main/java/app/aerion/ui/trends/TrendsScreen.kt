package app.aerion.ui.trends

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.data.BikeTelemetryEstimator
import app.aerion.data.CyclingSession
import app.aerion.data.HealthDashboardState
import app.aerion.data.HealthFormat
import app.aerion.data.HealthInsights
import app.aerion.data.RideAnalytics
import app.aerion.ui.components.AerionScrollPage
import app.aerion.ui.health.DayBar
import app.aerion.ui.health.DayBarChart
import app.aerion.ui.health.SleepStackedBars
import app.aerion.ui.theme.AerionColors
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@Composable
fun TrendsScreen(
    sessions: List<CyclingSession>,
    health: HealthDashboardState = HealthDashboardState()
) {
    val chronological = sessions.sortedBy { it.startedAtMs }
    val avgHrs = chronological.map { it.avgHr }
    val dayFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val shortDateFmt = remember { SimpleDateFormat("MMM d", Locale.getDefault()) }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val minutesByDay = sessions.groupBy { dayFmt.format(Date(it.startedAtMs)) }
        .mapValues { (_, list) -> list.sumOf { it.durationSeconds } / 60 }

    val dayInfo = (27 downTo 0).map { daysAgo ->
        val cal = Calendar.getInstance()
        cal.add(Calendar.DAY_OF_YEAR, -daysAgo)
        val date = cal.time
        val key = dayFmt.format(date)
        Triple(key, minutesByDay[key] ?: 0, date)
    }
    val last28Days = dayInfo.map { it.second }
    val dayDates = dayInfo.map { it.third }
    val windowStart = dayDates.firstOrNull() ?: Date()
    // A 28-day window is exactly four weeks, so each column has a fixed weekday.
    val columnLabels = remember(dayFmt.format(windowStart)) {
        val start = Calendar.getInstance().apply { time = windowStart }
        val fmt = SimpleDateFormat("EEEEE", Locale.getDefault())
        (0..6).map { offset ->
            val cal = start.clone() as Calendar
            cal.add(Calendar.DAY_OF_YEAR, offset)
            fmt.format(cal.time).take(2)
        }
    }
    var selectedDayIndex by remember { mutableStateOf<Int?>(null) }

    val currentWeekStart = RideAnalytics.startOfWeekMs(System.currentTimeMillis())
    val weeklyBuckets = (3 downTo 0).map { weeksAgo ->
        val cal = Calendar.getInstance().apply {
            timeInMillis = currentWeekStart
            add(Calendar.DAY_OF_YEAR, -7 * weeksAgo)
        }
        val start = cal.timeInMillis
        val end = start + 7L * 24 * 60 * 60 * 1000
        val weekSessions = sessions.filter { it.startedAtMs in start until end }
        val totalSec = weekSessions.sumOf { it.durationSeconds }
        val below = weekSessions.sumOf { it.timeBelowSeconds }
        val target = weekSessions.sumOf { it.timeInTargetSeconds }
        val above = weekSessions.sumOf { it.timeAboveSeconds }
        WeeklyVolume(
            label = if (weeksAgo == 0) "THIS WK" else shortDateFmt.format(Date(start)).uppercase(Locale.getDefault()),
            totalSec = totalSec,
            belowSec = below,
            targetSec = target,
            aboveSec = above,
            untrackedSec = (totalSec - below - target - above).coerceAtLeast(0)
        )
    }
    val maxWeekSec = weeklyBuckets.maxOfOrNull { it.totalSec }?.coerceAtLeast(1) ?: 1

    AerionScrollPage {
        Text("Trends", color = AerionColors.TextPrimary, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Text("Progression across your saved sessions", color = AerionColors.TextMuted, fontSize = 14.sp)

        // Average HR across rides: labelled bars instead of an anonymous sparkline.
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
                    val minHr = ((avgHrs.minOrNull() ?: 90) - 10).coerceAtLeast(40)
                    val maxHr = (avgHrs.maxOrNull() ?: 160).coerceAtLeast(minHr + 10)
                    val range = (maxHr - minHr).coerceAtLeast(10).toFloat()
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .horizontalScroll(rememberScrollState()),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.Bottom
                    ) {
                        chronological.forEach { session ->
                            val frac = ((session.avgHr - minHr) / range).coerceIn(0.08f, 1f)
                            Column(
                                modifier = Modifier.width(50.dp),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text(
                                    text = "${session.avgHr}",
                                    color = AerionColors.TextPrimary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    style = TextStyle(fontFeatureSettings = "tnum")
                                )
                                Spacer(Modifier.height(4.dp))
                                Box(
                                    modifier = Modifier
                                        .height(100.dp)
                                        .fillMaxWidth(),
                                    contentAlignment = Alignment.BottomCenter
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .fillMaxWidth(0.56f)
                                            .fillMaxHeight(frac)
                                            .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp))
                                            .background(AerionColors.TargetGreen)
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                Text(
                                    text = shortDateFmt.format(Date(session.startedAtMs)),
                                    color = AerionColors.TextMuted,
                                    fontSize = 9.sp,
                                    maxLines = 1
                                )
                                Text(
                                    text = timeFmt.format(Date(session.startedAtMs)),
                                    color = AerionColors.TextMuted.copy(alpha = 0.75f),
                                    fontSize = 8.sp,
                                    maxLines = 1
                                )
                            }
                        }
                    }
                    Text(
                        text = "Latest avg: ${avgHrs.last()} bpm · All-time avg: ${avgHrs.average().toInt()} bpm · bpm labels above each ride",
                        color = AerionColors.TextMuted,
                        fontSize = 12.sp,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
            }
        }

        // Weekly volume (last 4 weeks) with tracked zone composition.
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("WEEKLY VOLUME · LAST 4 WEEKS", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                weeklyBuckets.forEach { week ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = week.label,
                            color = AerionColors.TextMuted,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1,
                            modifier = Modifier.width(64.dp)
                        )
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .height(12.dp)
                                .clip(RoundedCornerShape(6.dp))
                                .background(AerionColors.SurfaceElevated)
                        ) {
                            if (week.totalSec > 0) {
                                Row(
                                    modifier = Modifier
                                        .fillMaxHeight()
                                        .fillMaxWidth((week.totalSec.toFloat() / maxWeekSec).coerceIn(0f, 1f))
                                ) {
                                    val segments = listOf(
                                        week.belowSec to AerionColors.BelowSky.copy(alpha = 0.75f),
                                        week.targetSec to AerionColors.TargetGreen,
                                        week.aboveSec to AerionColors.AboveCoral.copy(alpha = 0.85f),
                                        week.untrackedSec to AerionColors.TextMuted.copy(alpha = 0.35f)
                                    )
                                    segments.forEach { (seconds, color) ->
                                        if (seconds > 0) {
                                            Box(
                                                modifier = Modifier
                                                    .weight(seconds.toFloat())
                                                    .fillMaxHeight()
                                                    .background(color)
                                            )
                                        }
                                    }
                                }
                            }
                        }
                        Text(
                            text = "${week.totalSec / 60}",
                            color = AerionColors.TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            textAlign = TextAlign.End,
                            style = TextStyle(fontFeatureSettings = "tnum"),
                            modifier = Modifier.width(40.dp)
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    WeeklyLegendDot(AerionColors.BelowSky.copy(alpha = 0.75f), "Below")
                    WeeklyLegendDot(AerionColors.TargetGreen, "Target")
                    WeeklyLegendDot(AerionColors.AboveCoral.copy(alpha = 0.85f), "Above")
                    WeeklyLegendDot(AerionColors.TextMuted.copy(alpha = 0.35f), "No HR")
                    Spacer(Modifier.width(2.dp))
                    Text("minutes per week", color = AerionColors.TextMuted, fontSize = 10.sp)
                }
            }
        }

        // Measured health baselines from synced watch data.
        val dailyAsc = remember(health.recentDays) { health.recentDays.sortedBy { it.dateIso } }
        val last14Days = dailyAsc.takeLast(14)
        val last7Days = dailyAsc.takeLast(7)
        val prev7Days = dailyAsc.dropLast(7).takeLast(7)
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("RESTING HR · MEASURED BASELINE", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                val r7 = HealthInsights.hrStatsFromDays(last7Days).resting
                val r28 = HealthInsights.hrStatsFromDays(dailyAsc.takeLast(28)).resting
                val rPrev = HealthInsights.hrStatsFromDays(prev7Days).resting
                if (last14Days.none { it.restingHr != null }) {
                    Text("Resting HR appears after daily watch summaries sync.", color = AerionColors.TextMuted, fontSize = 13.sp)
                } else {
                    Text(
                        text = buildString {
                            append("7-day avg ${r7?.let { "$it bpm" } ?: "--"}")
                            append(" · 28-day avg ${r28?.let { "$it bpm" } ?: "--"}")
                            if (r7 != null && rPrev != null) {
                                val diff = r7 - rPrev
                                append(" · vs prior week ${if (diff > 0) "+" else ""}$diff bpm")
                            }
                        },
                        color = AerionColors.TargetGreen,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                    val bars = last14Days.map { d ->
                        DayBar(
                            label = shortDateFmt.format(Date(runCatching { dayFmt.parse(d.dateIso) }.getOrNull()?.time ?: 0L)),
                            min = d.restingHr,
                            max = d.restingHr,
                            avg = d.restingHr
                        )
                    }
                    val restValues = last14Days.mapNotNull { it.restingHr }
                    DayBarChart(
                        bars = bars,
                        color = AerionColors.TargetGreen,
                        yMin = 40,
                        yMax = ((restValues.maxOrNull() ?: 80) + 8).coerceAtLeast(70),
                        spanFromZero = true,
                        height = 130
                    )
                    Text("Daily resting HR bars (bpm) · measured by watch", color = AerionColors.TextMuted, fontSize = 10.sp)
                }
            }
        }

        val sleepSessionsByDate = remember(health.recentSleep) {
            HealthInsights.sleepSessionsByDate(health.recentSleep)
        }
        val recentSleeps = remember(health.recentSleep) {
            HealthInsights.dailySleepSummaries(health.recentSleep).takeLast(7)
        }
        val recentPrimaryNights = remember(recentSleeps, sleepSessionsByDate) {
            recentSleeps.mapNotNull { summary ->
                sleepSessionsByDate[summary.dateIso]?.maxByOrNull { it.totalMinutes }
            }
        }
        val sleepRegularity = remember(recentPrimaryNights) {
            HealthInsights.sleepRegularity(recentPrimaryNights)
        }
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("SLEEP · 7 NIGHT TREND", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                if (recentSleeps.isEmpty()) {
                    Text("Sleep nights appear here after you wear the watch overnight and sync in the morning.", color = AerionColors.TextMuted, fontSize = 13.sp)
                } else {
                    val avgSleep = HealthInsights.averageSleepDuration(recentSleeps)
                    val avgEff = recentSleeps.mapNotNull { it.efficiencyPercent }.takeIf { it.isNotEmpty() }?.average()?.toInt()
                    Text(
                        text = buildString {
                            append("Average ${HealthFormat.formatMinutes(avgSleep)}")
                            avgEff?.let { append(" · watch efficiency $it%") }
                            sleepRegularity?.let { reg ->
                                append(" · onset ${reg.onsetRegularityLabel.lowercase(Locale.getDefault())} ±${reg.onsetStdDevMinutes} min")
                            }
                        },
                        color = AerionColors.SleepIndigo,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                    SleepStackedBars(sessions = recentSleeps, modifier = Modifier.fillMaxWidth())
                }
            }
        }

        if (last14Days.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("DAILY HEALTH · 7 DAY AVERAGES", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                    val stress7 = HealthInsights.stressStatsFromDays(last7Days).avg
                    val steps7 = HealthInsights.activityTotals(last7Days).stepsAvg
                    val standing7 = HealthInsights.activityTotals(last7Days).standingHoursAvg
                    val spo27 = HealthInsights.spo2StatsFromDays(last7Days).avg
                    val kcal7 = HealthInsights.activityTotals(last7Days).activeKcalAvg
                    Text(
                        text = buildList {
                            add("Steps ${steps7 ?: "--"}/day")
                            add("Active kcal ${kcal7 ?: "--"}/day")
                            add("Standing ${standing7?.let { "$it h" } ?: "--"}/day")
                            add("Stress ${stress7 ?: "--"}${stress7?.let { " (${HealthFormat.stressLabel(it)})" } ?: ""}")
                            add("SpO2 ${spo27?.let { "$it%" } ?: "--"}")
                        }.joinToString(" · "),
                        color = AerionColors.TextPrimary,
                        fontSize = 13.sp,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                    val stressBars = last14Days.map { d ->
                        DayBar(
                            label = shortDateFmt.format(Date(runCatching { dayFmt.parse(d.dateIso) }.getOrNull()?.time ?: 0L)),
                            min = d.stressMin,
                            max = d.stressMax,
                            avg = d.stressAvg
                        )
                    }
                    if (last14Days.any { it.stressAvg != null || it.stressMin != null }) {
                        DayBarChart(
                            bars = stressBars,
                            color = AerionColors.LoadAmber,
                            yMin = 0,
                            yMax = 100,
                            height = 120
                        )
                        Text("Daily stress min–max range (measured, 0–100)", color = AerionColors.TextMuted, fontSize = 10.sp)
                    }
                }
            }
        }

        // Aerobic efficiency (estimated watts divided by measured HR) for rides with resistance level.
        val efficiencyRides = chronological.mapNotNull { session ->
            val level = session.resistanceLabel?.let { Regex("(\\d+)").find(it)?.groupValues?.getOrNull(1)?.toIntOrNull() } ?: return@mapNotNull null
            val estimatedWatts = BikeTelemetryEstimator.estimateWatts(level, cadenceRpm = null)
            if (session.avgHr <= 0) null else Triple(session, estimatedWatts, estimatedWatts.toFloat() / session.avgHr)
        }
        if (efficiencyRides.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
            ) {
                Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("AEROBIC EFFICIENCY* · EST. WATTS / BPM", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                    efficiencyRides.takeLast(8).forEach { (session, watts, eff) ->
                        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                            Text(
                                "${shortDateFmt.format(Date(session.startedAtMs))} ${timeFmt.format(Date(session.startedAtMs))} · ${session.resistanceLabel}",
                                color = AerionColors.TextMuted,
                                fontSize = 12.sp
                            )
                            Text(
                                "%.2f W/bpm (est. %d W ÷ %d bpm)".format(eff, watts, session.avgHr),
                                color = AerionColors.TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                        }
                    }
                    Text(
                        "Higher is better at comparable resistance. Watts are estimated from resistance level; HR is measured.",
                        color = AerionColors.TextMuted,
                        fontSize = 10.sp
                    )
                }
            }
        }

        // 28-day consistency heatmap with fixed-size cells (does not balloon on tablets).
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
        ) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("28-DAY CONSISTENCY", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                    Text(
                        text = "${shortDateFmt.format(windowStart)} – ${shortDateFmt.format(Date())}",
                        color = AerionColors.TextMuted,
                        fontSize = 11.sp
                    )
                }
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        columnLabels.forEach { label ->
                            Box(modifier = Modifier.size(30.dp), contentAlignment = Alignment.Center) {
                                Text(label, color = AerionColors.TextMuted, fontSize = 9.sp, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                    last28Days.chunked(7).forEachIndexed { weekIndex, week ->
                        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            week.forEachIndexed { dayIndex, mins ->
                                val idx = weekIndex * 7 + dayIndex
                                val selected = selectedDayIndex == idx
                                val cellColor = when {
                                    mins == 0 -> AerionColors.SurfaceElevated
                                    mins < 20 -> AerionColors.TargetGreen.copy(alpha = 0.35f)
                                    mins < 40 -> AerionColors.TargetGreen.copy(alpha = 0.65f)
                                    else -> AerionColors.TargetGreen
                                }
                                Box(
                                    modifier = Modifier
                                        .size(30.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(cellColor)
                                        .then(
                                            if (selected) {
                                                Modifier.border(2.dp, AerionColors.TextPrimary, RoundedCornerShape(8.dp))
                                            } else {
                                                Modifier
                                            }
                                        )
                                        .clickable {
                                            selectedDayIndex = if (selected) null else idx
                                        }
                                )
                            }
                        }
                    }
                }
                selectedDayIndex?.let { idx ->
                    val mins = last28Days.getOrNull(idx)
                    val date = dayDates.getOrNull(idx)
                    if (mins != null && date != null) {
                        Text(
                            text = "${shortDateFmt.format(date)} · " +
                                if (mins == 0) "Rest day" else "$mins min cycling",
                            color = AerionColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }
                }
                Row(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text("Less", color = AerionColors.TextMuted, fontSize = 10.sp)
                    listOf(0f, 0.35f, 0.65f, 1f).forEach { alpha ->
                        Box(
                            modifier = Modifier
                                .size(12.dp)
                                .clip(RoundedCornerShape(3.dp))
                                .background(
                                    if (alpha == 0f) AerionColors.SurfaceElevated
                                    else AerionColors.TargetGreen.copy(alpha = alpha)
                                )
                        )
                    }
                    Text("More", color = AerionColors.TextMuted, fontSize = 10.sp)
                    Spacer(Modifier.width(6.dp))
                    Text("Darker green = more cycling minutes that day.", color = AerionColors.TextMuted, fontSize = 11.sp)
                }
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
                    Text("COMPARE RIDES (TAP A OR B TO CYCLE)", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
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
                    CompareRow("TRIMP*", "%.0f".format(rideA.trimp), "%.0f".format(rideB.trimp))
                }
            }
        }

        Spacer(Modifier.height(4.dp))
    }
}

private data class WeeklyVolume(
    val label: String,
    val totalSec: Int,
    val belowSec: Int,
    val targetSec: Int,
    val aboveSec: Int,
    val untrackedSec: Int
)

@Composable
private fun WeeklyLegendDot(color: androidx.compose.ui.graphics.Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(color)
        )
        Text(label, color = AerionColors.TextMuted, fontSize = 10.sp)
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
