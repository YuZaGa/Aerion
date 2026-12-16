package app.aerion.ui.health

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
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
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.ble.HealthSyncState
import app.aerion.ble.LiveWatchStats
import app.aerion.data.DailyHealth
import app.aerion.data.HealthDashboardState
import app.aerion.data.HealthFormat
import app.aerion.data.HealthSample
import app.aerion.data.ManualSample
import app.aerion.data.ManualSampleType
import app.aerion.data.SleepSession
import app.aerion.data.SleepStageSample
import app.aerion.ui.components.AerionScrollPage
import app.aerion.ui.theme.AerionColors
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private data class HealthDay(val iso: String, val label: String, val fullLabel: String)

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
    onSync: () -> Unit,
    loadDaySamples: (String) -> List<HealthSample>
) {
    val dayKeyFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    val dayShortFmt = remember { SimpleDateFormat("EEE d", Locale.getDefault()) }
    val dayFullFmt = remember { SimpleDateFormat("EEEE, MMM d", Locale.getDefault()) }
    val clockFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val todayIso = remember { dayKeyFmt.format(Date()) }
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
    val selectedDay = last7.firstOrNull { it.iso == selectedIso } ?: last7.first()
    val selectedSamples = remember(selectedIso, health, todayIso) {
        if (selectedIso == todayIso) health.todaySamples else loadDaySamples(selectedIso)
    }
    val dailyByDate = remember(health.recentDays) { health.recentDays.associateBy { it.dateIso } }
    val sleepByDate = remember(health.recentSleep) { health.recentSleep.associateBy { it.dateIso } }
    val selectedDaily = dailyByDate[selectedIso]
    val today = health.today
    val lastSleep = health.lastSleep
    val hasAnyHealth = health.today != null || health.recentDays.isNotEmpty() ||
        health.lastSleep != null || health.todaySamples.isNotEmpty() ||
        health.recentManualSamples.isNotEmpty()

    AerionScrollPage {
        Text("Health", color = AerionColors.TextPrimary, fontSize = 32.sp, fontWeight = FontWeight.Bold)
        Text(
            "Watch measurements & history — sleep, heart rate, calories, stress, SpO2 and steps",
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

        // Today's vitals
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("TODAY · ${dayFullFmt.format(Date()).uppercase(Locale.getDefault())}", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                    Text("Measured by watch", color = AerionColors.TargetGreen, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VitalTile(
                        "RESTING HR",
                        today?.restingHr?.let { "$it bpm" } ?: "--",
                        if (today?.restingHr != null) "lowest daily" else "no summary",
                        AerionColors.TargetGreen,
                        Modifier.weight(1f)
                    )
                    VitalTile(
                        "SLEEP",
                        HealthFormat.formatMinutes(lastSleep?.totalMinutes),
                        lastSleep?.efficiencyPercent?.let { "$it% · ${HealthFormat.sleepQualityLabel(it)}" } ?: "no sleep file",
                        AerionColors.SleepIndigo,
                        Modifier.weight(1f)
                    )
                    VitalTile(
                        "STRESS",
                        today?.stressAvg?.let { "$it" } ?: "--",
                        today?.stressAvg?.let { HealthFormat.stressLabel(it) } ?: "no data",
                        AerionColors.LoadAmber,
                        Modifier.weight(1f)
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    VitalTile(
                        "SPO2",
                        today?.spo2Avg?.let { "$it%" } ?: "--",
                        today?.spo2Min?.let { "min $it%" } ?: "no data",
                        AerionColors.BelowSky,
                        Modifier.weight(1f)
                    )
                    VitalTile(
                        "ACTIVE KCAL",
                        (today?.activeCalories ?: today?.liveCalories)?.let { "$it" } ?: "--",
                        today?.totalCalories?.let { "total $it kcal" }
                            ?: today?.liveCalories?.let { "live $it kcal" }
                            ?: "active energy",
                        AerionColors.AboveCoral,
                        Modifier.weight(1f)
                    )
                    VitalTile(
                        "STEPS",
                        today?.steps?.let { "$it" } ?: "--",
                        when {
                            today?.steps == null -> "no data"
                            (today.distanceMeters ?: 0) > 0 -> HealthFormat.formatDistance(today.distanceMeters)
                            else -> "measured today"
                        },
                        AerionColors.TextPrimary,
                        Modifier.weight(1f)
                    )
                }
                val standingHours = today?.standingHoursBitmap?.let { Integer.bitCount(it) }
                val hasRecoveryData = today != null && (
                    today.recoveryHours != null || today.trainingLoadDay != null ||
                        today.trainingLoadWeek != null || today.trainingLoadLevel != null ||
                        today.vitalityCurrent != null || standingHours != null || today.liveStandingHours != null
                    )
                if (hasRecoveryData) {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        VitalTile(
                            "RECOVERY",
                            today?.recoveryHours?.let { "${it}h" } ?: "--",
                            "post-exercise",
                            AerionColors.TargetGreen,
                            Modifier.weight(1f)
                        )
                        VitalTile(
                            "TRAINING LOAD",
                            today?.trainingLoadDay?.toString() ?: "--",
                            "week ${today?.trainingLoadWeek ?: "--"} · level ${today?.trainingLoadLevel ?: "--"}",
                            AerionColors.LoadAmber,
                            Modifier.weight(1f)
                        )
                        VitalTile(
                            "VITALITY",
                            today?.vitalityCurrent?.toString() ?: "--",
                            "L${today?.vitalityLight ?: 0} · M${today?.vitalityModerate ?: 0} · H${today?.vitalityHigh ?: 0}",
                            AerionColors.SleepIndigo,
                            Modifier.weight(1f)
                        )
                        VitalTile(
                            "STANDING",
                            (standingHours ?: today?.liveStandingHours)?.let { "${it}h" } ?: "--",
                            "today",
                            AerionColors.BelowSky,
                            Modifier.weight(1f)
                        )
                    }
                }
                if (today == null) {
                    Text("No daily summary synced for today yet. Background HR, sleep and activity come from watch sync.", color = AerionColors.TextMuted, fontSize = 12.sp)
                }
            }
        }

        // Heart rate history
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("HEART RATE HISTORY", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                    Text(selectedDay.fullLabel, color = AerionColors.TextMuted, fontSize = 11.sp)
                }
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
                val hrPoints = remember(selectedSamples) {
                    selectedSamples.mapNotNull { s -> s.heartRate?.takeIf { it in 25..240 }?.let { s.timestampMs to it } }
                }
                if (hrPoints.isEmpty()) {
                    Text("No 1-minute heart-rate samples for this day yet.", color = AerionColors.TextMuted, fontSize = 13.sp)
                } else {
                    val minHr = hrPoints.minOf { it.second }
                    val maxHr = hrPoints.maxOf { it.second }
                    val avgHr = hrPoints.map { it.second }.average().toInt()
                    Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                        HealthStat("Min", "$minHr bpm")
                        HealthStat("Avg", "$avgHr bpm")
                        HealthStat("Max", "$maxHr bpm")
                        selectedDaily?.restingHr?.let { HealthStat("Resting", "$it bpm") }
                    }
                    HealthLineChart(
                        points = hrPoints,
                        color = AerionColors.TargetGreen,
                        modifier = Modifier.fillMaxWidth().height(140.dp)
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(clockFmt.format(Date(hrPoints.first().first)), color = AerionColors.TextMuted, fontSize = 10.sp)
                        Text("Measured background HR · 1-min samples", color = AerionColors.TextMuted, fontSize = 10.sp)
                        Text(clockFmt.format(Date(hrPoints.last().first)), color = AerionColors.TextMuted, fontSize = 10.sp)
                    }
                }
            }
        }

        // Sleep
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("SLEEP · MOST RECENT", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                    lastSleep?.efficiencyPercent?.let {
                        Text("${it}% efficiency · ${HealthFormat.sleepQualityLabel(it)}", color = AerionColors.SleepIndigo, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
                if (lastSleep == null) {
                    Text("No sleep session synced yet. Sleep files arrive from the watch during health sync.", color = AerionColors.TextMuted, fontSize = 13.sp)
                } else {
                    Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Text(
                            text = HealthFormat.formatMinutes(lastSleep.totalMinutes),
                            color = AerionColors.TextPrimary,
                            fontSize = 30.sp,
                            fontWeight = FontWeight.Bold,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                        Text(
                            text = "${dayShortFmt.format(Date(lastSleep.endMs))} · ${clockFmt.format(Date(lastSleep.startMs))} → ${clockFmt.format(Date(lastSleep.endMs))}",
                            color = AerionColors.TextMuted,
                            fontSize = 13.sp,
                            modifier = Modifier.padding(bottom = 5.dp)
                        )
                    }
                    val deep = lastSleep.deepMinutes ?: 0
                    val light = lastSleep.lightMinutes ?: 0
                    val rem = lastSleep.remMinutes ?: 0
                    val awake = lastSleep.awakeMinutes ?: 0
                    if (deep + light + rem + awake > 0) {
                        SleepStagesBar(deep, light, rem, awake, Modifier.fillMaxWidth().height(12.dp))
                        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            SleepLegend(AerionColors.SleepIndigo, "Deep ${HealthFormat.formatMinutes(deep)}")
                            SleepLegend(AerionColors.BelowSky, "Light ${HealthFormat.formatMinutes(light)}")
                            SleepLegend(AerionColors.TargetGreen, "REM ${HealthFormat.formatMinutes(rem)}")
                            SleepLegend(AerionColors.LoadAmber, "Awake ${HealthFormat.formatMinutes(awake)}")
                        }
                    }
                    val sleepExtras = buildList {
                        lastSleep.avgSleepingHr?.let {
                            val range = if (lastSleep.minSleepingHr != null && lastSleep.maxSleepingHr != null) {
                                " (${lastSleep.minSleepingHr}–${lastSleep.maxSleepingHr})"
                            } else ""
                            add("Sleep HR $it bpm$range")
                        }
                        lastSleep.spo2Avg?.let { add("SpO2 $it%") }
                        lastSleep.avgRespiratoryRate?.let { add("Breathing $it/min") }
                        lastSleep.hrvRmssdMs?.let { add("HRV ${"%.0f".format(it)} ms") }
                        lastSleep.snoreAvg?.let { if (it > 0f) add("Snore ${"%.2f".format(it)}") }
                        lastSleep.sleepQuality?.let { add("Quality $it") }
                        lastSleep.wakeUps?.let { if (it > 0) add("Wake-ups $it") }
                    }
                    if (sleepExtras.isNotEmpty()) {
                        Text(
                            text = sleepExtras.joinToString(" · "),
                            color = AerionColors.TextMuted,
                            fontSize = 11.sp,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }
                    val validStages = health.latestSleepStages.filter {
                        it.timestampMs in lastSleep.startMs..lastSleep.endMs
                    }
                    if (validStages.size >= 2) {
                        Text("STAGE TIMELINE", color = AerionColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
                        SleepStageTimeline(
                            stages = validStages,
                            startMs = lastSleep.startMs,
                            endMs = lastSleep.endMs,
                            modifier = Modifier.fillMaxWidth().height(10.dp)
                        )
                    }
                    if (health.recentSleep.size >= 2) {
                        Text("RECENT NIGHTS", color = AerionColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp)
                        SleepBars(
                            sleep = health.recentSleep.take(7).sortedBy { it.startMs },
                            clockFmt = clockFmt,
                            modifier = Modifier.fillMaxWidth()
                        )
                    }
                }
            }
        }

        // Stress / SpO2 trend
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("STRESS & SPO2 · ${selectedDay.fullLabel.uppercase(Locale.getDefault())}", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                val stressPoints = remember(selectedSamples) {
                    selectedSamples.mapNotNull { s -> s.stress?.takeIf { it in 1..100 && it != 255 }?.let { s.timestampMs to it } }
                }
                val daily = selectedDaily
                Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
                    HealthStat("Stress Avg", daily?.stressAvg?.let { "$it · ${HealthFormat.stressLabel(it)}" } ?: "--")
                    daily?.stressMax?.let { HealthStat("Max", "$it") }
                    daily?.spo2Avg?.let { HealthStat("SpO2 Avg", "$it%") }
                    daily?.spo2Min?.let { HealthStat("SpO2 Min", "$it%") }
                }
                if (stressPoints.isEmpty()) {
                    Text("No minute-level stress samples for this day yet.", color = AerionColors.TextMuted, fontSize = 13.sp)
                } else {
                    HealthLineChart(
                        points = stressPoints,
                        color = AerionColors.LoadAmber,
                        modifier = Modifier.fillMaxWidth().height(110.dp)
                    )
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                        Text(clockFmt.format(Date(stressPoints.first().first)), color = AerionColors.TextMuted, fontSize = 10.sp)
                        Text("Stress index (0–100)", color = AerionColors.TextMuted, fontSize = 10.sp)
                        Text(clockFmt.format(Date(stressPoints.last().first)), color = AerionColors.TextMuted, fontSize = 10.sp)
                    }
                }
            }
        }

        // 7-day activity & calories table
        Card(
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("ACTIVITY & CALORIES · LAST 7 DAYS", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Text("Day", color = AerionColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(0.9f))
                    Text("Steps", color = AerionColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                    Text("Active kcal", color = AerionColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                    Text("Stress", color = AerionColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.weight(0.8f))
                    Text("Sleep", color = AerionColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                }
                last7.forEach { day ->
                    val d: DailyHealth? = dailyByDate[day.iso]
                    val sl: SleepSession? = sleepByDate[day.iso]
                    Row(Modifier.fillMaxWidth().padding(vertical = 2.dp), verticalAlignment = Alignment.CenterVertically) {
                        Text(day.label, color = AerionColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1, modifier = Modifier.weight(0.9f))
                        Text(d?.steps?.toString() ?: "--", color = AerionColors.TextMuted, fontSize = 11.sp, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                        Text(d?.activeCalories?.toString() ?: "--", color = AerionColors.AboveCoral, fontSize = 11.sp, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                        Text(d?.stressAvg?.toString() ?: "--", color = AerionColors.LoadAmber, fontSize = 11.sp, textAlign = TextAlign.End, modifier = Modifier.weight(0.8f))
                        Text(HealthFormat.formatMinutes(sl?.totalMinutes), color = AerionColors.SleepIndigo, fontSize = 11.sp, textAlign = TextAlign.End, modifier = Modifier.weight(1f))
                    }
                }
                Text(
                    "Resting HR, stress and sleep are watch measurements; active calories are watch-active energy, separate from ride kcal* estimates.",
                    color = AerionColors.TextMuted,
                    fontSize = 11.sp
                )
            }
        }

        // Manual spot checks
        val spotChecks = remember(health.recentManualSamples) {
            health.recentManualSamples.filter { it.typeCode in 1..4 }.take(14)
        }
        if (spotChecks.isNotEmpty()) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("MANUAL SPOT CHECKS", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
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
        }

        if (!hasAnyHealth) {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(24.dp),
                colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
            ) {
                Text(
                    "Once your watch syncs, this screen shows measured sleep stages, resting HR, 1-minute HR history, stress, SpO2, steps and calories. Until then, only ride sessions are available in Rides/Trends.",
                    color = AerionColors.TextMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(18.dp)
                )
            }
        }
    }
}

@Composable
private fun VitalTile(
    label: String,
    value: String,
    sub: String,
    accent: Color,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(16.dp))
            .background(AerionColors.SurfaceElevated)
            .padding(horizontal = 10.dp, vertical = 9.dp),
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(label, color = AerionColors.TextMuted, fontSize = 8.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.5.sp, maxLines = 1)
        Text(
            value,
            color = accent,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            style = TextStyle(fontFeatureSettings = "tnum")
        )
        Text(sub, color = AerionColors.TextMuted, fontSize = 9.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
    }
}

