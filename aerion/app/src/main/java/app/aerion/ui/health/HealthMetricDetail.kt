package app.aerion.ui.health

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.data.DailyHealth
import app.aerion.data.HealthDashboardState
import app.aerion.data.HealthFormat
import app.aerion.data.HealthInsights
import app.aerion.data.HealthRange
import app.aerion.data.HealthSample
import app.aerion.data.SleepSession
import app.aerion.data.SleepStageKind
import app.aerion.data.StressCategory
import app.aerion.ui.components.AerionScrollPage
import app.aerion.ui.theme.AerionColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

enum class HealthMetric(val title: String) {
    HEART_RATE("Heart Rate"),
    SLEEP("Sleep"),
    STRESS("Stress"),
    SPO2("SpO2"),
    ACTIVITY("Activity")
}

@Composable
fun HealthMetricDetail(
    metric: HealthMetric,
    health: HealthDashboardState,
    selectedIso: String,
    loadSamples: (String) -> List<HealthSample>,
    loadRangeSamples: (Long, Long) -> List<HealthSample> = { _, _ -> emptyList() },
    loadSleepStages: (Long) -> List<app.aerion.data.SleepStageSample> = { emptyList() },
    onShiftDay: (Int) -> Unit,
    onBack: () -> Unit
) {
    val isoFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    val dateFmt = remember { SimpleDateFormat("EEE, MMM d", Locale.getDefault()) }
    val shortDateFmt = remember { SimpleDateFormat("MMM d", Locale.getDefault()) }
    val dayShortFmt = remember { SimpleDateFormat("EEE", Locale.getDefault()) }
    val clockFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val selectedDate = remember(selectedIso) { runCatching { isoFmt.parse(selectedIso) }.getOrNull() ?: Date() }
    var range by remember(metric) { mutableStateOf(HealthRange.DAY) }

    val rangeIsoDays = remember(selectedIso, range) { daysEndingAt(selectedIso, range.days) }
    val rangeIsoSet = remember(rangeIsoDays) { rangeIsoDays.toSet() }
    val dailyByDate = remember(health.recentDays) { health.recentDays.associateBy { it.dateIso } }
    val sleepByDate = remember(health.recentSleep) {
        HealthInsights.sleepSessionsByDate(health.recentSleep).mapValues { (dateIso, list) ->
            HealthInsights.combineSleepSessions(dateIso, list) ?: list.first()
        }
    }
    val rangeDaily = remember(rangeIsoDays, health.recentDays) {
        rangeIsoDays.mapNotNull { dailyByDate[it] }
    }
    val selectedDaily = dailyByDate[selectedIso]
    val todaySamples by produceState<List<HealthSample>>(
        initialValue = if (selectedIso == health.today?.dateIso) health.todaySamples else emptyList(),
        key1 = selectedIso,
        key2 = health
    ) {
        value = if (selectedIso == health.today?.dateIso) {
            health.todaySamples
        } else {
            withContext(Dispatchers.IO) { loadSamples(selectedIso) }
        }
    }
    val rangeSamples by produceState<List<HealthSample>>(
        initialValue = emptyList(),
        key1 = selectedIso,
        key2 = range,
        key3 = health
    ) {
        value = if (range == HealthRange.DAY) {
            if (selectedIso == health.today?.dateIso) health.todaySamples
            else withContext(Dispatchers.IO) { loadSamples(selectedIso) }
        } else {
            val firstIso = rangeIsoDays.firstOrNull()
            val lastIso = rangeIsoDays.lastOrNull()
            if (firstIso == null || lastIso == null) {
                emptyList()
            } else {
                withContext(Dispatchers.IO) {
                    val start = dayBoundsForIso(firstIso).first
                    val end = dayBoundsForIso(lastIso).second
                    loadRangeSamples(start, end)
                }
            }
        }
    }
    val selectedDateLabel = remember(selectedIso) { dateFmt.format(selectedDate) }
    val rangeSubtitle = when (range) {
        HealthRange.DAY -> selectedDateLabel
        else -> {
            val first = rangeIsoDays.firstOrNull()?.let { runCatching { isoFmt.parse(it) }.getOrNull() }
            val last = rangeIsoDays.lastOrNull()?.let { runCatching { isoFmt.parse(it) }.getOrNull() }
            if (first != null && last != null) "${shortDateFmt.format(first)} – ${shortDateFmt.format(last)}" else selectedDateLabel
        }
    }

    AerionScrollPage {
        DetailTopBar(
            title = metric.title,
            subtitle = rangeSubtitle,
            onBack = onBack,
            onShiftDay = onShiftDay
        )
        RangeToggle(selected = range, onSelect = { range = it })

        when (metric) {
            HealthMetric.HEART_RATE -> HeartRateDetail(
                range = range,
                selectedIso = selectedIso,
                selectedDaily = selectedDaily,
                selectedSamples = todaySamples,
                rangeDaily = rangeDaily,
                rangeSamples = rangeSamples,
                rangeIsoDays = rangeIsoDays,
                dayShortFmt = dayShortFmt,
                clockFmt = clockFmt,
                dailyByDate = dailyByDate
            )
            HealthMetric.SLEEP -> SleepDetail(
                range = range,
                selectedIso = selectedIso,
                selectedNight = sleepByDate[selectedIso],
                recentSleep = health.recentSleep,
                rangeIsoSet = rangeIsoSet,
                rangeSubtitle = rangeSubtitle,
                loadSleepStages = loadSleepStages,
                loadRangeSamples = loadRangeSamples,
                clockFmt = clockFmt
            )
            HealthMetric.STRESS -> StressDetail(
                range = range,
                selectedDaily = selectedDaily,
                selectedSamples = todaySamples,
                rangeDaily = rangeDaily,
                rangeSamples = rangeSamples,
                rangeIsoDays = rangeIsoDays,
                dayShortFmt = dayShortFmt,
                clockFmt = clockFmt,
                dailyByDate = dailyByDate
            )
            HealthMetric.SPO2 -> SpO2Detail(
                range = range,
                selectedIso = selectedIso,
                selectedDaily = selectedDaily,
                selectedSamples = todaySamples,
                rangeDaily = rangeDaily,
                rangeIsoDays = rangeIsoDays,
                dayShortFmt = dayShortFmt,
                clockFmt = clockFmt,
                dailyByDate = dailyByDate
            )
            HealthMetric.ACTIVITY -> ActivityDetail(
                range = range,
                selectedIso = selectedIso,
                selectedDaily = selectedDaily,
                rangeDaily = rangeDaily,
                rangeIsoDays = rangeIsoDays,
                recentDays = health.recentDays,
                dayShortFmt = dayShortFmt,
                clockFmt = clockFmt
            )
        }
    }
}

// ---- Heart rate ----

