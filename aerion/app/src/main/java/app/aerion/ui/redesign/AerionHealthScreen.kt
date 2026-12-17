package app.aerion.ui.redesign

import android.app.DatePickerDialog
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.produceState
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.ble.HealthSyncState
import app.aerion.ble.LiveWatchStats
import app.aerion.data.CyclingSession
import app.aerion.data.DailyCheckIn
import app.aerion.data.DailyHealth
import app.aerion.data.HealthDashboardState
import app.aerion.data.HealthFormat
import app.aerion.data.HealthInsights
import app.aerion.data.HealthSample
import app.aerion.data.ManualSample
import app.aerion.data.ManualSampleType
import app.aerion.data.SleepSession
import app.aerion.data.StressCategory
import app.aerion.ui.components.AerionScrollPage
import app.aerion.ui.health.HealthMetric
import app.aerion.ui.health.HealthMetricDetail
import app.aerion.ui.theme.AerionColors
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

private data class DayCell(val iso: String, val weekday: String, val dayOfMonth: String, val hasData: Boolean)

data class HealthDetailRequest(
    val metric: HealthMetric,
    val dateIso: String,
    val token: Long = System.nanoTime()
)

@OptIn(ExperimentalFoundationApi::class)
@Composable
fun AerionHealthScreen(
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
    loadSleepStages: (Long) -> List<app.aerion.data.SleepStageSample> = { emptyList() },
    sessions: List<CyclingSession> = emptyList(),
    todayCheckIn: DailyCheckIn? = null,
    onSaveCheckIn: (DailyCheckIn) -> Unit = {},
    openDetailRequest: HealthDetailRequest? = null,
    onOpenDetailConsumed: () -> Unit = {},
    focusReadiness: Boolean = false,
    onFocusReadinessConsumed: () -> Unit = {},
    coachEnabled: Boolean = false,
    onOpenCoach: () -> Unit = {}
) {
    val dayKeyFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    val weekdayFmt = remember { SimpleDateFormat("EEE", Locale.getDefault()) }
    val dateLabelFmt = remember { SimpleDateFormat("EEE, MMM d", Locale.getDefault()) }
    val todayIso = remember { dayKeyFmt.format(Date()) }
    val context = LocalContext.current
    var selectedIso by remember { mutableStateOf(todayIso) }
    var windowEndIso by remember { mutableStateOf(todayIso) }
    var selectedMetric by remember { mutableStateOf<HealthMetric?>(null) }
    val cells = remember(windowEndIso, todayIso, health.recentDays, health.recentSleep, health.today, health.todaySamples) {
        val parsed = Calendar.getInstance().apply {
            time = dayKeyFmt.parse(windowEndIso) ?: Date()
        }
        (6 downTo 0).map { daysAgo ->
            val cal = parsed.clone() as Calendar
            cal.add(Calendar.DAY_OF_YEAR, -daysAgo)
            val d = cal.time
            val iso = dayKeyFmt.format(d)
            val has = health.recentDays.any { it.dateIso == iso } ||
                health.recentSleep.any { it.dateIso == iso } ||
                (iso == todayIso && (health.today != null || health.todaySamples.isNotEmpty()))
            DayCell(
                iso = iso,
                weekday = weekdayFmt.format(d).take(3),
                dayOfMonth = d.date.toString(),
                hasData = has
            )
        }
    }
    val windowStartIso = cells.firstOrNull()?.iso ?: todayIso
    val selectedDateLabel = remember(selectedIso) {
        dateLabelFmt.format(runCatching { dayKeyFmt.parse(selectedIso) }.getOrNull() ?: Date())
    }
    val moveWindow: (Int) -> Unit = { deltaDays ->
        val cal = Calendar.getInstance().apply {
            time = dayKeyFmt.parse(windowEndIso) ?: Date()
            add(Calendar.DAY_OF_YEAR, deltaDays)
        }
        val iso = dayKeyFmt.format(cal.time)
        windowEndIso = if (iso > todayIso) todayIso else iso
    }
    val shiftSelectedDay: (Int) -> Unit = { delta ->
        val cal = Calendar.getInstance().apply {
            time = dayKeyFmt.parse(selectedIso) ?: Date()
            add(Calendar.DAY_OF_YEAR, delta)
        }
        val iso = dayKeyFmt.format(cal.time)
        if (iso <= todayIso) {
            selectedIso = iso
            if (iso < windowStartIso || iso > windowEndIso) {
                windowEndIso = if (iso > todayIso) todayIso else iso
            }
        }
    }
    val pickDate: () -> Unit = {
        val cal = Calendar.getInstance().apply {
            time = dayKeyFmt.parse(selectedIso) ?: Date()
        }
        val dialog = DatePickerDialog(
            context,
            { _, year, month, dayOfMonth ->
                val picked = Calendar.getInstance().apply { set(year, month, dayOfMonth) }
                val iso = dayKeyFmt.format(picked.time)
                if (iso <= todayIso) {
                    selectedIso = iso
                    windowEndIso = iso
                }
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        )
        dialog.datePicker.maxDate = System.currentTimeMillis()
        dialog.show()
    }

    val dailyByDate = remember(health.recentDays) { health.recentDays.associateBy { it.dateIso } }
    val sleepByDate = remember(health.recentSleep) {
        HealthInsights.dailySleepSummaries(health.recentSleep).associateBy { it.dateIso }
    }
    val selectedDaily = if (selectedIso == todayIso) (health.today ?: dailyByDate[selectedIso]) else dailyByDate[selectedIso]
    val selectedNight = sleepByDate[selectedIso]
    val selectedSamples by produceState<List<HealthSample>>(
        initialValue = if (selectedIso == todayIso) health.todaySamples else emptyList(),
        selectedIso, health
    ) {
        value = if (selectedIso == todayIso) health.todaySamples else withContext(Dispatchers.IO) { loadDaySamples(selectedIso) }
    }
    val selectedManual = remember(selectedIso, health.recentManualSamples) {
        health.recentManualSamples.filter { dayKeyFmt.format(Date(it.timestampMs)) == selectedIso }
    }

    val readiness = remember(health, sessions, todayCheckIn) { computeReadiness(health, sessions, todayCheckIn) }
    var checkInRested by remember(todayCheckIn) { mutableIntStateOf(todayCheckIn?.restedScore ?: 3) }
    var checkInEnergy by remember(todayCheckIn) { mutableIntStateOf(todayCheckIn?.energyScore ?: 3) }
    var checkInSaved by remember(todayCheckIn) { mutableStateOf(todayCheckIn != null) }
    val readinessRequester = remember { BringIntoViewRequester() }

    LaunchedEffect(openDetailRequest?.token) {
        val request = openDetailRequest ?: return@LaunchedEffect
        selectedIso = request.dateIso
        windowEndIso = request.dateIso
        selectedMetric = request.metric
        onOpenDetailConsumed()
    }
    LaunchedEffect(focusReadiness) {
        if (focusReadiness) {
            delay(180)
            runCatching { readinessRequester.bringIntoView() }
            onFocusReadinessConsumed()
        }
    }

    val metric = selectedMetric
    if (metric != null) {
        if (metric == HealthMetric.SLEEP) {
            // Restore the detailed sleep stage timeline, stage shares and regularity screen.
            HealthMetricDetail(
                metric = HealthMetric.SLEEP,
                health = health,
                selectedIso = selectedIso,
                loadSamples = loadDaySamples,
                loadRangeSamples = loadRangeSamples,
                loadSleepStages = loadSleepStages,
                onShiftDay = { delta -> shiftSelectedDay(delta) },
                onBack = { selectedMetric = null }
            )
            return
        }
        AerionMetricDetail(
            metric = metric,
            health = health,
            selectedIso = selectedIso,
            todayIso = todayIso,
            selectedDaily = selectedDaily,
            selectedNight = selectedNight,
            selectedSamples = selectedSamples,
            selectedManual = selectedManual,
            loadRangeSamples = loadRangeSamples,
            coachEnabled = coachEnabled,
            onOpenCoach = onOpenCoach,
            onShiftDay = { delta -> shiftSelectedDay(delta) },
            onPickDate = pickDate,
            onBack = { selectedMetric = null }
        )
        return
    }

    AerionScrollPage(maxWidth = 1080.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Health",
                    color = AerionColors.TextPrimary,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )
                Text(
                    text = "Body & wearable measurements",
                    color = AerionColors.TextMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 2.dp)
                )
            }
            val syncText = when {
                syncState.syncing -> "Syncing…"
                isConnected -> buildString {
                    append("Synced")
                    batteryPercent?.let { append(" · Watch $it%") }
                }
                else -> "Connect"
            }
            AerionPill(
                text = syncText,
                color = if (syncState.syncing) AerionColors.Stress else if (isConnected) AerionColors.Brand else AerionColors.TextMuted,
                background = if (isConnected) AerionColors.Brand.copy(alpha = 0.13f) else AerionColors.SurfaceRaised,
                dotColor = if (syncState.syncing) AerionColors.Stress else if (isConnected) AerionColors.Brand else AerionColors.TextMuted,
                modifier = Modifier.clickable { onSync() }
            )
        }
        if (!isConnected && connectionStatus.isNotBlank()) {
            Text(
                text = connectionStatus,
                color = AerionColors.TextMuted,
                fontSize = 12.sp,
                modifier = Modifier.padding(horizontal = 2.dp)
            )
        }

        // Date navigation
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(AerionColors.SurfaceRaised)
                    .clickable { moveWindow(-7) },
                contentAlignment = Alignment.Center
            ) {
                Text("‹", color = AerionColors.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
            }
            Row(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .clickable { pickDate() }
                    .padding(vertical = 6.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Text(
                    text = selectedDateLabel,
                    color = AerionColors.TextPrimary,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.SemiBold
                )
                Spacer(Modifier.width(8.dp))
                AerionPill(
                    text = "Pick date",
                    color = AerionColors.Brand,
                    background = AerionColors.Brand.copy(alpha = 0.13f)
                )
                if (selectedIso != todayIso) {
                    Spacer(Modifier.width(6.dp))
                    AerionPill(
                        text = "Today",
                        color = AerionColors.TextPrimary,
                        background = AerionColors.SurfaceRaised,
                        modifier = Modifier.clickable {
                            selectedIso = todayIso
                            windowEndIso = todayIso
                        }
                    )
                }
            }
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(AerionColors.SurfaceRaised)
                    .clickable(enabled = windowEndIso < todayIso) { moveWindow(7) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "›",
                    color = if (windowEndIso < todayIso) AerionColors.TextPrimary else AerionColors.TextSubtle,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }

        // Seven-day strip
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(5.dp)
        ) {
            cells.forEach { cell ->
                val selected = cell.iso == selectedIso
                val shape = RoundedCornerShape(14.dp)
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .clip(shape)
                        .background(if (selected) AerionColors.Brand.copy(alpha = 131 / 1000f) else AerionColors.Surface)
                        .border(1.dp, if (selected) AerionColors.Brand.copy(alpha = 0.45f) else Color.Transparent, shape)
                        .clickable { selectedIso = cell.iso }
                        .padding(vertical = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    Text(cell.weekday, color = if (selected) AerionColors.Brand else AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                    Text(
                        cell.dayOfMonth,
                        color = if (selected) AerionColors.Brand else AerionColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = AerionTabular
                    )
                    Box(
                        Modifier
                            .size(4.dp)
                            .clip(CircleShape)
                            .background(if (cell.hasData) (if (selected) AerionColors.Brand else AerionColors.TextMuted) else Color.Transparent)
                    )
                }
            }
        }

        val hasAny = health.today != null || health.recentDays.isNotEmpty() ||
            health.lastSleep != null || health.todaySamples.isNotEmpty() || health.recentManualSamples.isNotEmpty()
        if (!hasAny) {
            AerionCard {
                Text("No measurements yet", color = AerionColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = if (isConnected) "Tap Sync to pull health data from your watch." else "Connect a supported device to see your health data here.",
                    color = AerionColors.TextMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
                AerionPrimaryButton(
                    text = if (isConnected) "Sync now" else "Connect watch",
                    onClick = onSync,
                    enabled = !syncState.syncing,
                    modifier = Modifier.padding(top = 12.dp),
                    height = 46.dp
                )
            }
        } else {
            // Metric grid
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    HealthMetricCard(
                        icon = Icons.Outlined.FavoriteBorder,
                        tint = AerionColors.Heart,
                        label = "Heart",
                        value = selectedDaily?.restingHr?.toString() ?: "--",
                        unit = if (selectedDaily?.restingHr != null) "bpm" else "",
                        context = selectedDaily?.restingHr?.let {
                            val status = HealthInsights.hrStatsFromSamples(selectedSamples)
                            "Resting · avg ${selectedDaily.avgHr ?: "--"} bpm"
                        } ?: "No reading for this day",
                        modifier = Modifier.weight(1f),
                        onClick = { selectedMetric = HealthMetric.HEART_RATE }
                    )
                    HealthMetricCard(
                        icon = Icons.Outlined.Bedtime,
                        tint = AerionColors.Sleep,
                        label = "Sleep",
                        value = HealthFormat.formatMinutes(selectedNight?.totalMinutes),
                        unit = "",
                        context = selectedNight?.let {
                            val eff = it.efficiencyPercent
                            if (eff != null) "$eff% efficiency" else "Measured by watch"
                        } ?: "No sleep data for this day",
                        modifier = Modifier.weight(1f),
                        onClick = { selectedMetric = HealthMetric.SLEEP }
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    HealthMetricCard(
                        icon = Icons.Outlined.FavoriteBorder,
                        tint = AerionColors.Spo2,
                        label = "Blood oxygen",
                        value = selectedDaily?.spo2Avg?.let { "$it" } ?: "--",
                        unit = if (selectedDaily?.spo2Avg != null) "%" else "",
                        context = selectedDaily?.spo2Avg?.let {
                            val spot = selectedManual.any { m -> m.type == ManualSampleType.SPO2 }
                            (HealthInsights.spo2Status(it) ?: "Normal") + (if (spot) " · spot check" else "")
                        } ?: "No spot check for this day",
                        modifier = Modifier.weight(1f),
                        onClick = { selectedMetric = HealthMetric.SPO2 }
                    )
                    HealthMetricCard(
                        icon = Icons.Outlined.FavoriteBorder,
                        tint = AerionColors.Stress,
                        label = "Stress",
                        value = selectedDaily?.stressAvg?.toString() ?: "--",
                        unit = if (selectedDaily?.stressAvg != null) "/ 100" else "",
                        context = selectedDaily?.stressAvg?.let {
                            (HealthFormat.stressLabel(it)) + " · device estimate"
                        } ?: "No stress data for this day",
                        modifier = Modifier.weight(1f),
                        onClick = { selectedMetric = HealthMetric.STRESS }
                    )
                }
                AerionCard(
                    onClick = { selectedMetric = HealthMetric.ACTIVITY },
                    padding = PaddingValues(14.dp)
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AerionIconChip(Icons.Outlined.DirectionsWalk, AerionColors.Brand)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f)) {
                            Text("Activity", color = AerionColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                            Row(verticalAlignment = Alignment.Bottom) {
                                Text(
                                    text = selectedDaily?.steps?.let { "%,d".format(it) } ?: "--",
                                    color = AerionColors.TextPrimary,
                                    fontSize = 24.sp,
                                    fontWeight = FontWeight.Bold,
                                    style = AerionTabular
                                )
                                Text(" steps", color = AerionColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 3.dp))
                            }
                            Text(
                                text = selectedDaily?.steps?.let { steps ->
                                    buildString {
                                        append("${(steps * 100 / 8000).coerceAtMost(100)}% of 8,000 goal")
                                        selectedDaily.distanceMeters?.takeIf { it > 0 }?.let {
                                            append(" · ${HealthFormat.formatDistance(it)}")
                                        }
                                        selectedDaily.activeCalories?.takeIf { it > 0 }?.let {
                                            append(" · $it kcal")
                                        }
                                    }
                                } ?: "No activity for this day",
                                color = AerionColors.TextMuted,
                                fontSize = 12.sp
                            )
                        }
                        Text("›", color = AerionColors.TextSubtle, fontSize = 20.sp)
                    }
                }
            }

            AerionReadinessCard(
                result = readiness,
                compact = false,
                modifier = Modifier.bringIntoViewRequester(readinessRequester)
            )

            // Recent measurements
            AerionSectionHeader(title = "Recent measurements")
            AerionCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
                val rows = remember(health.recentManualSamples) { health.recentManualSamples.sortedByDescending { it.timestampMs }.take(4) }
                val timeFmt = remember { SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()) }
                if (rows.isEmpty()) {
                    Text(
                        text = "No spot checks yet. Start a measurement on the watch to record one.",
                        color = AerionColors.TextMuted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(vertical = 12.dp)
                    )
                }
                rows.forEachIndexed { index, m ->
                    if (index > 0) AerionDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth().padding(vertical = 11.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(m.type?.label ?: "Measurement", color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                            Text(timeFmt.format(Date(m.timestampMs)) + " · Watch spot check", color = AerionColors.TextMuted, fontSize = 12.sp)
                        }
                        Text(
                            text = when (m.type) {
                                ManualSampleType.SPO2 -> "${m.value}%"
                                ManualSampleType.TEMPERATURE -> "%.1f°C".format(m.value / 10.0)
                                ManualSampleType.HEART_RATE -> "${m.value} bpm"
                                ManualSampleType.STRESS -> "${m.value}/100"
                                null -> m.value.toString()
                            },
                            color = AerionColors.TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = AerionTabular
                        )
                    }
                }
            }
        }

        AerionCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Daily check-in", color = AerionColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text("Subjective · how you feel today", color = AerionColors.TextMuted, fontSize = 11.sp)
                }
                if (checkInSaved) {
                    AerionPill(text = "Saved", color = AerionColors.Brand, background = AerionColors.Brand.copy(alpha = 0.13f))
                }
            }
            CheckInScale(
                label = "Rested",
                value = checkInRested,
                onChange = { checkInRested = it; checkInSaved = false },
                modifier = Modifier.padding(top = 10.dp)
            )
            CheckInScale(
                label = "Energy",
                value = checkInEnergy,
                onChange = { checkInEnergy = it; checkInSaved = false },
                modifier = Modifier.padding(top = 8.dp)
            )
            AerionPrimaryButton(
                text = if (checkInSaved) "Check-in saved" else "Save check-in",
                onClick = {
                    onSaveCheckIn(
                        DailyCheckIn(
                            dateIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()),
                            restedScore = checkInRested,
                            energyScore = checkInEnergy,
                            fatigueNote = todayCheckIn?.fatigueNote ?: ""
                        )
                    )
                    checkInSaved = true
                },
                modifier = Modifier.padding(top = 10.dp),
                height = 44.dp
            )
        }

        if (coachEnabled) {
            AerionCard(
                onClick = onOpenCoach,
                borderColor = AerionColors.Brand.copy(alpha = 4 / 10f)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Ask Coach about today", color = AerionColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text("On-device explanation of your health data", color = AerionColors.TextMuted, fontSize = 12.sp)
                    }
                    Text("›", color = AerionColors.TextSubtle, fontSize = 20.sp)
                }
            }
        }
    }
}