@Composable
private fun HealthStat(label: String, value: String) {
    Column(verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(label, color = AerionColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold)
        Text(value, color = AerionColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, style = TextStyle(fontFeatureSettings = "tnum"))
    }
}

@Composable
private fun HealthLineChart(
    points: List<Pair<Long, Int>>,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        if (points.size < 2) {
            val y = size.height / 2f
            drawLine(color.copy(alpha = 0.3f), Offset(0f, y), Offset(size.width, y), 2f)
            return@Canvas
        }
        val minY = (points.minOf { it.second } - 5).coerceAtLeast(0)
        val maxY = (points.maxOf { it.second } + 5).coerceAtLeast(minY + 10)
        val rangeY = (maxY - minY).coerceAtLeast(1).toFloat()
        val minX = points.first().first
        val maxX = points.last().first
        val rangeX = (maxX - minX).coerceAtLeast(1L)

        fun yFor(v: Int): Float = size.height * (1f - (v - minY) / rangeY)
        fun xFor(t: Long): Float = size.width * ((t - minX).toFloat() / rangeX.toFloat()).coerceIn(0f, 1f)

        for (i in 1..2) {
            val gy = size.height * i / 3f
            drawLine(AerionColors.CardBorder.copy(alpha = 0.5f), Offset(0f, gy), Offset(size.width, gy), 1f)
        }

        val path = Path()
        points.forEachIndexed { idx, (ts, v) ->
            val x = xFor(ts)
            val y = yFor(v)
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        val fill = Path().apply {
            addPath(path)
            lineTo(size.width, size.height)
            lineTo(0f, size.height)
            close()
        }
        drawPath(
            fill,
            Brush.verticalGradient(listOf(color.copy(alpha = 0.20f), Color.Transparent))
        )
        drawPath(path, color, style = Stroke(width = 4f, cap = StrokeCap.Round))
        val last = points.last()
        val dot = Offset(xFor(last.first), yFor(last.second))
        drawCircle(color.copy(alpha = 0.28f), 10f, dot)
        drawCircle(color, 5f, dot)
    }
}

