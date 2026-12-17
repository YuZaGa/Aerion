package app.aerion.ui.health

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.ble.HealthSyncState
import app.aerion.ble.LiveWatchStats
import app.aerion.data.DailyHealth
import app.aerion.data.HealthDashboardState
import app.aerion.data.HealthFormat
import app.aerion.data.HealthInsights
import app.aerion.data.HealthSample
import app.aerion.data.ManualSampleType
import app.aerion.data.SleepSession
import app.aerion.data.StressCategory
import app.aerion.ui.components.AerionScrollPage
import app.aerion.ui.theme.AerionColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private data class HealthDay(val iso: String, val label: String, val fullLabel: String)

private val stressCategoryColors = mapOf(
    StressCategory.RELAXED to AerionColors.TargetGreen,
    StressCategory.MILD to AerionColors.BelowSky,
    StressCategory.MODERATE to AerionColors.LoadAmber,
    StressCategory.SEVERE to AerionColors.AboveCoral
)

@Composable
fun HealthScreen(
    health: HealthDashboardState,
    syncState: HealthSyncState,
    isConnected: Boolean,
    connectionStatus: String,
    batteryPercent: Int? = null,
    watchCharging: Boolean? = null,
    watchWorn: Boolean? = null,
    watchSleeping: Boolean? = null,
    liveStats: LiveWatchStats? = null,
    insights: List<String> = emptyList(),
    onSync: () -> Unit,
    loadDaySamples: (String) -> List<HealthSample>,
    loadRangeSamples: (Long, Long) -> List<HealthSample> = { _, _ -> emptyList() },
    loadSleepStages: (Long) -> List<app.aerion.data.SleepStageSample> = { emptyList() }
) {
    val dayKeyFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    val dayShortFmt = remember { SimpleDateFormat("EEE d", Locale.getDefault()) }
    val dayFullFmt = remember { SimpleDateFormat("EEEE, MMM d", Locale.getDefault()) }
    val clockFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val todayIso = remember { dayKeyFmt.format(Date()) }
    val oldestIso = remember(todayIso) {
        val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -29) }
        dayKeyFmt.format(cal.time)
    }
    val last7 = remember(todayIso) {
        (0..6).map { daysAgo ->
            val cal = Calendar.getInstance().apply { add(Calendar.DAY_OF_YEAR, -daysAgo) }
            val date = cal.time
            val iso = dayKeyFmt.format(date)
            HealthDay(
                iso = iso,
                label = if (daysAgo == 0) "Today" else dayShortFmt.format(date),
                fullLabel = dayFullFmt.format(date)
            )
        }
    }
    var selectedIso by remember { mutableStateOf(todayIso) }
    var selectedMetric by remember { mutableStateOf<HealthMetric?>(null) }
    val selectedDay = last7.firstOrNull { it.iso == selectedIso }
        ?: last7.first().copy(iso = selectedIso, label = dayShortFmt.format(runCatching { dayKeyFmt.parse(selectedIso) }.getOrNull() ?: Date()), fullLabel = dayFullFmt.format(runCatching { dayKeyFmt.parse(selectedIso) }.getOrNull() ?: Date()))
    val selectedSamples by produceState<List<HealthSample>>(
        initialValue = if (selectedIso == todayIso) health.todaySamples else emptyList(),
        key1 = selectedIso,
        key2 = health,
        key3 = todayIso
    ) {
        value = if (selectedIso == todayIso) {
            health.todaySamples
        } else {
            withContext(Dispatchers.IO) { loadDaySamples(selectedIso) }
        }
    }
    val dailyByDate = remember(health.recentDays) { health.recentDays.associateBy { it.dateIso } }
    val sleepSessionsByDate = remember(health.recentSleep) {
        HealthInsights.sleepSessionsByDate(health.recentSleep)
    }
    val sleepByDate = remember(sleepSessionsByDate) {
        sleepSessionsByDate.mapValues { (dateIso, list) ->
            HealthInsights.combineSleepSessions(dateIso, list) ?: list.first()
        }
    }
    val selectedDaily = dailyByDate[selectedIso]
    val selectedNight = sleepByDate[selectedIso]
    val selectedSleepSessions = sleepSessionsByDate[selectedIso].orEmpty()
    val hasAnyHealth = health.today != null || health.recentDays.isNotEmpty() ||
        health.lastSleep != null || health.todaySamples.isNotEmpty() ||
        health.recentManualSamples.isNotEmpty()

    BackHandler(enabled = selectedMetric != null) { selectedMetric = null }

    val metric = selectedMetric
    if (metric != null) {
        HealthMetricDetail(
            metric = metric,
            health = health,
            selectedIso = selectedIso,
            loadSamples = loadDaySamples,
            loadRangeSamples = loadRangeSamples,
            loadSleepStages = loadSleepStages,
            onShiftDay = { delta ->
                val cal = Calendar.getInstance().apply {
                    time = runCatching { dayKeyFmt.parse(selectedIso) }.getOrNull() ?: Date()
                    add(Calendar.DAY_OF_YEAR, delta)
                }
                val shifted = dayKeyFmt.format(cal.time)
                if (shifted in oldestIso..todayIso) selectedIso = shifted
            },
            onBack = { selectedMetric = null }
        )
        return
    }

    AerionScrollPage {
        Text("Health", color = AerionColors.TextPrimary, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Text(
            "Watch measurements & history — tap any metric for day, week and month detail",
            color = AerionColors.TextMuted,
            fontSize = 14.sp
        )

        // Sync status + action
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(18.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    Text("WATCH HEALTH SYNC", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                    val statusText = when {
                        syncState.syncing -> syncState.lastMessage ?: "Syncing watch health data…"
                        isConnected -> syncState.lastMessage ?: if (hasAnyHealth) "Connected · tap Sync to refresh" else "Connected · no health data synced yet"
                        else -> "Watch disconnected · $connectionStatus"
                    }
                    Text(
                        text = statusText,
                        color = if (syncState.syncing) AerionColors.LoadAmber else AerionColors.TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Medium
                    )
                    val liveSummary = buildList {
                        batteryPercent?.let {
                            add("Battery $it%" + if (watchCharging == true) " ⚡" else "")
                        }
                        watchWorn?.let { add(if (it) "On wrist" else "Off wrist") }
                        watchSleeping?.let { if (it) add("Sleeping detected") }
                        if (isConnected && liveStats != null) {
                            add(
                                "Live ${liveStats.heartRate} bpm · ${liveStats.steps} steps · " +
                                    "${liveStats.calories} kcal · ${liveStats.standingHours}h standing"
                            )
                        }
                    }.joinToString(" · ")
                    if (liveSummary.isNotEmpty()) {
                        Text(
                            text = liveSummary,
                            color = AerionColors.BelowSky,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                    Text(
                        text = "Reads ACTIVITY_DAILY, sleep files and manual spot checks from the watch.",
                        color = AerionColors.TextMuted,
                        fontSize = 11.sp
                    )
                }
                Button(
                    onClick = onSync,
                    enabled = !syncState.syncing,
                    shape = RoundedCornerShape(20.dp),
                    colors = ButtonDefaults.buttonColors(
                        containerColor = AerionColors.TargetGreen,
                        contentColor = AerionColors.Background
                    )
                ) {
                    Text(
                        when {
                            syncState.syncing -> "Syncing…"
                            isConnected -> "Sync Now"
                            else -> "Connect"
                        },
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }

        // Single day selector controlling every metric on this dashboard.
        HealthCard {
            CardSectionLabel("SELECTED DAY · MEASURED BY WATCH", trailing = selectedDay.fullLabel)
            Row(
                modifier = Modifier.fillMaxWidth().horizontalScroll(rememberScrollState()),
                horizontalArrangement = Arrangement.spacedBy(6.dp)
            ) {
                last7.forEach { day ->
                    val active = day.iso == selectedIso
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(if (active) AerionColors.TargetGreen else AerionColors.SurfaceElevated)
                            .clickable { selectedIso = day.iso }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = day.label,
                            color = if (active) AerionColors.Background else AerionColors.TextMuted,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        val hrPoints = remember(selectedSamples) {
            selectedSamples.mapNotNull { s ->
                s.heartRate?.takeIf { it in 25..240 }?.let { s.timestampMs to it }
            }
        }
        val hrSampleStats = remember(hrPoints) { HealthInsights.hrStatsFromSamples(selectedSamples) }
        val hrAvg = hrSampleStats.avg ?: selectedDaily?.avgHr
        val hrMin = hrSampleStats.min ?: selectedDaily?.minHr
        val hrMax = hrSampleStats.max ?: selectedDaily?.maxHr
        val stressValues = remember(selectedSamples) {
            selectedSamples.mapNotNull { it.stress?.takeIf { s -> s in 1..100 } }
        }
        val stressAvg = stressValues.takeIf { it.isNotEmpty() }?.average()?.toInt() ?: selectedDaily?.stressAvg
        val stressDistribution = remember(selectedSamples) { HealthInsights.stressDistribution(selectedSamples) }
        val spo2SampleStats = remember(selectedSamples) { HealthInsights.spo2StatsFromSamples(selectedSamples) }
        val spo2Avg = spo2SampleStats.avg ?: selectedDaily?.spo2Avg
        val spo2Min = spo2SampleStats.min ?: selectedDaily?.spo2Min
        val spo2Max = spo2SampleStats.max ?: selectedDaily?.spo2Max
        val spo2Points = remember(selectedSamples) {
            selectedSamples.mapNotNull { s -> s.spo2?.takeIf { it in 70..100 }?.let { s.timestampMs to it } }
        }

        if (insights.isNotEmpty()) {
            HealthCard {
                CardSectionLabel("LOCAL INSIGHTS · DETERMINISTIC", trailing = "No AI / offline")
                insights.forEach { insight ->
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Text("•", color = AerionColors.TargetGreen, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                        Text(insight, color = AerionColors.TextPrimary, fontSize = 13.sp)
                    }
                }
                Text(
                    "Computed on-device from measured watch and ride data. Not medical advice.",
                    color = AerionColors.TextMuted,
                    fontSize = 10.sp
                )
            }
        }

        // Metric cards (tap to open day/week/month detail)
        BoxWithConstraints(Modifier.fillMaxWidth()) {
            val columns = when {
                maxWidth >= 900.dp -> 5
                maxWidth >= 600.dp -> 3
                else -> 2
            }
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                listOf(
                    HealthMetric.HEART_RATE,
                    HealthMetric.SLEEP,
                    HealthMetric.STRESS,
                    HealthMetric.SPO2,
                    HealthMetric.ACTIVITY
                ).chunked(columns).forEach { rowMetrics ->
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        rowMetrics.forEach { cardMetric ->
                            when (cardMetric) {
                                HealthMetric.HEART_RATE -> MetricCard(
                                    label = "HEART RATE",
                                    value = hrAvg?.let { "$it" } ?: "--",
                                    unit = "bpm",
                                    sub = when {
                                        hrMin != null && hrMax != null -> "range $hrMin–$hrMax · resting ${selectedDaily?.restingHr ?: "--"}"
                                        selectedDaily?.restingHr != null -> "resting ${selectedDaily?.restingHr} bpm"
                                        else -> "no HR data for day"
                                    },
                                    accent = AerionColors.TargetGreen,
                                    modifier = Modifier.weight(1f),
                                    onClick = { selectedMetric = HealthMetric.HEART_RATE }
                                ) {
                                    MiniSparkline(
                                        points = hrPoints.takeLast(60),
                                        color = AerionColors.TargetGreen,
                                        modifier = Modifier.fillMaxWidth().height(32.dp)
                                    )
                                }
                                HealthMetric.SLEEP -> MetricCard(
                                    label = "SLEEP",
                                    value = HealthFormat.formatMinutes(selectedNight?.totalMinutes),
                                    unit = "",
                                    sub = selectedNight?.let {
                                        val inBed = HealthFormat.formatMinutesOrZero(it.inBedMinutes)
                                        val awake = HealthFormat.formatMinutesOrZero(it.awakeMinutes)
                                        if (selectedSleepSessions.size > 1) {
                                            val naps = selectedSleepSessions.size - 1
                                            "Night + $naps nap${if (naps == 1) "" else "s"} · $inBed in bed · $awake awake"
                                        } else {
                                            "${clockFmt.format(Date(it.startMs))} → ${clockFmt.format(Date(it.endMs))} · $inBed in bed · $awake awake"
                                        }
                                    } ?: "no sleep for selected day",
                                    accent = AerionColors.SleepIndigo,
                                    modifier = Modifier.weight(1f),
                                    onClick = { selectedMetric = HealthMetric.SLEEP }
                                ) {
                                    MiniSleepStageBar(session = selectedNight, modifier = Modifier.fillMaxWidth())
                                }
                                HealthMetric.STRESS -> MetricCard(
                                    label = "STRESS",
                                    value = stressAvg?.toString() ?: "--",
                                    unit = "/ 100",
                                    sub = buildList {
                                        stressAvg?.let { add(HealthFormat.stressLabel(it)) }
                                        if (selectedDaily?.stressMin != null && selectedDaily.stressMax != null) {
                                            add("range ${selectedDaily.stressMin}–${selectedDaily.stressMax}")
                                        }
                                    }.joinToString(" · ").ifEmpty { "no stress data for day" },
                                    accent = AerionColors.LoadAmber,
                                    modifier = Modifier.weight(1f),
                                    onClick = { selectedMetric = HealthMetric.STRESS }
                                ) {
                                    MiniDistributionBar(
                                        segments = stressDistribution.map { it.minutes to (stressCategoryColors[it.category] ?: AerionColors.TextMuted) },
                                        modifier = Modifier.fillMaxWidth()
                                    )
                                }
                                HealthMetric.SPO2 -> MetricCard(
                                    label = "SPO2",
                                    value = spo2Avg?.let { "$it%" } ?: "--",
                                    unit = "",
                                    sub = buildList {
                                        spo2Avg?.let { HealthInsights.spo2Status(it)?.let { status -> add(status) } }
                                        if (spo2Min != null && spo2Max != null) add("range $spo2Min–$spo2Max%")
                                    }.joinToString(" · ").ifEmpty { "no SpO2 data for day" },
                                    accent = AerionColors.BelowSky,
                                    modifier = Modifier.weight(1f),
                                    onClick = { selectedMetric = HealthMetric.SPO2 }
                                ) {
                                    MiniSparkline(
                                        points = spo2Points.takeLast(60),
                                        color = AerionColors.BelowSky,
                                        modifier = Modifier.fillMaxWidth().height(32.dp)
                                    )
                                }
                                HealthMetric.ACTIVITY -> MetricCard(
                                    label = "ACTIVITY",
                                    value = selectedDaily?.steps?.let { "$it" } ?: "--",
                                    unit = "steps",
                                    sub = buildList {
                                        selectedDaily?.activeCalories?.let { add("$it kcal active") }
                                        selectedDaily?.distanceMeters?.let { if (it > 0) add(HealthFormat.formatDistance(it)) }
                                        HealthInsights.standingHourCount(selectedDaily?.standingHoursBitmap, selectedDaily?.liveStandingHours)
                                            ?.let { add("${it}h standing") }
                                    }.joinToString(" · ").ifEmpty { "no activity summary for day" },
                                    accent = AerionColors.BelowSky,
                                    modifier = Modifier.weight(1f),
                                    onClick = { selectedMetric = HealthMetric.ACTIVITY }
                                ) {
                                    val weekSteps = remember(selectedIso, health.recentDays) {
                                        last7.sortedBy { it.iso }.map { d -> dailyByDate[d.iso]?.steps }
                                    }
                                    MiniBars(values = weekSteps, color = AerionColors.BelowSky)
                                }
                            }
                        }
                        repeat(columns - rowMetrics.size) { Spacer(Modifier.weight(1f)) }
                    }
                }
            }
        }

        // Health indicators from the selected night's sleep details
        HealthCard {
            CardSectionLabel("HEALTH INDICATORS", trailing = selectedDay.fullLabel)
            val night = selectedNight
            val spo2FromSleep = night?.spo2Avg
            val spo2Value = spo2FromSleep ?: selectedDaily?.spo2Avg
            val spo2MinValue = night?.spo2Min ?: selectedDaily?.spo2Min
            if (night == null && spo2Value == null && spo2MinValue == null) {
                Text(
                    "No sleep file for the selected day. Sleeping HR, SpO2, breathing rate and HRV appear after a sleep sync with these fields.",
                    color = AerionColors.TextMuted,
                    fontSize = 13.sp
                )
            } else {
                val items = buildList {
                    add(
                        StatItem(
                            label = "Avg sleeping HR",
                            value = night?.avgSleepingHr?.let { "$it bpm" } ?: "--",
                            sub = buildList {
                                if (night != null) {
                                    HealthInsights.sleepingHrStatus(night.avgSleepingHr)?.let { add(it) }
                                    if (night.minSleepingHr != null && night.maxSleepingHr != null) {
                                        add("range ${night.minSleepingHr}–${night.maxSleepingHr}")
                                    }
                                }
                            }.joinToString(" · ").ifEmpty { "no sleep HR field" },
                            accent = AerionColors.TargetGreen
                        )
                    )
                    add(
                        StatItem(
                            label = "Average blood oxygen",
                            value = spo2Value?.let { "$it%" } ?: "--",
                            sub = buildList {
                                HealthInsights.spo2Status(spo2Value)?.let { add(it) }
                                if (spo2FromSleep != null) {
                                    night?.spo2Min?.let { add("min $it%") }
                                } else if (spo2Value != null) {
                                    add("daily watch summary")
                                    spo2MinValue?.let { add("min $it%") }
                                }
                            }.joinToString(" · ").ifEmpty { "no SpO2 field" },
                            accent = AerionColors.BelowSky
                        )
                    )
                    night?.avgRespiratoryRate?.let { rate ->
                        add(
                            StatItem(
                                label = "Average breathing rate",
                                value = "$rate /min",
                                sub = HealthInsights.breathingStatus(rate) ?: "watch estimate",
                                accent = AerionColors.SleepIndigo
                            )
                        )
                    }
                    val extraSub = buildList {
                        night?.hrvRmssdMs?.let { add("HRV ${"%.0f".format(it)} ms") }
                        night?.snoreAvg?.let { if (it > 0f) add("Snore ${"%.2f".format(it)}") }
                        night?.wakeUps?.let { add("Wake-ups $it") }
                    }.joinToString(" · ")
                    add(
                        StatItem(
                            label = "Sleep quality",
                            value = night?.sleepQuality?.toString() ?: night?.efficiencyPercent?.let { "$it%" } ?: "--",
                            sub = extraSub.ifEmpty { night?.efficiencyPercent?.let { "$it% efficiency" } ?: "no sleep detail fields" }
                        )
                    )
                }
                StatGrid(items = items)
            }
        }

        // Readiness & load summary from the daily summary, when the watch provides it
        val standingHours = selectedDaily?.let {
            HealthInsights.standingHourCount(it.standingHoursBitmap, it.liveStandingHours)
        }
        val hasRecoveryData = selectedDaily != null && (
            selectedDaily.recoveryHours != null || selectedDaily.trainingLoadDay != null ||
                selectedDaily.trainingLoadWeek != null || selectedDaily.trainingLoadLevel != null ||
                selectedDaily.vitalityCurrent != null || standingHours != null
            )
        if (hasRecoveryData) {
            HealthCard {
                CardSectionLabel("READINESS & LOAD", trailing = "Watch daily summary")
                val d = selectedDaily
                StatGrid(
                    items = listOf(
                        StatItem(
                            label = "Recovery",
                            value = d?.recoveryHours?.let { "${it}h" } ?: "--",
                            sub = "post-exercise",
                            accent = AerionColors.TargetGreen
                        ),
                        StatItem(
                            label = "Training load",
                            value = d?.trainingLoadDay?.toString() ?: "--",
                            sub = "week ${d?.trainingLoadWeek ?: "--"} · level ${d?.trainingLoadLevel ?: "--"}",
                            accent = AerionColors.LoadAmber
                        ),
                        StatItem(
                            label = "Vitality",
                            value = d?.vitalityCurrent?.toString() ?: "--",
                            sub = "L${d?.vitalityLight ?: 0} · M${d?.vitalityModerate ?: 0} · H${d?.vitalityHigh ?: 0}",
                            accent = AerionColors.SleepIndigo
                        ),
                        StatItem(
                            label = "Standing",
                            value = standingHours?.let { "${it}h" } ?: "--",
                            sub = "out of 24h",
                            accent = AerionColors.BelowSky
                        )
                    )
                )
            }
        }

        if (selectedDaily == null && selectedNight == null && selectedSamples.isEmpty()) {
            Text(
                "No health data synced for the selected day yet. Background HR, sleep and activity come from watch sync.",
                color = AerionColors.TextMuted,
                fontSize = 12.sp
            )
        }

        // Manual spot checks
        val spotChecks = remember(health.recentManualSamples) {
            health.recentManualSamples.filter { it.typeCode in 1..4 }.take(14)
        }
        if (spotChecks.isNotEmpty()) {
            HealthCard {
                CardSectionLabel("MANUAL SPOT CHECKS", trailing = "Measured on watch")
                spotChecks.forEach { sample ->
                    val type = sample.type
                    val valueText = when (type) {
                        ManualSampleType.HEART_RATE -> "${sample.value} bpm"
                        ManualSampleType.SPO2 -> "${sample.value}%"
                        ManualSampleType.STRESS -> "${sample.value} /100 · ${HealthFormat.stressLabel(sample.value)}"
                        ManualSampleType.TEMPERATURE -> "%.1f°C".format((sample.value and 0xFFFF) / 100f)
                        else -> sample.value.toString()
                    }
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                        Text(
                            text = type?.label ?: "Sample",
                            color = AerionColors.TextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = valueText,
                            color = AerionColors.TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                        Spacer(Modifier.width(12.dp))
                        Text(
                            text = SimpleDateFormat("MMM d · HH:mm", Locale.getDefault()).format(Date(sample.timestampMs)),
                            color = AerionColors.TextMuted,
                            fontSize = 11.sp
                        )
                    }
                }
            }
        }

        if (!hasAnyHealth) {
            HealthCard {
                Text(
                    "Once your watch syncs, this screen shows measured sleep stages, resting HR, 1-minute HR history, stress, SpO2, steps and calories. Until then, only ride sessions are available in Rides/Trends.",
                    color = AerionColors.TextMuted,
                    fontSize = 13.sp
                )
            }
        }
    }
}

@Composable
private fun MetricCard(
    label: String,
    value: String,
    unit: String,
    sub: String,
    accent: Color,
    modifier: Modifier = Modifier,
    onClick: () -> Unit,
    mini: @Composable () -> Unit
) {
    Card(
        modifier = modifier.height(192.dp).clickable { onClick() },
        shape = RoundedCornerShape(22.dp),
        colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
    ) {
        Column(
            modifier = Modifier.fillMaxSize().padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text(
                    text = label,
                    color = AerionColors.TextMuted,
                    fontSize = 10.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.7.sp,
                    maxLines = 1
                )
                Text("›", color = AerionColors.TextMuted, fontSize = 16.sp, fontWeight = FontWeight.Bold)
            }
            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                Text(
                    text = value,
                    color = accent,
                    fontSize = 23.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
                if (unit.isNotEmpty()) {
                    Text(
                        text = unit,
                        color = AerionColors.TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        modifier = Modifier.padding(bottom = 3.dp)
                    )
                }
            }
            Text(
                text = sub,
                color = AerionColors.TextMuted,
                fontSize = 10.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
            Spacer(Modifier.weight(1f))
            mini()
        }
    }
}

@Composable
private fun MiniBars(values: List<Int?>, color: Color) {
    val maxVal = values.filterNotNull().maxOrNull()?.coerceAtLeast(1) ?: 1
    Row(
        modifier = Modifier.fillMaxWidth().height(32.dp),
        horizontalArrangement = Arrangement.spacedBy(3.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        values.forEach { value ->
            Box(Modifier.weight(1f).fillMaxHeight(), contentAlignment = Alignment.BottomCenter) {
                val frac = if (value == null || value <= 0) 0.12f else (value.toFloat() / maxVal).coerceIn(0.18f, 1f)
                Box(
                    Modifier
                        .fillMaxWidth()
                        .fillMaxHeight(frac)
                        .clip(RoundedCornerShape(topStart = 3.dp, topEnd = 3.dp))
                        .background(if (value == null || value == 0) AerionColors.SurfaceElevated else color)
                )
            }
        }
    }
}