@Composable
private fun CheckInScale(
    label: String,
    value: Int,
    onChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier.fillMaxWidth(),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = AerionColors.TextMuted, fontSize = 13.sp, fontWeight = FontWeight.Medium)
        Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            (1..5).forEach { score ->
                val selected = score == value
                Box(
                    modifier = Modifier
                        .size(32.dp)
                        .clip(CircleShape)
                        .background(if (selected) AerionColors.Brand else AerionColors.SurfaceRaised)
                        .clickable { onChange(score) },
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = score.toString(),
                        color = if (selected) AerionColors.OnBrand else AerionColors.TextMuted,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold,
                        style = AerionTabular
                    )
                }
            }
        }
    }
}

@Composable
private fun HealthMetricCard(
    icon: ImageVector,
    tint: Color,
    label: String,
    value: String,
    unit: String,
    context: String,
    modifier: Modifier = Modifier,
    onClick: () -> Unit
) {
    AerionCard(
        modifier = modifier,
        onClick = onClick,
        padding = PaddingValues(14.dp)
    ) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
            AerionIconChip(icon, tint)
            Text("›", color = AerionColors.TextSubtle, fontSize = 18.sp)
        }
        Text(label, color = AerionColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium, modifier = Modifier.padding(top = 8.dp))
        Row(verticalAlignment = Alignment.Bottom, modifier = Modifier.padding(top = 2.dp)) {
            Text(
                text = value,
                color = AerionColors.TextPrimary,
                fontSize = 24.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                style = AerionTabular,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (unit.isNotEmpty()) {
                Text(" $unit", color = AerionColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 3.dp))
            }
        }
        Text(context, color = AerionColors.TextMuted, fontSize = 11.5.sp, lineHeight = 15.sp, modifier = Modifier.padding(top = 3.dp), maxLines = 2)
    }
}