@Composable
private fun SleepStagesBar(deep: Int, light: Int, rem: Int, awake: Int, modifier: Modifier = Modifier) {
    val total = deep + light + rem + awake
    if (total <= 0) return
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(AerionColors.SurfaceElevated),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (deep > 0) Box(Modifier.weight(deep.toFloat()).fillMaxHeight().background(AerionColors.SleepIndigo))
        if (light > 0) Box(Modifier.weight(light.toFloat()).fillMaxHeight().background(AerionColors.BelowSky))
        if (rem > 0) Box(Modifier.weight(rem.toFloat()).fillMaxHeight().background(AerionColors.TargetGreen))
        if (awake > 0) Box(Modifier.weight(awake.toFloat()).fillMaxHeight().background(AerionColors.LoadAmber))
    }
}

@Composable
private fun SleepStageTimeline(
    stages: List<SleepStageSample>,
    startMs: Long,
    endMs: Long,
    modifier: Modifier = Modifier
) {
    val sorted = stages.sortedBy { it.timestampMs }
    val segments = ArrayList<Pair<Long, Color>>()
    sorted.forEachIndexed { idx, stage ->
        val next = sorted.getOrNull(idx + 1)?.timestampMs ?: endMs
        val dur = (next - stage.timestampMs).coerceAtLeast(60_000L)
        val color = when (stage.stage) {
            2 -> AerionColors.SleepIndigo
            3 -> AerionColors.BelowSky
            4 -> AerionColors.TargetGreen
            5 -> AerionColors.LoadAmber
            else -> AerionColors.TextMuted
        }
        segments.add(dur to color)
    }
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(6.dp))
            .background(AerionColors.SurfaceElevated)
    ) {
        segments.forEach { (dur, color) ->
            Box(
                modifier = Modifier
                    .weight(dur.toFloat())
                    .fillMaxHeight()
                    .background(color)
            )
        }
    }
}