@Composable
private fun HeartRateDetail(
    range: HealthRange,
    selectedIso: String,
    selectedDaily: DailyHealth?,
    selectedSamples: List<HealthSample>,
    rangeDaily: List<DailyHealth>,
    rangeSamples: List<HealthSample>,
    rangeIsoDays: List<String>,
    dayShortFmt: SimpleDateFormat,
    clockFmt: SimpleDateFormat,
    dailyByDate: Map<String, DailyHealth>
) {
    val dayBounds = remember(selectedIso) { dayBoundsForIso(selectedIso) }
    val dayPoints = remember(selectedSamples) {
        selectedSamples.mapNotNull { s ->
            s.heartRate?.takeIf { it in 25..240 }?.let { s.timestampMs to it }
        }
    }
    val daySampleStats = remember(dayPoints) {
        if (dayPoints.isEmpty()) null else {
            val values = dayPoints.map { it.second }
            app.aerion.data.RangeVitalStats(
                min = values.minOrNull(),
                max = values.maxOrNull(),
                avg = values.average().toInt(),
                daysWithData = 1
            )
        }
    }
    val stats = remember(range, daySampleStats, rangeDaily, selectedDaily) {
        if (range == HealthRange.DAY) {
            HealthInsights.hrStatsFromDays(listOfNotNull(selectedDaily)).let { summary ->
                app.aerion.data.RangeVitalStats(
                    min = daySampleStats?.min ?: summary.min,
                    max = daySampleStats?.max ?: summary.max,
                    avg = daySampleStats?.avg ?: summary.avg,
                    resting = selectedDaily?.restingHr,
                    daysWithData = if (daySampleStats != null || summary.daysWithData > 0) 1 else 0
                )
            }
        } else {
            HealthInsights.hrStatsFromDays(rangeDaily)
        }
    }
    val bars = remember(range, rangeIsoDays, rangeDaily) {
        rowsForRange(rangeIsoDays, range, dailyByDate) { iso, d ->
            DayBar(
                label = dayShortFmt.format(isoToDate(iso)),
                min = d?.minHr,
                max = d?.maxHr,
                avg = d?.avgHr
            )
        }
    }
    val bands = remember(rangeSamples) { HealthInsights.hrBands(rangeSamples) }
    val bandTotal = bands.sumOf { it.minutes }

    // Hero
    val heroValue = stats.avg?.toString() ?: "--"
    val heroCaption = buildList {
        when {
            range == HealthRange.DAY && dayPoints.isNotEmpty() -> {
                add("Average across ${dayPoints.size} 1-min samples")
                dayPoints.lastOrNull()?.let { (ts, hr) ->
                    add("latest ${clockFmt.format(Date(ts))} at $hr bpm")
                }
            }
            range == HealthRange.DAY && stats.daysWithData > 0 -> add("Average from watch daily summary")
            range == HealthRange.DAY -> add("No heart-rate data for selected day")
            else -> add("Average across ${stats.daysWithData} measured ${if (stats.daysWithData == 1) "day" else "days"}")
        }
    }.joinToString(" · ")
    HeroValue(value = heroValue, unit = "bpm", caption = heroCaption, accent = AerionColors.TargetGreen)

    HealthCard {
        CardSectionLabel("HEART RATE · ${range.title.uppercase(Locale.getDefault())}", trailing = rangeSubtitleOrNull(selectedIso, range))
        if (range == HealthRange.DAY) {
            if (dayPoints.isEmpty()) {
                Text("No 1-minute heart-rate samples for this day yet.", color = AerionColors.TextMuted, fontSize = 13.sp)
            } else {
                val yMin = ((stats.min ?: 40) - 5).coerceAtLeast(0)
                val yMax = ((stats.max ?: 140) + 5).coerceAtLeast(yMin + 10)
                DayLineChart(
                    points = dayPoints,
                    dayStartMs = dayBounds.first,
                    dayEndMs = dayBounds.second,
                    color = AerionColors.TargetGreen,
                    yMin = yMin,
                    yMax = yMax
                )
                Text(
                    text = "Measured background HR · 1-min samples by time of day",
                    color = AerionColors.TextMuted,
                    fontSize = 10.sp
                )
            }
        } else {
            val yMin = ((stats.min ?: 40) - 5).coerceAtLeast(0)
            val yMax = ((stats.max ?: 140) + 5).coerceAtLeast(yMin + 10)
            DayBarChart(
                bars = bars,
                color = AerionColors.TargetGreen,
                yMin = yMin,
                yMax = yMax
            )
            Text(
                text = "Each bar spans that day's measured min–max HR",
                color = AerionColors.TextMuted,
                fontSize = 10.sp
            )
        }
    }

    HealthCard {
        CardSectionLabel("${range.title.uppercase(Locale.getDefault())} SUMMARY", trailing = "Measured by watch")
        val items = buildList {
            add(
                StatItem(
                    label = "Heart rate range",
                    value = if (stats.min != null && stats.max != null) "${stats.min}–${stats.max}" else "--",
                    sub = "bpm",
                    accent = AerionColors.TargetGreen
                )
            )
            add(
                StatItem(
                    label = "Average",
                    value = stats.avg?.let { "$it bpm" } ?: "--",
                    sub = if (range == HealthRange.DAY) "selected day" else "of daily averages"
                )
            )
            add(
                StatItem(
                    label = "Resting HR",
                    value = stats.resting?.let { "$it bpm" } ?: "--",
                    sub = if (range == HealthRange.DAY) "lowest daily" else "avg resting"
                )
            )
            if (range == HealthRange.DAY) {
                selectedDaily?.hrMinTsMs?.let { ts ->
                    add(StatItem(label = "Lowest at", value = clockFmt.format(Date(ts)), sub = "${stats.min ?: "--"} bpm"))
                }
                selectedDaily?.hrMaxTsMs?.let { ts ->
                    add(StatItem(label = "Peak at", value = clockFmt.format(Date(ts)), sub = "${stats.max ?: "--"} bpm"))
                }
                add(StatItem(label = "Samples", value = "${dayPoints.size}", sub = "1-min samples"))
            } else {
                add(StatItem(label = "Days with data", value = "${stats.daysWithData}", sub = "of ${range.days} days"))
            }
        }
        StatGrid(items = items)
    }

    HealthCard {
        CardSectionLabel(
            "BPM BANDS · MEASURED MINUTES",
            trailing = when (range) {
                HealthRange.DAY -> "selected day"
                HealthRange.WEEK -> "last 7 days"
                HealthRange.MONTH -> "last 30 days"
            }
        )
        if (bandTotal == 0) {
            Text("No 1-minute heart-rate samples in this range yet.", color = AerionColors.TextMuted, fontSize = 13.sp)
        } else {
            val colors = listOf(
                AerionColors.BelowSky,
                AerionColors.TargetGreen,
                AerionColors.LoadAmber,
                AerionColors.AboveCoral
            )
            MiniDistributionBar(
                segments = bands.mapIndexed { idx, b -> b.minutes to colors[idx] },
                modifier = Modifier.fillMaxWidth().height(12.dp)
            )
            bands.forEachIndexed { idx, band ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    LegendDot(colors[idx], "${band.band.label} (${band.band.range} bpm)")
                    Text(
                        text = "${band.minutes} min · ${band.percent}%",
                        color = AerionColors.TextPrimary,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
            }
            Text(
                "Minute samples grouped by measured bpm — not estimated training zones.",
                color = AerionColors.TextMuted,
                fontSize = 10.sp
            )
        }
    }
}

// ---- Sleep ----

@Composable
private fun SleepDetail(
    range: HealthRange,
    selectedIso: String,
    selectedNight: SleepSession?,
    recentSleep: List<SleepSession>,
    rangeIsoSet: Set<String>,
    rangeSubtitle: String,
    loadSleepStages: (Long) -> List<app.aerion.data.SleepStageSample>,
    loadRangeSamples: (Long, Long) -> List<HealthSample>,
    clockFmt: SimpleDateFormat
) {
    val sessionsByDate = remember(recentSleep) { HealthInsights.sleepSessionsByDate(recentSleep) }
    val dailySummaries = remember(recentSleep) { HealthInsights.dailySleepSummaries(recentSleep) }
    val primaryByDate = remember(sessionsByDate) {
        sessionsByDate.mapValues { (_, list) -> list.maxByOrNull { it.totalMinutes } ?: list.first() }
    }
    val selectedSessions = sessionsByDate[selectedIso].orEmpty()
    val selectedPrimary = primaryByDate[selectedIso]

    val nightsInRange = remember(range, selectedIso, selectedNight, dailySummaries, rangeIsoSet) {
        if (range == HealthRange.DAY) listOfNotNull(selectedNight)
        else dailySummaries.filter { it.dateIso in rangeIsoSet }.sortedBy { it.startMs }
    }
    val contextNights = remember(selectedIso, dailySummaries) {
        dailySummaries.filter { it.dateIso <= selectedIso }.sortedBy { it.endMs }.takeLast(7)
    }
    val summaryNights = if (range == HealthRange.DAY) listOfNotNull(selectedNight) else nightsInRange
    val avgDuration = remember(nightsInRange, selectedNight, range) {
        if (range == HealthRange.DAY) selectedNight?.totalMinutes
        else HealthInsights.averageSleepDuration(nightsInRange)
    }

    val heroValue = avgDuration?.let { HealthFormat.formatMinutes(it) } ?: "--"
    val heroUnit = ""
    val heroCaption = when {
        range == HealthRange.DAY && selectedNight == null -> "No sleep recorded for selected day"
        range == HealthRange.DAY -> {
            val combined = selectedNight!!
            val inBed = HealthFormat.formatMinutesOrZero(combined.inBedMinutes)
            val awake = HealthFormat.formatMinutesOrZero(combined.awakeMinutes)
            if (selectedSessions.size > 1) {
                val naps = selectedSessions.size - 1
                "Night + $naps nap${if (naps == 1) "" else "s"} · $inBed in bed · $awake awake · $rangeSubtitle"
            } else {
                "${clockFmt.format(Date(combined.startMs))} → ${clockFmt.format(Date(combined.endMs))} · $inBed in bed · $awake awake · $rangeSubtitle"
            }
        }
        nightsInRange.isEmpty() -> "No sleep recorded in this range"
        else -> "Average across ${nightsInRange.size} ${if (nightsInRange.size == 1) "night" else "nights"} · $rangeSubtitle"
    }
    HeroValue(value = heroValue, unit = heroUnit, caption = heroCaption, accent = AerionColors.SleepIndigo)

    val timelineDayIso = if (range == HealthRange.DAY) selectedIso
        else nightsInRange.maxByOrNull { it.endMs }?.dateIso
    val timelineSessions = remember(range, selectedIso, sessionsByDate, nightsInRange, primaryByDate) {
        if (timelineDayIso == null) emptyList()
        else sessionsByDate[timelineDayIso].orEmpty()
    }
    val timelinePrimary = remember(timelineSessions) {
        timelineSessions.maxByOrNull { it.totalMinutes } ?: timelineSessions.firstOrNull()
    }
    val timelineKey = timelineSessions.joinToString(",") { "${it.startMs}-${it.endMs}" }
    val timelineStagesBySession by produceState<Map<Long, List<app.aerion.data.SleepStageSample>>>(
        initialValue = emptyMap(),
        key1 = timelineKey
    ) {
        value = if (timelineSessions.isEmpty()) emptyMap() else withContext(Dispatchers.IO) {
            timelineSessions.associate { s ->
                s.startMs to loadSleepStages(s.startMs)
                    .filter { it.timestampMs in s.startMs..s.endMs }
                    .sortedBy { it.timestampMs }
            }
        }
    }
    val timelineStartMs = timelineSessions.minOfOrNull { it.startMs } ?: 0L
    val timelineEndMs = timelineSessions.maxOfOrNull { it.endMs } ?: 0L
    val timelineHrPoints by produceState<List<Pair<Long, Int>>>(
        initialValue = emptyList(),
        key1 = timelineStartMs,
        key2 = timelineEndMs
    ) {
        value = if (timelineStartMs <= 0L || timelineEndMs <= timelineStartMs) {
            emptyList()
        } else {
            withContext(Dispatchers.IO) {
                loadRangeSamples(timelineStartMs, timelineEndMs).mapNotNull { sample ->
                    sample.heartRate?.takeIf { it in 30..240 }?.let { sample.timestampMs to it }
                }.sortedBy { it.first }
            }
        }
    }
    var showHeartRate by remember(timelineKey) { mutableStateOf(false) }
    val chartSessions = remember(timelineSessions, timelineStagesBySession, timelinePrimary) {
        timelineSessions.map { s ->
            SleepChartSession(
                session = s,
                stages = timelineStagesBySession[s.startMs].orEmpty(),
                isPrimary = s.startMs == timelinePrimary?.startMs
            )
        }
    }
    if (timelinePrimary != null) {
        HealthCard {
            CardSectionLabel(
                "STAGE TIMELINE",
                trailing = when {
                    range != HealthRange.DAY -> "latest day in range"
                    timelineSessions.size > 1 -> {
                        val naps = timelineSessions.size - 1
                        "night + $naps nap${if (naps == 1) "" else "s"}"
                    }
                    else -> "selected night"
                }
            )
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = "${clockFmt.format(Date(timelinePrimary.startMs))} asleep",
                    color = AerionColors.TextMuted,
                    fontSize = 11.sp
                )
                Text(
                    text = "${clockFmt.format(Date(timelinePrimary.endMs))} awake",
                    color = AerionColors.TextMuted,
                    fontSize = 11.sp
                )
            }
            if (chartSessions.any { it.stages.isNotEmpty() }) {
                SleepStageChart(
                    sessions = chartSessions,
                    startMs = timelineStartMs,
                    endMs = timelineEndMs,
                    hrPoints = timelineHrPoints,
                    showHeartRate = showHeartRate,
                    modifier = Modifier.fillMaxWidth()
                )
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                    LegendDot(AerionColors.SleepIndigo, "Deep")
                    LegendDot(AerionColors.BelowSky, "Light")
                    LegendDot(AerionColors.TargetGreen, "REM")
                    LegendDot(AerionColors.LoadAmber, "Awake")
                }
                val napCount = timelineSessions.count { it.startMs != timelinePrimary.startMs }
                val hrMin = timelineHrPoints.minOfOrNull { it.second }
                val hrMax = timelineHrPoints.maxOfOrNull { it.second }
                if (napCount > 0 || showHeartRate) {
                    Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                        if (napCount > 0) LegendDot(SleepNapColor, "Nap${if (napCount > 1) "s" else ""}")
                        if (showHeartRate) LegendDot(AerionColors.AboveCoral, "Heart rate")
                    }
                }
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = if (hrMin != null && hrMax != null) {
                            "Heart rate available · $hrMin–$hrMax bpm"
                        } else {
                            "No heart-rate samples for this sleep window"
                        },
                        color = AerionColors.TextMuted,
                        fontSize = 10.sp
                    )
                    if (timelineHrPoints.size >= 2) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(10.dp))
                                .background(
                                    if (showHeartRate) AerionColors.AboveCoral.copy(alpha = 0.18f)
                                    else AerionColors.Surface
                                )
                                .clickable { showHeartRate = !showHeartRate }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Text(
                                text = if (showHeartRate) "Hide HR" else "Overlay HR",
                                color = if (showHeartRate) AerionColors.AboveCoral else AerionColors.TextMuted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                        }
                    }
                }
                Text(
                    "Derived on-device from watch movement, heart rate and RR intervals.",
                    color = AerionColors.TextMuted,
                    fontSize = 10.sp
                )
            } else {
                Text(
                    "No stage timeline stored for this night yet.",
                    color = AerionColors.TextMuted,
                    fontSize = 13.sp
                )
            }
            if (range == HealthRange.DAY && selectedSessions.size > 1) {
                val main = selectedPrimary
                val extras = selectedSessions.filter { it.startMs != main?.startMs }
                if (extras.isNotEmpty()) {
                    Text(
                        "Also counted in today's total: " + extras.joinToString(" · ") {
                            "${clockFmt.format(Date(it.startMs))}–${clockFmt.format(Date(it.endMs))} " +
                                "(${HealthFormat.formatMinutes(it.totalMinutes)} sleep · " +
                                "${HealthFormat.formatMinutesOrZero(it.inBedMinutes)} in bed · " +
                                "${HealthFormat.formatMinutesOrZero(it.awakeMinutes)} awake)"
                        },
                        color = AerionColors.TextMuted,
                        fontSize = 10.sp
                    )
                }
            }
        }
    }

    HealthCard {
        CardSectionLabel("SLEEP DETAILS", trailing = "Measured by Redmi Watch 2 Lite")
        val breakdown = remember(summaryNights, range) {
            if (summaryNights.isEmpty()) null
            else if (summaryNights.size == 1) HealthInsights.sleepBreakdown(summaryNights.first())
            else HealthInsights.averageSleepBreakdown(summaryNights)
        }
        if (breakdown == null || breakdown.stageTotalMinutes <= 0 && breakdown.awakeMinutes <= 0) {
            Text("No sleep stage data synced for this range yet.", color = AerionColors.TextMuted, fontSize = 13.sp)
        } else {
            val shareMap = breakdown.shares.associateBy { it.kind }
            val shareOrder = listOf(
                SleepStageKind.DEEP to AerionColors.SleepIndigo,
                SleepStageKind.LIGHT to AerionColors.BelowSky,
                SleepStageKind.REM to AerionColors.TargetGreen,
                SleepStageKind.AWAKE to AerionColors.LoadAmber
            )
            shareOrder.forEach { (kind, color) ->
                val share = shareMap[kind] ?: return@forEach
                SleepStageShareRow(
                    kind = kind,
                    minutes = share.minutes,
                    percent = share.percent,
                    color = color
                )
            }
        }
        val wakeUps = if (summaryNights.size == 1) summaryNights.first().wakeUps
        else summaryNights.mapNotNull { it.wakeUps }.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
        val efficiency = if (summaryNights.size == 1) summaryNights.first().efficiencyPercent
        else summaryNights.mapNotNull { it.efficiencyPercent }.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
        val inBed = if (summaryNights.size == 1) summaryNights.first().inBedMinutes
        else summaryNights.mapNotNull { it.inBedMinutes }.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
        val awake = if (summaryNights.size == 1) summaryNights.first().awakeMinutes
        else summaryNights.mapNotNull { it.awakeMinutes }.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
        if (inBed != null || awake != null || wakeUps != null || efficiency != null) {
            val aRange = range != HealthRange.DAY
            StatGrid(
                items = buildList {
                    if (inBed != null) {
                        add(
                            StatItem(
                                label = "Time in bed",
                                value = HealthFormat.formatMinutesOrZero(inBed),
                                sub = if (aRange) "daily average" else "session window total",
                                accent = AerionColors.SleepIndigo
                            )
                        )
                    }
                    if (awake != null) {
                        add(
                            StatItem(
                                label = "Awake",
                                value = HealthFormat.formatMinutesOrZero(awake),
                                sub = if (aRange) "daily average · counted in bed time" else "counted in time in bed",
                                accent = AerionColors.LoadAmber
                            )
                        )
                    }
                    if (efficiency != null) {
                        add(
                            StatItem(
                                label = "Watch sleep efficiency",
                                value = "$efficiency%",
                                sub = "sleep / device sleep window",
                                accent = AerionColors.SleepIndigo
                            )
                        )
                    }
                    if (wakeUps != null) {
                        add(
                            StatItem(
                                label = "Wake-ups",
                                value = "$wakeUps times",
                                sub = "Reference 0–2 times"
                            )
                        )
                    }
                }
            )
        }
        Text(
            "Watch sleep efficiency = sleep time / device sleep window. The watch's stage model often detects very little awake time, so it can look higher than clinical sleep efficiency.",
            color = AerionColors.TextMuted,
            fontSize = 10.sp
        )
        if (summaryNights.size > 1) {
            Text(
                "Stage values are nightly averages across ${summaryNights.size} nights. Reference bars use general adult ranges.",
                color = AerionColors.TextMuted,
                fontSize = 10.sp
            )
        }
    }

    HealthCard {
        CardSectionLabel("HEALTH INDICATORS", trailing = "Measured while asleep")
        val hr = if (range == HealthRange.DAY) selectedNight?.avgSleepingHr else HealthInsights.averageSleepHr(nightsInRange)
        val hrMin = nightsInRange.mapNotNull { it.minSleepingHr }.minOrNull()
        val hrMax = nightsInRange.mapNotNull { it.maxSleepingHr }.maxOrNull()
        val spo2 = if (range == HealthRange.DAY) selectedNight?.spo2Avg else HealthInsights.averageSleepSpo2(nightsInRange)
        val spo2Min = nightsInRange.mapNotNull { it.spo2Min }.minOrNull()
        val rr = if (range == HealthRange.DAY) selectedNight?.avgRespiratoryRate else HealthInsights.averageRespiratoryRate(nightsInRange)
        val hrv = if (range == HealthRange.DAY) selectedNight?.hrvRmssdMs else HealthInsights.averageHrv(nightsInRange)
        val snore = if (range == HealthRange.DAY) selectedNight?.snoreAvg else HealthInsights.averageSnore(nightsInRange)
        val quality = if (range == HealthRange.DAY) selectedNight?.sleepQuality
        else nightsInRange.mapNotNull { it.sleepQuality }.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
        val items = buildList {
            add(
                StatItem(
                    label = "Avg sleeping HR",
                    value = hr?.let { "$it bpm" } ?: "--",
                    sub = buildList {
                        HealthInsights.sleepingHrStatus(hr)?.let { add(it) }
                        if (hrMin != null && hrMax != null) add("range $hrMin–$hrMax")
                    }.joinToString(" · ").ifEmpty { "no sleep HR field" },
                    accent = AerionColors.TargetGreen
                )
            )
            add(
                StatItem(
                    label = "Average blood oxygen",
                    value = spo2?.let { "$it%" } ?: "--",
                    sub = buildList {
                        HealthInsights.spo2Status(spo2)?.let { add(it) }
                        if (spo2Min != null) add("min $spo2Min%")
                    }.joinToString(" · ").ifEmpty { "no sleep SpO2 field" },
                    accent = AerionColors.BelowSky
                )
            )
            if (rr != null) {
                add(
                    StatItem(
                        label = "Average breathing rate",
                        value = "$rr /min",
                        sub = HealthInsights.breathingStatus(rr) ?: "watch estimate",
                        accent = AerionColors.SleepIndigo
                    )
                )
            }
            if (hrv != null) {
                add(
                    StatItem(
                        label = "HRV (RMSSD)",
                        value = "${"%.0f".format(hrv)} ms",
                        sub = "from sleep RR intervals"
                    )
                )
            }
            if (snore != null && snore > 0f) {
                add(StatItem(label = "Snore average", value = "%.2f".format(snore), sub = "watch snore index", accent = AerionColors.LoadAmber))
            }
            if (quality != null) {
                add(StatItem(label = "Watch sleep quality", value = "$quality", sub = "firmware sleep score", accent = AerionColors.SleepIndigo))
            }
        }
        if (items.isEmpty()) {
            Text(
                "Sleeping HR, SpO2, breathing rate and HRV will appear when the watch returns sleep detail files with these fields.",
                color = AerionColors.TextMuted,
                fontSize = 13.sp
            )
        } else {
            StatGrid(items = items)
        }
    }

    val scheduleSessions = remember(range, selectedIso, nightsInRange, contextNights, primaryByDate) {
        if (range == HealthRange.DAY) {
            contextNights.mapNotNull { primaryByDate[it.dateIso] }
        } else {
            nightsInRange.mapNotNull { primaryByDate[it.dateIso] }.sortedBy { it.startMs }
        }
    }
    val regularity = remember(scheduleSessions) { HealthInsights.sleepRegularity(scheduleSessions) }
    val avgSleepMinutes = remember(summaryNights) {
        summaryNights.map { it.totalMinutes }.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
    }
    val avgOnsetLabel = remember(scheduleSessions) {
        scheduleSessions.map { HealthInsights.onsetAnchoredMinute(it.startMs) }
            .takeIf { it.isNotEmpty() }
            ?.average()
            ?.toInt()
            ?.let { HealthInsights.formatClockMinute(it) }
    }
    val avgWakeLabel = remember(scheduleSessions) {
        scheduleSessions.map { HealthInsights.localMinutesOfDay(it.endMs) }
            .takeIf { it.isNotEmpty() }
            ?.average()
            ?.toInt()
            ?.let { HealthInsights.formatClockMinute(it) }
    }
    HealthCard {
        CardSectionLabel("SLEEP SCHEDULE & REGULARITY", trailing = if (range == HealthRange.DAY) "recent nights" else range.title.lowercase(Locale.getDefault()))
        if (range != HealthRange.DAY && nightsInRange.size < 2) {
            Text(
                "Only ${nightsInRange.size} night recorded in this range — sync more nights to see Week and Month differ.",
                color = AerionColors.TextMuted,
                fontSize = 12.sp
            )
        }
        if (avgSleepMinutes != null || avgOnsetLabel != null || avgWakeLabel != null) {
            StatGrid(
                items = buildList {
                    if (avgSleepMinutes != null) {
                        add(
                            StatItem(
                                label = "Avg sleep time",
                                value = HealthFormat.formatMinutes(avgSleepMinutes),
                                sub = if (range == HealthRange.DAY) "selected night" else "per night in range",
                                accent = AerionColors.SleepIndigo
                            )
                        )
                    }
                    if (avgOnsetLabel != null) {
                        add(
                            StatItem(
                                label = "Avg fall asleep",
                                value = avgOnsetLabel,
                                sub = "${scheduleSessions.size} ${if (scheduleSessions.size == 1) "night" else "nights"}",
                                accent = AerionColors.SleepIndigo
                            )
                        )
                    }
                    if (avgWakeLabel != null) {
                        add(
                            StatItem(
                                label = "Avg wake-up",
                                value = avgWakeLabel,
                                sub = "${scheduleSessions.size} ${if (scheduleSessions.size == 1) "night" else "nights"}",
                                accent = AerionColors.SleepIndigo
                            )
                        )
                    }
                }
            )
        }
        if (range == HealthRange.DAY && selectedPrimary != null) {
            StatGrid(
                items = listOf(
                    StatItem(
                        label = "Fell asleep",
                        value = clockFmt.format(Date(selectedPrimary.startMs)),
                        sub = "selected night",
                        accent = AerionColors.SleepIndigo
                    ),
                    StatItem(
                        label = "Woke up",
                        value = clockFmt.format(Date(selectedPrimary.endMs)),
                        sub = "selected night",
                        accent = AerionColors.SleepIndigo
                    )
                )
            )
        }
        if (regularity != null) {
            StatGrid(
                items = listOf(
                    StatItem(label = "Avg fall asleep", value = regularity.avgOnsetLabel, sub = "${regularity.nights} nights"),
                    StatItem(
                        label = "Onset regularity",
                        value = regularity.onsetRegularityLabel,
                        sub = "±${regularity.onsetStdDevMinutes} min",
                        accent = AerionColors.TargetGreen
                    ),
                    StatItem(label = "Avg wake-up", value = regularity.avgWakeLabel, sub = "${regularity.nights} nights"),
                    StatItem(
                        label = "Wake regularity",
                        value = regularity.wakeRegularityLabel,
                        sub = "±${regularity.wakeStdDevMinutes} min",
                        accent = AerionColors.TargetGreen
                    )
                )
            )
            val onsetPoints = scheduleSessions.sortedBy { it.startMs }.map { it.startMs to HealthInsights.onsetAnchoredMinute(it.startMs) }
            val wakePoints = scheduleSessions.sortedBy { it.startMs }.map { it.startMs to HealthInsights.localMinutesOfDay(it.endMs) }
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("FALL ASLEEP TIME", color = AerionColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
                    ClockLineChart(values = onsetPoints, color = AerionColors.SleepIndigo, modifier = Modifier.fillMaxWidth())
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text("WAKE-UP TIME", color = AerionColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
                    ClockLineChart(values = wakePoints, color = AerionColors.BelowSky, modifier = Modifier.fillMaxWidth())
                }
            }
        } else {
            Text(
                "Sleep regularity needs at least 2 nights — ${scheduleSessions.size} recorded so far.",
                color = AerionColors.TextMuted,
                fontSize = 13.sp
            )
        }
    }

    val barSessions = if (range == HealthRange.DAY) contextNights else nightsInRange
    if (barSessions.isNotEmpty()) {
        HealthCard {
            CardSectionLabel(
                if (range == HealthRange.DAY) "RECENT NIGHTS" else "${range.title.uppercase(Locale.getDefault())} NIGHTS",
                trailing = "${barSessions.size} recorded"
            )
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                LegendDot(AerionColors.SleepIndigo, "Deep")
                LegendDot(AerionColors.BelowSky, "Light")
                LegendDot(AerionColors.TargetGreen, "REM")
                LegendDot(AerionColors.LoadAmber, "Awake")
            }
            SleepStackedBars(
                sessions = barSessions,
                highlightStartMs = if (range == HealthRange.DAY) selectedNight?.startMs else null,
                modifier = Modifier.fillMaxWidth()
            )
        }
    }
}