@Composable
private fun AerionMetricDetail(
    metric: HealthMetric,
    health: HealthDashboardState,
    selectedIso: String,
    todayIso: String,
    selectedDaily: DailyHealth?,
    selectedNight: SleepSession?,
    selectedSamples: List<HealthSample>,
    selectedManual: List<ManualSample>,
    loadRangeSamples: (Long, Long) -> List<HealthSample>,
    coachEnabled: Boolean,
    onOpenCoach: () -> Unit,
    onShiftDay: (Int) -> Unit,
    onPickDate: () -> Unit,
    onBack: () -> Unit
) {
    BackHandler(onBack = onBack)
    var range by remember(metric) { mutableIntStateOf(0) }
    val rangeLabels = listOf("Day", "Week", "Month")
    val dayKeyFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    val detailDateFmt = remember { SimpleDateFormat("EEE, MMM d", Locale.getDefault()) }
    val detailDateLabel = remember(selectedIso) {
        detailDateFmt.format(runCatching { dayKeyFmt.parse(selectedIso) }.getOrNull() ?: Date())
    }
    val baseCal = remember(selectedIso) {
        Calendar.getInstance().apply { time = dayKeyFmt.parse(selectedIso) ?: Date() }
    }
    val rangeFromMs = remember(selectedIso, range) {
        val cal = baseCal.clone() as Calendar
        cal.add(Calendar.DAY_OF_YEAR, -(if (range == 1) 6 else 29))
        cal.set(Calendar.HOUR_OF_DAY, 0); cal.set(Calendar.MINUTE, 0); cal.set(Calendar.SECOND, 0); cal.set(Calendar.MILLISECOND, 0)
        cal.timeInMillis
    }
    val rangeToMs = remember(selectedIso) {
        val cal = baseCal.clone() as Calendar
        cal.set(Calendar.HOUR_OF_DAY, 23); cal.set(Calendar.MINUTE, 59); cal.set(Calendar.SECOND, 59)
        cal.timeInMillis
    }
    val rangeSamples by produceState<List<HealthSample>>(emptyList(), metric, range, selectedIso) {
        value = if (range == 0) selectedSamples else withContext(Dispatchers.IO) { loadRangeSamples(rangeFromMs, rangeToMs) }
    }
    val datedDays = remember(health.recentDays, range, selectedIso) {
        val n = if (range == 1) 6 else 29
        val cal = baseCal.clone() as Calendar
        val list = ArrayList<Pair<String, DailyHealth?>>()
        val byDate = health.recentDays.associateBy { it.dateIso }
        for (i in 0..n) {
            val c = cal.clone() as Calendar
            c.add(Calendar.DAY_OF_YEAR, -i)
            val iso = dayKeyFmt.format(c.time)
            list.add(iso to (if (iso == selectedIso && health.today != null) health.today else byDate[iso]))
        }
        list.reversed()
    }
    val chartColor = when (metric) {
        HealthMetric.HEART_RATE -> AerionColors.Heart
        HealthMetric.SLEEP -> AerionColors.Sleep
        HealthMetric.SPO2 -> AerionColors.Spo2
        HealthMetric.STRESS -> AerionColors.Stress
        HealthMetric.ACTIVITY -> AerionColors.Brand
    }
    val title = when (metric) {
        HealthMetric.HEART_RATE -> "Heart rate"
        HealthMetric.SLEEP -> "Sleep"
        HealthMetric.SPO2 -> "Blood oxygen (SpO₂)"
        HealthMetric.STRESS -> "Stress"
        HealthMetric.ACTIVITY -> "Activity"
    }
    val freshness = when (metric) {
        HealthMetric.HEART_RATE -> "Resting · measured by Redmi Watch 2 Lite"
        HealthMetric.SLEEP -> "Measured by watch · stages estimated on-device"
        HealthMetric.SPO2 -> "Spot check · started on watch"
        HealthMetric.STRESS -> "Wearable-derived estimate · measured by watch"
        HealthMetric.ACTIVITY -> "Measured by Redmi Watch 2 Lite"
    }
    val heroValue: String
    val heroUnit: String
    val contextLine: String
    val chartValues: List<Float?>
    val chartKind: String
    val xLabels: List<String>
    val valueLabels: List<String>
    val yAxisLabels: List<String>?
    val stats: List<Pair<String, String>>
    val history: List<Triple<String, String, String>>
    val sourceNote: String

    when (metric) {
        HealthMetric.HEART_RATE -> {
            heroValue = selectedDaily?.restingHr?.toString() ?: "--"
            heroUnit = if (selectedDaily?.restingHr != null) "bpm" else ""
            val dayHr = selectedSamples.mapNotNull { it.heartRate }
            contextLine = if (dayHr.isNotEmpty()) "Selected day · ${dayHr.size} samples · avg ${dayHr.average().roundToInt()} bpm"
                else "Selected day · no heart-rate samples"
            chartValues = when (range) {
                0 -> selectedSamples.map { it.heartRate?.toFloat() }
                else -> {
                    val byDay = rangeSamples.groupBy { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(it.timestampMs)) }
                    datedDays.map { (iso, d) ->
                        (d?.restingHr ?: d?.avgHr ?: byDay[iso]?.mapNotNull { it.heartRate }?.takeIf { it.isNotEmpty() }?.average()?.roundToInt())?.toFloat()
                    }
                }
            }
            chartKind = if (range == 0) "lineAxis" else "valueBars"
            xLabels = if (range == 0) listOf("00:00", "12:00", "23:59") else datedDays.map { it.first.takeLast(5) }
            valueLabels = if (range == 0) emptyList() else chartValues.map { it?.roundToInt()?.toString() ?: "" }
            yAxisLabels = if (range == 0) {
                if (dayHr.isEmpty()) listOf("—", "—", "—") else listOf(
                    dayHr.maxOrNull()!!.toString(),
                    dayHr.average().roundToInt().toString(),
                    dayHr.minOrNull()!!.toString()
                )
            } else null
            val rangeHr = if (range == 0) dayHr.map { it.toFloat() } else chartValues.filterNotNull()
            stats = listOf(
                "Resting" to (selectedDaily?.restingHr?.let { "$it bpm" } ?: "—"),
                "Average" to (rangeHr.takeIf { it.isNotEmpty() }?.average()?.roundToInt()?.let { "$it bpm" } ?: "—"),
                "Low" to (rangeHr.minOrNull()?.roundToInt()?.let { "$it bpm" } ?: "—"),
                "High" to (rangeHr.maxOrNull()?.roundToInt()?.let { "$it bpm" } ?: "—")
            )
            history = datedDays.reversed().filter { it.second?.restingHr != null }.take(4).map { (iso, d) ->
                Triple(if (iso == selectedIso) "Selected day" else iso, "Resting · measured by watch", "${d!!.restingHr} bpm")
            }
            sourceNote = "Resting HR is the watch's daily resting estimate. A single live reading is not treated as a resting value."
        }
        HealthMetric.SLEEP -> {
            heroValue = HealthFormat.formatMinutes(selectedNight?.totalMinutes).let { if (it == "--") "--" else it }
            heroUnit = if (selectedNight != null) "asleep" else ""
            contextLine = selectedNight?.let {
                "In bed ${HealthFormat.formatMinutesOrZero(it.inBedMinutes)} · " +
                    (it.efficiencyPercent?.let { eff -> "$eff% efficiency" } ?: "efficiency —")
            } ?: "No sleep data for this day — sync your watch after waking."
            val nights = remember(health.recentSleep, range) {
                HealthInsights.dailySleepSummaries(health.recentSleep).sortedBy { it.dateIso }
                    .filter { it.dateIso <= selectedIso }
                    .let { if (range == 0) it.takeLast(7) else it.takeLast(if (range == 1) 7 else 30) }
            }
            chartValues = when (range) {
                0 -> selectedNight?.let {
                    listOf(it.deepMinutes?.toFloat(), it.lightMinutes?.toFloat(), it.remMinutes?.toFloat(), it.awakeMinutes?.toFloat())
                } ?: emptyList()
                else -> nights.map { it.totalMinutes.toFloat() }
            }
            chartKind = "bars"
            xLabels = when (range) {
                0 -> if (chartValues.isNotEmpty()) listOf("Deep", "Light", "REM", "Awake") else emptyList()
                else -> listOf(nights.firstOrNull()?.dateIso?.takeLast(5) ?: "", nights.getOrNull(nights.size / 2)?.dateIso?.takeLast(5) ?: "", nights.lastOrNull()?.dateIso?.takeLast(5) ?: "")
            }
            valueLabels = emptyList()
            yAxisLabels = null
            val avgMin = nights.map { it.totalMinutes }.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
            stats = listOf(
                "Time in bed" to (selectedNight?.inBedMinutes?.let { "$it min" } ?: "—"),
                "Efficiency" to (selectedNight?.efficiencyPercent?.let { "$it%" } ?: "—"),
                "Sleeping HR" to (selectedNight?.avgSleepingHr?.let { "$it bpm" } ?: "—"),
                "Range avg" to (avgMin?.let { HealthFormat.formatMinutes(it) } ?: "—")
            )
            history = HealthInsights.dailySleepSummaries(health.recentSleep).sortedByDescending { it.dateIso }.take(4).map { s ->
                Triple(s.dateIso, if (s.efficiencyPercent != null) "${s.efficiencyPercent}% efficiency" else "Measured by watch", HealthFormat.formatMinutes(s.totalMinutes))
            }
            sourceNote = "Sleep stages are estimated on-device from movement and heart-rate patterns. They are not a medical sleep study."
        }
        HealthMetric.STRESS -> {
            heroValue = selectedDaily?.stressAvg?.toString() ?: "--"
            heroUnit = if (selectedDaily?.stressAvg != null) "/ 100" else ""
            contextLine = selectedDaily?.stressAvg?.let { "${HealthFormat.stressLabel(it)} · device-derived estimate" } ?: "No stress data for this day."
            chartValues = when (range) {
                0 -> selectedSamples.map { it.stress?.toFloat() }
                else -> datedDays.map { it.second?.stressAvg?.toFloat() }
            }
            chartKind = if (range == 0) "lineAxis" else "valueBars"
            xLabels = if (range == 0) listOf("00:00", "12:00", "23:59") else datedDays.map { it.first.takeLast(5) }
            valueLabels = if (range == 0) emptyList() else chartValues.map { it?.roundToInt()?.toString() ?: "" }
            yAxisLabels = if (range == 0) listOf("100", "50", "0") else null
            val vals = if (range == 0) selectedSamples.mapNotNull { it.stress?.toFloat() } else chartValues.filterNotNull()
            stats = listOf(
                "Average" to (vals.takeIf { it.isNotEmpty() }?.average()?.roundToInt()?.let { "$it /100" } ?: "—"),
                "Low" to (vals.minOrNull()?.roundToInt()?.let { "$it /100" } ?: "—"),
                "High" to (vals.maxOrNull()?.roundToInt()?.let { "$it /100" } ?: "—"),
                "Category" to (selectedDaily?.stressAvg?.let { HealthFormat.stressLabel(it) } ?: "—")
            )
            history = datedDays.reversed().filter { it.second?.stressAvg != null }.take(4).map { (iso, d) ->
                Triple(if (iso == selectedIso) "Selected day" else iso, "Device-derived estimate", "${d!!.stressAvg} /100")
            }
            sourceNote = "Stress is a wearable-derived estimate, not a clinical or psychological assessment."
        }
        HealthMetric.SPO2 -> {
            heroValue = selectedDaily?.spo2Avg?.toString() ?: "--"
            heroUnit = if (selectedDaily?.spo2Avg != null) "%" else ""
            contextLine = selectedDaily?.spo2Avg?.let {
                (HealthInsights.spo2Status(it) ?: "Normal") + " · spot checks started on the watch"
            } ?: "No spot-check or overnight SpO₂ data for this day."
            chartValues = when (range) {
                0 -> selectedSamples.map { it.spo2?.toFloat() }
                else -> datedDays.map { it.second?.spo2Avg?.toFloat() }
            }
            chartKind = if (range == 0) "lineAxis" else "valueBars"
            xLabels = if (range == 0) listOf("00:00", "12:00", "23:59") else datedDays.map { it.first.takeLast(5) }
            valueLabels = if (range == 0) emptyList() else chartValues.map { it?.roundToInt()?.let { v -> "$v%" } ?: "" }
            val vals = if (range == 0) selectedSamples.mapNotNull { it.spo2?.toFloat() } else chartValues.filterNotNull()
            yAxisLabels = if (range == 0) {
                if (vals.isEmpty()) listOf("100", "98", "96") else listOf(
                    "${vals.maxOrNull()!!.roundToInt()}",
                    "${vals.average().roundToInt()}",
                    "${vals.minOrNull()!!.roundToInt()}"
                )
            } else null
            stats = listOf(
                "Average" to (vals.takeIf { it.isNotEmpty() }?.average()?.roundToInt()?.let { "$it%" } ?: "—"),
                "Low" to (vals.minOrNull()?.roundToInt()?.let { "$it%" } ?: "—"),
                "High" to (vals.maxOrNull()?.roundToInt()?.let { "$it%" } ?: "—"),
                "Spot checks" to selectedManual.count { it.type == ManualSampleType.SPO2 }.toString()
            )
            history = datedDays.reversed().filter { it.second?.spo2Avg != null }.take(4).map { (iso, d) ->
                Triple(if (iso == selectedIso) "Selected day" else iso, "Measured by watch", "${d!!.spo2Avg}%")
            }
            sourceNote = "Spot checks are started manually on the watch. Continuous all-day SpO₂ is unsupported on Redmi Watch 2 Lite firmware."
        }
        HealthMetric.ACTIVITY -> {
            heroValue = selectedDaily?.steps?.let { "%,d".format(it) } ?: "--"
            heroUnit = if (selectedDaily?.steps != null) "steps" else ""
            contextLine = selectedDaily?.steps?.let {
                "${(it * 100 / 8000).coerceAtMost(100)}% of 8,000 goal" +
                    (selectedDaily.distanceMeters?.let { d -> " · ${HealthFormat.formatDistance(d)}" } ?: "")
            } ?: "No activity data for this day."
            chartValues = when (range) {
                0 -> selectedSamples.map { it.steps?.toFloat() }
                else -> datedDays.map { it.second?.steps?.toFloat() }
            }
            chartKind = if (range == 0) "lineAxis" else "valueBars"
            xLabels = if (range == 0) listOf("00:00", "12:00", "23:59") else datedDays.map { it.first.takeLast(5) }
            valueLabels = if (range == 0) emptyList() else chartValues.map { v ->
                v?.roundToInt()?.let { n -> if (n >= 1000) "%.1fk".format(n / 1000f) else n.toString() } ?: ""
            }
            yAxisLabels = if (range == 0) {
                val daySteps = selectedSamples.mapNotNull { it.steps?.toFloat() }
                if (daySteps.isEmpty()) listOf("—", "—", "—") else listOf(
                    "%,d".format(daySteps.maxOrNull()!!.roundToInt()),
                    "%,d".format(daySteps.average().roundToInt()),
                    "%,d".format(daySteps.minOrNull()!!.roundToInt())
                )
            } else null
            val vals = datedDays.mapNotNull { it.second?.steps?.toFloat() }
            stats = listOf(
                "Average" to (vals.takeIf { it.isNotEmpty() }?.average()?.roundToInt()?.let { "%,d".format(it) } ?: "—"),
                "Best day" to (vals.maxOrNull()?.roundToInt()?.let { "%,d".format(it) } ?: "—"),
                "Distance" to (selectedDaily?.distanceMeters?.let { HealthFormat.formatDistance(it) } ?: "—"),
                "Active kcal" to (selectedDaily?.activeCalories?.let { "$it kcal" } ?: "—")
            )
            history = datedDays.reversed().filter { it.second?.steps != null }.take(4).map { (iso, d) ->
                Triple(if (iso == selectedIso) "Selected day" else iso, "Measured by watch", "%,d steps".format(d!!.steps))
            }
            sourceNote = "Steps are measured by the watch. Distance and active calories are estimates."
        }
    }

    AerionScrollPage(maxWidth = 1080.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier
                    .size(36.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(AerionColors.SurfaceRaised)
                    .clickable { onBack() },
                contentAlignment = Alignment.Center
            ) {
                Text("‹", color = AerionColors.TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(10.dp))
            Text(title, color = AerionColors.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f))
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(AerionColors.SurfaceRaised)
                    .clickable { onShiftDay(-1) },
                contentAlignment = Alignment.Center
            ) {
                Text("‹", color = AerionColors.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold)
            }
            Text(
                text = detailDateLabel,
                color = AerionColors.TextMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.Medium,
                modifier = Modifier
                    .clip(RoundedCornerShape(8.dp))
                    .clickable { onPickDate() }
                    .padding(horizontal = 8.dp, vertical = 6.dp)
            )
            Box(
                modifier = Modifier
                    .size(32.dp)
                    .clip(RoundedCornerShape(10.dp))
                    .background(AerionColors.SurfaceRaised)
                    .clickable(enabled = selectedIso < todayIso) { onShiftDay(1) },
                contentAlignment = Alignment.Center
            ) {
                Text(
                    "›",
                    color = if (selectedIso < todayIso) AerionColors.TextPrimary else AerionColors.TextSubtle,
                    fontSize = 18.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            AerionIconChip(
                icon = when (metric) {
                    HealthMetric.SLEEP -> Icons.Outlined.Bedtime
                    HealthMetric.ACTIVITY -> Icons.Outlined.DirectionsWalk
                    else -> Icons.Outlined.FavoriteBorder
                },
                tint = chartColor
            )
            Spacer(Modifier.width(10.dp))
            Text(freshness, color = AerionColors.TextMuted, fontSize = 12.sp)
        }
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = heroValue,
                color = AerionColors.TextPrimary,
                fontSize = 44.sp,
                fontWeight = FontWeight.ExtraBold,
                letterSpacing = (-1.2).sp,
                style = AerionTabular
            )
            if (heroUnit.isNotEmpty()) {
                Text(" $heroUnit", color = AerionColors.TextMuted, fontSize = 16.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(bottom = 8.dp))
            }
        }
        Text(contextLine, color = AerionColors.TextMuted, fontSize = 13.sp)
        AerionSegmented(
            options = rangeLabels,
            selectedIndex = range,
            onSelect = { range = it },
            modifier = Modifier.fillMaxWidth()
        )
        AerionCard(padding = PaddingValues(14.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text(title, color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = when (range) { 0 -> "Selected day"; 1 -> "Last 7 days"; else -> "Last 30 days" },
                    color = AerionColors.TextMuted,
                    fontSize = 12.sp
                )
            }
            val effectiveValues = if (range == 0 && metric == HealthMetric.SLEEP) chartValues else chartValues
            if (effectiveValues.filterNotNull().isEmpty()) {
                Text(
                    text = when (metric) {
                        HealthMetric.SLEEP -> "No sleep data yet — sync your watch after waking."
                        else -> "No measurements for this range yet."
                    },
                    color = AerionColors.TextMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 18.dp, bottom = 12.dp)
                )
            } else {
                when (chartKind) {
                    "valueBars" -> {
                        AerionValueBarChart(
                            values = effectiveValues,
                            valueLabels = valueLabels,
                            xLabels = xLabels,
                            color = chartColor,
                            modifier = Modifier.padding(top = 10.dp)
                        )
                    }
                    "bars" -> {
                        AerionBarChart(
                            values = effectiveValues,
                            color = chartColor,
                            modifier = Modifier.padding(top = 10.dp),
                            height = 130.dp
                        )
                        if (xLabels.size >= 2) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                xLabels.forEach { label ->
                                    Text(label, color = AerionColors.TextSubtle, fontSize = 10.sp, fontWeight = FontWeight.Medium, style = AerionTabular)
                                }
                            }
                        }
                    }
                    else -> {
                        AerionLineChart(
                            values = effectiveValues,
                            color = chartColor,
                            modifier = Modifier.padding(top = 10.dp),
                            height = 140.dp,
                            yAxisLabels = yAxisLabels
                        )
                        if (xLabels.size >= 2) {
                            Row(
                                modifier = Modifier.fillMaxWidth().padding(top = 4.dp, start = 37.dp),
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                xLabels.forEach { label ->
                                    Text(label, color = AerionColors.TextSubtle, fontSize = 10.sp, fontWeight = FontWeight.Medium, style = AerionTabular)
                                }
                            }
                        }
                    }
                }
            }
        }
        // Stats grid
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            stats.chunked(2).forEach { pair ->
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    pair.forEach { (label, value) ->
                        Column(
                            modifier = Modifier
                                .weight(1f)
                                .clip(RoundedCornerShape(16.dp))
                                .background(AerionColors.SurfaceRaised)
                                .padding(horizontal = 13.dp, vertical = 11.dp)
                        ) {
                            Text(label, color = AerionColors.TextMuted, fontSize = 12.sp)
                            Text(value, color = AerionColors.TextPrimary, fontSize = 18.sp, fontWeight = FontWeight.Bold, style = AerionTabular, modifier = Modifier.padding(top = 2.dp))
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }
        AerionSectionHeader(title = "History")
        AerionCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
            if (history.isEmpty()) {
                Text("No history for this range yet.", color = AerionColors.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(vertical = 12.dp))
            }
            history.forEachIndexed { index, (label, sub, value) ->
                if (index > 0) AerionDivider()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 11.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(Modifier.weight(1f)) {
                        Text(label, color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(sub, color = AerionColors.TextMuted, fontSize = 12.sp)
                    }
                    Text(value, color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold, style = AerionTabular)
                }
            }
        }
        Row(
            modifier = Modifier.padding(horizontal = 2.dp),
            verticalAlignment = Alignment.Top
        ) {
            Text("ⓘ ", color = AerionColors.TextSubtle, fontSize = 12.sp)
            Text(sourceNote, color = AerionColors.TextMuted, fontSize = 12.sp, lineHeight = 17.sp)
        }
        if (coachEnabled) {
            AerionCard(onClick = onOpenCoach, borderColor = AerionColors.Brand.copy(alpha = 0.4f)) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Ask Coach about $title", color = AerionColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                        Text("On-device explanation of this data", color = AerionColors.TextMuted, fontSize = 12.sp)
                    }
                    Text("›", color = AerionColors.TextSubtle, fontSize = 20.sp)
                }
            }
        }
    }
}