@Composable
private fun SleepLegend(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Text(label, color = AerionColors.TextMuted, fontSize = 10.sp)
    }
}

@Composable
private fun SleepBars(
    sleep: List<SleepSession>,
    clockFmt: SimpleDateFormat,
    modifier: Modifier = Modifier
) {
    if (sleep.isEmpty()) return
    val maxMin = sleep.maxOf { it.totalMinutes }.coerceAtLeast(60)
    val dayFmt = SimpleDateFormat("EEE", Locale.getDefault())
    Row(
        modifier = modifier.height(92.dp),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        sleep.forEach { session ->
            val frac = (session.totalMinutes.toFloat() / maxMin).coerceIn(0.06f, 1f)
            Column(
                modifier = Modifier.weight(1f).fillMaxHeight(),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.Bottom
            ) {
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    contentAlignment = Alignment.BottomCenter
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.55f)
                            .fillMaxHeight(frac)
                            .clip(RoundedCornerShape(topStart = 4.dp, topEnd = 4.dp))
                            .background(AerionColors.SleepIndigo)
                    )
                }
                Spacer(Modifier.height(3.dp))
                Text(dayFmt.format(Date(session.endMs)), color = AerionColors.TextMuted, fontSize = 9.sp, maxLines = 1)
            }
        }
    }
}