// ---- Stress ----

@Composable
private fun StressDetail(
    range: HealthRange,
    selectedDaily: DailyHealth?,
    selectedSamples: List<HealthSample>,
    rangeDaily: List<DailyHealth>,
    rangeSamples: List<HealthSample>,
    rangeIsoDays: List<String>,
    dayShortFmt: SimpleDateFormat,
    clockFmt: SimpleDateFormat,
    dailyByDate: Map<String, DailyHealth>
) {
    val dayBounds = remember(rangeIsoDays.lastOrNull()) { dayBoundsForIso(rangeIsoDays.lastOrNull() ?: "") }
    val dayPoints = remember(selectedSamples) {
        selectedSamples.mapNotNull { s ->
            s.stress?.takeIf { it in 1..100 }?.let { s.timestampMs to it }
        }
    }
    val dayValues = remember(dayPoints) { dayPoints.map { it.second } }
    val daySampleStats = remember(dayValues) {
        if (dayValues.isEmpty()) null else app.aerion.data.RangeVitalStats(
            min = dayValues.minOrNull(),
            max = dayValues.maxOrNull(),
            avg = dayValues.average().toInt(),
            daysWithData = 1
        )
    }
    val rangeSampleValues = remember(rangeSamples) { rangeSamples.mapNotNull { it.stress?.takeIf { s -> s in 1..100 } } }
    val rangeSampleStats = remember(rangeSampleValues) {
        if (rangeSampleValues.isEmpty()) null else app.aerion.data.RangeVitalStats(
            min = rangeSampleValues.minOrNull(),
            max = rangeSampleValues.maxOrNull(),
            avg = rangeSampleValues.average().toInt(),
            daysWithData = 1
        )
    }
    val stats = remember(range, daySampleStats, rangeDaily, selectedDaily, rangeSampleStats) {
        if (range == HealthRange.DAY) {
            val summary = HealthInsights.stressStatsFromDays(listOfNotNull(selectedDaily))
            app.aerion.data.RangeVitalStats(
                min = daySampleStats?.min ?: summary.min,
                max = daySampleStats?.max ?: summary.max,
                avg = daySampleStats?.avg ?: summary.avg,
                daysWithData = if (daySampleStats != null || summary.daysWithData > 0) 1 else 0
            )
        } else {
            val summary = HealthInsights.stressStatsFromDays(rangeDaily)
            if (summary.daysWithData > 0) summary else {
                app.aerion.data.RangeVitalStats(
                    min = rangeSampleStats?.min,
                    max = rangeSampleStats?.max,
                    avg = rangeSampleStats?.avg,
                    daysWithData = if (rangeSampleStats != null) 1 else 0
                )
            }
        }
    }
    val bars = remember(range, rangeIsoDays, rangeDaily) {
        rowsForRange(rangeIsoDays, range, dailyByDate) { iso, d ->
            DayBar(
                label = dayShortFmt.format(isoToDate(iso)),
                min = d?.stressMin,
                max = d?.stressMax,
                avg = d?.stressAvg
            )
        }
    }

    val heroValue = stats.avg?.toString() ?: "--"
    val heroCaption = buildList {
        when {
            range == HealthRange.DAY && dayPoints.isNotEmpty() -> {
                add("Average · ${HealthFormat.stressLabel(stats.avg)}")
                val latest = dayPoints.last()
                add("latest ${clockFmt.format(Date(latest.first))} at ${latest.second}")
            }
            range == HealthRange.DAY && stats.daysWithData > 0 -> add("Average · ${HealthFormat.stressLabel(stats.avg)} · watch summary")
            range == HealthRange.DAY -> add("No stress data for selected day")
            else -> add("Average across ${stats.daysWithData} measured ${if (stats.daysWithData == 1) "day" else "days"} · ${HealthFormat.stressLabel(stats.avg)}")
        }
    }.joinToString(" · ")
    HeroValue(value = heroValue, unit = "/ 100", caption = heroCaption, accent = AerionColors.LoadAmber)

    HealthCard {
        CardSectionLabel("STRESS · ${range.title.uppercase(Locale.getDefault())}", trailing = if (range == HealthRange.DAY) "selected day" else "last ${range.days} days")
        if (range == HealthRange.DAY) {
            if (dayPoints.isEmpty()) {
                Text("No minute-level stress samples for this day yet.", color = AerionColors.TextMuted, fontSize = 13.sp)
            } else {
                DayLineChart(
                    points = dayPoints,
                    dayStartMs = dayBounds.first,
                    dayEndMs = dayBounds.second,
                    color = AerionColors.LoadAmber,
                    yMin = 0,
                    yMax = 100
                )
                Text("Measured stress index (0–100) by time of day", color = AerionColors.TextMuted, fontSize = 10.sp)
            }
        } else {
            DayBarChart(
                bars = bars,
                color = AerionColors.LoadAmber,
                yMin = 0,
                yMax = 100
            )
            Text("Each bar spans that day's measured min–max stress", color = AerionColors.TextMuted, fontSize = 10.sp)
        }
    }

    HealthCard {
        CardSectionLabel("${range.title.uppercase(Locale.getDefault())} SUMMARY", trailing = "Measured by watch")
        val items = buildList {
            add(StatItem(label = "Minimum", value = stats.min?.toString() ?: "--", sub = "stress index", accent = AerionColors.TargetGreen))
            add(StatItem(label = "Maximum", value = stats.max?.toString() ?: "--", sub = "stress index", accent = AerionColors.AboveCoral))
            add(StatItem(label = "Average", value = stats.avg?.toString() ?: "--", sub = HealthFormat.stressLabel(stats.avg), accent = AerionColors.LoadAmber))
            if (range == HealthRange.DAY) {
                add(StatItem(label = "Samples", value = "${dayPoints.size}", sub = "1-min samples"))
            } else {
                add(StatItem(label = "Days with data", value = "${stats.daysWithData}", sub = "of ${range.days} days"))
            }
        }
        StatGrid(items = items)
    }

    HealthCard {
        CardSectionLabel(
            "STRESS BREAKDOWN · MEASURED MINUTES",
            trailing = when (range) {
                HealthRange.DAY -> "selected day"
                HealthRange.WEEK -> "last 7 days"
                HealthRange.MONTH -> "last 30 days"
            }
        )
        run {
            val distribution = remember(rangeSamples) { HealthInsights.stressDistribution(rangeSamples) }
            val total = distribution.sumOf { it.minutes }
            if (total == 0) {
                Text("No minute-level stress samples in this range yet.", color = AerionColors.TextMuted, fontSize = 13.sp)
            } else {
                val colors = mapOf(
                    StressCategory.RELAXED to AerionColors.TargetGreen,
                    StressCategory.MILD to AerionColors.BelowSky,
                    StressCategory.MODERATE to AerionColors.LoadAmber,
                    StressCategory.SEVERE to AerionColors.AboveCoral
                )
                MiniDistributionBar(
                    segments = distribution.map { it.minutes to (colors[it.category] ?: AerionColors.TextMuted) },
                    modifier = Modifier.fillMaxWidth().height(12.dp)
                )
                distribution.forEach { row ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        LegendDot(colors[row.category] ?: AerionColors.TextMuted, "${row.category.label} (${row.category.rangeLabel})")
                        Text(
                            text = "${HealthFormat.formatMinutes(row.minutes)} · ${row.percent}%",
                            color = AerionColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }
                }
                Text(
                    "From $total measured 1-min stress samples. Categories are watch stress index bands.",
                    color = AerionColors.TextMuted,
                    fontSize = 10.sp
                )
            }
        }
    }
}

// ---- SpO2 ----

@Composable
private fun SpO2Detail(
    range: HealthRange,
    selectedIso: String,
    selectedDaily: DailyHealth?,
    selectedSamples: List<HealthSample>,
    rangeDaily: List<DailyHealth>,
    rangeIsoDays: List<String>,
    dayShortFmt: SimpleDateFormat,
    clockFmt: SimpleDateFormat,
    dailyByDate: Map<String, DailyHealth>
) {
    val dayBounds = remember(selectedIso) { dayBoundsForIso(selectedIso) }
    val dayPoints = remember(selectedSamples) {
        selectedSamples.mapNotNull { s ->
            s.spo2?.takeIf { it in 70..100 }?.let { s.timestampMs to it }
        }
    }
    val daySampleStats = remember(dayPoints) {
        if (dayPoints.isEmpty()) null else {
            val values = dayPoints.map { it.second }
            app.aerion.data.RangeVitalStats(
                min = values.minOrNull(),
                max = values.maxOrNull(),
                avg = values.average().toInt(),
                daysWithData = 1
            )
        }
    }
    val stats = remember(range, daySampleStats, rangeDaily, selectedDaily) {
        if (range == HealthRange.DAY) {
            val summary = HealthInsights.spo2StatsFromDays(listOfNotNull(selectedDaily))
            app.aerion.data.RangeVitalStats(
                min = daySampleStats?.min ?: summary.min ?: selectedDaily?.spo2Min,
                max = daySampleStats?.max ?: summary.max ?: selectedDaily?.spo2Max,
                avg = daySampleStats?.avg ?: summary.avg ?: selectedDaily?.spo2Avg,
                daysWithData = if (daySampleStats != null || summary.daysWithData > 0 || selectedDaily?.spo2Avg != null) 1 else 0
            )
        } else {
            HealthInsights.spo2StatsFromDays(rangeDaily)
        }
    }
    val bars = remember(range, rangeIsoDays, rangeDaily) {
        rowsForRange(rangeIsoDays, range, dailyByDate) { iso, d ->
            DayBar(
                label = dayShortFmt.format(isoToDate(iso)),
                min = d?.spo2Min,
                max = d?.spo2Max,
                avg = d?.spo2Avg
            )
        }
    }

    val heroValue = stats.avg?.let { "$it%" } ?: "--"
    val heroCaption = buildList {
        when {
            range == HealthRange.DAY && dayPoints.isNotEmpty() -> {
                add("Average across ${dayPoints.size} 1-min samples")
                dayPoints.lastOrNull()?.let { (ts, v) -> add("latest ${clockFmt.format(Date(ts))} at $v%") }
            }
            range == HealthRange.DAY && stats.daysWithData > 0 -> add("Average from watch daily summary")
            range == HealthRange.DAY -> add("No SpO2 data for selected day")
            else -> add("Average across ${stats.daysWithData} measured ${if (stats.daysWithData == 1) "day" else "days"}")
        }
    }.joinToString(" · ")
    HeroValue(value = heroValue, unit = "blood oxygen", caption = heroCaption, accent = AerionColors.BelowSky)

    HealthCard {
        CardSectionLabel("SPO2 · ${range.title.uppercase(Locale.getDefault())}", trailing = if (range == HealthRange.DAY) "selected day" else "last ${range.days} days")
        if (range == HealthRange.DAY) {
            if (dayPoints.isEmpty()) {
                if (stats.daysWithData > 0) {
                    Text(
                        "No 1-minute SpO2 samples stored for this day. Watch daily summary SpO2: ${stats.avg ?: "--"}%" +
                            (stats.min?.let { " (min $it%)" } ?: ""),
                        color = AerionColors.TextMuted,
                        fontSize = 13.sp
                    )
                } else {
                    Text("No SpO2 samples for this day yet.", color = AerionColors.TextMuted, fontSize = 13.sp)
                }
            } else {
                val yMin = ((stats.min ?: 90) - 2).coerceAtLeast(50)
                DayLineChart(
                    points = dayPoints,
                    dayStartMs = dayBounds.first,
                    dayEndMs = dayBounds.second,
                    color = AerionColors.BelowSky,
                    yMin = yMin,
                    yMax = 100
                )
                Text("Measured SpO2 samples by time of day", color = AerionColors.TextMuted, fontSize = 10.sp)
            }
        } else {
            val yMin = ((stats.min ?: 90) - 2).coerceAtLeast(50)
            DayBarChart(
                bars = bars,
                color = AerionColors.BelowSky,
                yMin = yMin,
                yMax = 100
            )
            Text("Each bar spans that day's measured min–max SpO2", color = AerionColors.TextMuted, fontSize = 10.sp)
        }
    }

    HealthCard {
        CardSectionLabel("${range.title.uppercase(Locale.getDefault())} SUMMARY", trailing = "Measured by watch")
        val items = buildList {
            add(
                StatItem(
                    label = "SpO2 range",
                    value = if (stats.min != null && stats.max != null) "${stats.min}–${stats.max}%" else "--",
                    accent = AerionColors.BelowSky
                )
            )
            add(
                StatItem(
                    label = "Average",
                    value = stats.avg?.let { "$it%" } ?: "--",
                    sub = HealthInsights.spo2Status(stats.avg) ?: if (range == HealthRange.DAY) "selected day" else "of daily averages"
                )
            )
            add(
                StatItem(
                    label = "Lowest",
                    value = stats.min?.let { "$it%" } ?: "--",
                    sub = HealthInsights.spo2Status(stats.min) ?: "watch measurement"
                )
            )
            if (range == HealthRange.DAY) {
                add(StatItem(label = "Samples", value = "${dayPoints.size}", sub = "1-min samples"))
            } else {
                add(StatItem(label = "Days with data", value = "${stats.daysWithData}", sub = "of ${range.days} days"))
            }
        }
        StatGrid(items = items)
        Text(
            "SpO2 is a watch optical measurement; Spot checks also appear under Manual Spot Checks on Health.",
            color = AerionColors.TextMuted,
            fontSize = 10.sp
        )
    }
}

// ---- Activity / Standing (Breaks) ----

@Composable
private fun ActivityDetail(
    range: HealthRange,
    selectedIso: String,
    selectedDaily: DailyHealth?,
    rangeDaily: List<DailyHealth>,
    rangeIsoDays: List<String>,
    recentDays: List<DailyHealth>,
    dayShortFmt: SimpleDateFormat,
    clockFmt: SimpleDateFormat
) {
    val dailyByDate = remember(recentDays) { recentDays.associateBy { it.dateIso } }
    val hours = remember(range, selectedDaily) {
        if (range == HealthRange.DAY) HealthInsights.standingHours(selectedDaily?.standingHoursBitmap)
        else List(24) { false }
    }
    val standingCount = remember(range, selectedDaily, rangeDaily) {
        if (range == HealthRange.DAY) {
            HealthInsights.standingHourCount(selectedDaily?.standingHoursBitmap, selectedDaily?.liveStandingHours)
        } else {
            HealthInsights.activityTotals(rangeDaily).standingHoursAvg
        }
    }
    val totals = remember(rangeDaily) { HealthInsights.activityTotals(rangeDaily) }

    val heroValue = when (range) {
        HealthRange.DAY -> selectedDaily?.steps?.toString() ?: "--"
        else -> totals.stepsAvg?.toString() ?: "--"
    }
    val heroUnit = if (range == HealthRange.DAY) "steps" else "avg steps / day"
    val heroCaption = when {
        range == HealthRange.DAY && selectedDaily == null -> "No activity summary for selected day"
        range == HealthRange.DAY -> buildList {
            selectedDaily?.activeCalories?.let { add("$it kcal active") }
            selectedDaily?.distanceMeters?.let { if (it > 0) add(HealthFormat.formatDistance(it)) }
            selectedDaily?.activeMinutes?.let { if (it > 0) add("$it active min") }
        }.joinToString(" · ").ifEmpty { "watch daily summary" }
        totals.daysWithData == 0 -> "No activity summaries in this range"
        else -> "Total ${totals.stepsTotal} steps across ${totals.daysWithData} measured ${if (totals.daysWithData == 1) "day" else "days"}"
    }
    HeroValue(value = heroValue, unit = heroUnit, caption = heroCaption, accent = AerionColors.TargetGreen)

    if (range == HealthRange.DAY) {
        HealthCard {
            CardSectionLabel("STANDING / BREAKS", trailing = standingCount?.let { "$it hrs" } ?: "--")
            val bitmap = selectedDaily?.standingHoursBitmap
            if (bitmap == null) {
                if (selectedDaily?.liveStandingHours != null) {
                    Text(
                        "Live standing count: ${selectedDaily.liveStandingHours}h today. Hourly standing bars appear after a daily summary with standing history syncs.",
                        color = AerionColors.TextMuted,
                        fontSize = 13.sp
                    )
                } else {
                    Text("No standing-hour history synced for this day yet.", color = AerionColors.TextMuted, fontSize = 13.sp)
                }
            } else {
                HourlyStandingBars(hours = hours, modifier = Modifier.fillMaxWidth())
                Text(
                    "Count ${hours.count { it }} of 24 hours had standing or walking activity recorded by the watch.",
                    color = AerionColors.TextMuted,
                    fontSize = 11.sp
                )
            }
        }
        HealthCard {
            CardSectionLabel("DAY SUMMARY", trailing = "Measured by watch")
            val d = selectedDaily
            StatGrid(
                items = listOf(
                    StatItem(label = "Steps", value = d?.steps?.toString() ?: "--", accent = AerionColors.TargetGreen),
                    StatItem(label = "Active kcal", value = d?.activeCalories?.toString() ?: "--", accent = AerionColors.AboveCoral),
                    StatItem(label = "Total kcal", value = d?.totalCalories?.toString() ?: "--", sub = "active + resting"),
                    StatItem(label = "Distance", value = d?.distanceMeters?.let { HealthFormat.formatDistance(it) } ?: "--"),
                    StatItem(label = "Active minutes", value = d?.activeMinutes?.toString() ?: "--"),
                    StatItem(label = "Standing hours", value = standingCount?.toString() ?: "--", sub = "out of 24h", accent = AerionColors.BelowSky)
                )
            )
        }
        HealthCard {
            CardSectionLabel("LAST 7 DAYS", trailing = "Ending ${dayShortFmt.format(isoToDate(selectedIso))}")
            val isoFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
            val last7 = remember(selectedIso) {
                daysEndingAt(selectedIso, 7).map { iso ->
                    val date = runCatching { isoFmt.parse(iso) }.getOrNull() ?: Date()
                    iso to dayShortFmt.format(date)
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                Text("Day", color = AerionColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("Steps", color = AerionColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("Active kcal", color = AerionColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("Standing", color = AerionColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Text("Distance", color = AerionColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
            }
            last7.forEach { (iso, label) ->
                val d = dailyByDate[iso]
                val standing = HealthInsights.standingHourCount(d?.standingHoursBitmap, d?.liveStandingHours)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text(label, color = AerionColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
                    Text(d?.steps?.toString() ?: "--", color = AerionColors.TargetGreen, fontSize = 11.sp, modifier = Modifier.weight(1f))
                    Text(d?.activeCalories?.toString() ?: "--", color = AerionColors.AboveCoral, fontSize = 11.sp, modifier = Modifier.weight(1f))
                    Text(standing?.let { "${it}h" } ?: "--", color = AerionColors.BelowSky, fontSize = 11.sp, modifier = Modifier.weight(1f))
                    val distanceText = d?.distanceMeters?.takeIf { it > 0 }?.let { dist -> String.format(Locale.US, "%.1f km", dist / 1000.0) } ?: "--"
                    Text(distanceText, color = AerionColors.TextMuted, fontSize = 11.sp, modifier = Modifier.weight(1f))
                }
            }
            Text(
                "Steps, active calories and standing are watch measurements; active calories are separate from ride kcal* estimates.",
                color = AerionColors.TextMuted,
                fontSize = 10.sp
            )
        }
    } else {
        HealthCard {
            CardSectionLabel("STEPS PER DAY", trailing = "measured by watch")
            val stepBars = remember(range, rangeIsoDays, rangeDaily) {
                rowsForRange(rangeIsoDays, range, dailyByDate) { iso, d ->
                    val steps = d?.steps
                    DayBar(label = dayShortFmt.format(isoToDate(iso)), min = steps, max = steps, avg = steps)
                }
            }
            DayBarChart(
                bars = stepBars,
                color = AerionColors.TargetGreen,
                spanFromZero = true
            )
        }
        HealthCard {
            CardSectionLabel("STANDING PER DAY", trailing = "avg ${totals.standingHoursAvg ?: "--"} hrs")
            val standingBars = remember(range, rangeIsoDays, rangeDaily) {
                rowsForRange(rangeIsoDays, range, dailyByDate) { iso, d ->
                    val h = HealthInsights.standingHourCount(d?.standingHoursBitmap, d?.liveStandingHours)
                    DayBar(label = dayShortFmt.format(isoToDate(iso)), min = h, max = h, avg = h)
                }
            }
            DayBarChart(
                bars = standingBars,
                color = AerionColors.BelowSky,
                spanFromZero = true
            )
        }
        HealthCard {
            CardSectionLabel("${range.title.uppercase(Locale.getDefault())} TOTALS", trailing = "${totals.daysWithData} measured days")
            StatGrid(
                items = listOf(
                    StatItem(label = "Avg steps / day", value = totals.stepsAvg?.toString() ?: "--", accent = AerionColors.TargetGreen),
                    StatItem(label = "Total steps", value = totals.stepsTotal.toString()),
                    StatItem(label = "Avg active kcal / day", value = totals.activeKcalAvg?.toString() ?: "--", accent = AerionColors.AboveCoral),
                    StatItem(label = "Total active kcal", value = totals.activeKcalTotal.toString()),
                    StatItem(label = "Distance total", value = if (totals.distanceMetersTotal > 0) "%.2f km".format(totals.distanceMetersTotal / 1000.0) else "--"),
                    StatItem(label = "Active minutes", value = totals.activeMinutesTotal.toString()),
                    StatItem(label = "Avg standing / day", value = totals.standingHoursAvg?.let { "$it hrs" } ?: "--", accent = AerionColors.BelowSky),
                    StatItem(label = "Total standing", value = "${totals.standingHoursTotal} hrs")
                )
            )
        }
    }
}

@Composable
private fun StatItemTile(
    label: String,
    value: String,
    sub: String,
    modifier: Modifier = Modifier,
    accent: androidx.compose.ui.graphics.Color = AerionColors.TextPrimary
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(AerionColors.SurfaceElevated)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(label.uppercase(Locale.getDefault()), color = AerionColors.TextMuted, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
        Text(value, color = accent, fontSize = 18.sp, fontWeight = FontWeight.Bold, style = TextStyle(fontFeatureSettings = "tnum"))
        Text(sub, color = AerionColors.TextMuted, fontSize = 10.sp)
    }
}

// ---- Shared date helpers ----

private fun isoToDate(iso: String): Date =
    runCatching { SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(iso) }.getOrNull() ?: Date()

private fun daysEndingAt(selectedIso: String, count: Int): List<String> {
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val parsed = runCatching { fmt.parse(selectedIso) }.getOrNull() ?: Date()
    val cal = Calendar.getInstance().apply {
        time = parsed
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val out = ArrayList<String>()
    for (offset in count - 1 downTo 0) {
        val c = cal.clone() as Calendar
        c.add(Calendar.DAY_OF_YEAR, -offset)
        out.add(fmt.format(c.time))
    }
    return out
}

private fun dayBoundsForIso(dateIso: String): Pair<Long, Long> {
    val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
    val parsed = runCatching { fmt.parse(dateIso) }.getOrNull() ?: Date()
    val cal = Calendar.getInstance().apply {
        time = parsed
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val start = cal.timeInMillis
    cal.add(Calendar.DAY_OF_YEAR, 1)
    return start to (cal.timeInMillis - 1)
}

private inline fun rowsForRange(
    rangeIsoDays: List<String>,
    range: HealthRange,
    dailyByDate: Map<String, DailyHealth>,
    crossinline builder: (String, DailyHealth?) -> DayBar
): List<DayBar> {
    val days = if (range == HealthRange.DAY) rangeIsoDays.takeLast(1) else rangeIsoDays
    return days.map { iso -> builder(iso, dailyByDate[iso]) }
}

private fun rangeSubtitleOrNull(@Suppress("UNUSED_PARAMETER") selectedIso: String, @Suppress("UNUSED_PARAMETER") range: HealthRange): String? = null
