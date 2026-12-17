package app.aerion.ui.redesign

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.background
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsBike
import androidx.compose.material.icons.outlined.DirectionsWalk
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.data.CyclingSession
import app.aerion.data.HrSample
import app.aerion.data.RideAnalytics
import app.aerion.data.WatchWorkout
import app.aerion.ui.components.AerionScrollPage
import app.aerion.ui.theme.AerionColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun AerionHistoryScreen(
    sessions: List<CyclingSession>,
    watchWorkouts: List<WatchWorkout> = emptyList(),
    loadSamples: (Long) -> List<HrSample>,
    onExportCsv: (CyclingSession) -> Unit,
    onExportFit: (CyclingSession, List<HrSample>) -> Unit = { _, _ -> },
    onUpdateNotes: (Long, Int?, String?, String) -> Unit,
    onDeleteSession: (Long) -> Unit,
    initialSessionId: Long? = null,
    onInitialSessionConsumed: () -> Unit = {}
) {
    var selectedSessionId by remember { mutableStateOf(initialSessionId) }
    var filter by remember { mutableStateOf("All") }
    LaunchedEffect(initialSessionId) {
        if (initialSessionId != null) {
            selectedSessionId = initialSessionId
            onInitialSessionConsumed()
        }
    }

    val selected = sessions.firstOrNull { it.id == selectedSessionId }
    if (selected != null) {
        BackHandler { selectedSessionId = null }
        SessionDetail(
            session = selected,
            loadSamples = loadSamples,
            onBack = { selectedSessionId = null },
            onExportCsv = { onExportCsv(selected) },
            onExportFit = { samples -> onExportFit(selected, samples) },
            onSaveNotes = { rpe, talk, notes ->
                onUpdateNotes(selected.id, rpe, talk, notes)
            },
            onDelete = {
                onDeleteSession(selected.id)
                selectedSessionId = null
            }
        )
        return
    }

    val sortedSessions = remember(sessions, filter) {
        sessions.sortedByDescending { it.startedAtMs }.filter {
            when (filter) {
                "Outdoor" -> false
                else -> true
            }
        }
    }
    val dateFmt = remember { SimpleDateFormat("EEEE, MMM d", Locale.getDefault()) }
    val timeFmt = remember { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    val dayKey = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    val grouped = remember(sortedSessions) {
        sortedSessions.groupBy { dayKey.format(Date(it.startedAtMs)) }
    }
    val workouts = remember(watchWorkouts, filter) {
        watchWorkouts.sortedByDescending { it.startMs }.filter { w ->
            when (filter) {
                "Outdoor" -> true
                "Indoor" -> w.activityName.contains("indoor", ignoreCase = true)
                else -> true
            }
        }
    }

    AerionScrollPage(maxWidth = 1080.dp) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            listOf("All", "Indoor", "Outdoor").forEach { label ->
                val active = filter == label
                AerionPill(
                    text = label,
                    color = if (active) AerionColors.Brand else AerionColors.TextMuted,
                    background = if (active) AerionColors.Brand.copy(alpha = 0.13f) else AerionColors.Surface,
                    modifier = Modifier.clickable { filter = label }
                )
            }
        }
        if (sortedSessions.isEmpty() && workouts.isEmpty()) {
            AerionCard {
                Text("No rides yet", color = AerionColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                Text("Tap Start a ride to record one.", color = AerionColors.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 4.dp))
            }
        }
        sortedSessions.forEach { session ->
            val header = dateFmt.format(Date(session.startedAtMs))
            // Show a date header when the previous item has a different day.
            val idx = sortedSessions.indexOf(session)
            val prev = sortedSessions.getOrNull(idx - 1)
            val showHeader = prev == null || dayKey.format(Date(prev.startedAtMs)) != dayKey.format(Date(session.startedAtMs))
            if (showHeader) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 6.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(header, color = AerionColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        if (dayKey.format(Date(session.startedAtMs)) == dayKey.format(Date())) "Today" else SimpleDateFormat("MMM d", Locale.getDefault()).format(Date(session.startedAtMs)),
                        color = AerionColors.TextMuted,
                        fontSize = 12.sp
                    )
                }
            }
            AerionCard(
                onClick = { selectedSessionId = session.id },
                padding = PaddingValues(12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier.size(54.dp).clip(RoundedCornerShape(12.dp)).background(AerionColors.SurfaceRaised),
                        contentAlignment = Alignment.Center
                    ) {
                        AerionIconChip(Icons.AutoMirrored.Outlined.DirectionsBike, AerionColors.Brand)
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = session.resistanceLabel?.let { "Indoor Cycling · $it" } ?: "Indoor Cycling",
                                color = AerionColors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            AerionPill(text = "Aerion", color = AerionColors.TextMuted, background = AerionColors.SurfaceRaised)
                        }
                        Text(
                            text = "${timeFmt.format(Date(session.startedAtMs))} · ${RideAnalytics.formatDuration(session.durationSeconds)} · Avg HR ${session.avgHr}",
                            color = AerionColors.TextMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        AerionZoneBar(
                            below = session.timeBelowSeconds,
                            target = session.timeInTargetSeconds,
                            above = session.timeAboveSeconds,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                }
            }
        }
        if (workouts.isNotEmpty()) {
            AerionSectionHeader(title = "Watch workouts", actionLabel = "${workouts.size} recorded")
            workouts.forEach { workout ->
                val durationSec = workout.activeSeconds ?: ((workout.endMs - workout.startMs) / 1000L).toInt().coerceAtLeast(0)
                AerionCard(padding = PaddingValues(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        AerionIconChip(Icons.Outlined.DirectionsWalk, AerionColors.Spo2)
                        Spacer(Modifier.width(12.dp))
                        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text(
                                    text = workout.activityName.ifBlank { "Workout" },
                                    color = AerionColors.TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                    modifier = Modifier.weight(1f)
                                )
                                AerionPill(text = "From watch", color = AerionColors.TextMuted, background = AerionColors.SurfaceRaised)
                            }
                            Text(
                                text = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(workout.startMs)) +
                                    " · ${RideAnalytics.formatDuration(durationSec)}" +
                                    (workout.avgHr?.let { " · Avg HR $it" } ?: ""),
                                color = AerionColors.TextMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            val cadenceAvg = remember(workout.detailSamples) {
                                workout.detailSamples.mapNotNull { it.cadence }.takeIf { it.isNotEmpty() }?.average()?.roundToInt()
                            }
                            val extras = buildList {
                                workout.distanceMeters?.takeIf { it > 0 }?.let { add("%.2f km".format(it / 1000.0)) }
                                workout.calories?.takeIf { it > 0 }?.let { add("$it kcal") }
                                cadenceAvg?.let { add("$it rpm avg") }
                            }
                            if (extras.isNotEmpty()) {
                                Text(extras.joinToString(" · "), color = AerionColors.TextMuted, fontSize = 11.sp)
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SessionDetail(
    session: CyclingSession,
    loadSamples: (Long) -> List<HrSample>,
    onBack: () -> Unit,
    onExportCsv: () -> Unit,
    onExportFit: (List<HrSample>) -> Unit,
    onSaveNotes: (Int?, String?, String) -> Unit,
    onDelete: () -> Unit
) {
    val samples = remember(session.id) { runCatching { loadSamples(session.id) }.getOrElse { emptyList() } }
    val hrValues = remember(samples) { samples.map { it.bpm } }
    var notes by remember(session.id) { mutableStateOf(session.notes) }
    var rpeText by remember(session.id) { mutableStateOf(session.rpe?.toString() ?: "") }
    var talkTest by remember(session.id) { mutableStateOf(session.talkTest ?: "") }
    var showDeleteConfirm by remember { mutableStateOf(false) }
    var savedBanner by remember { mutableStateOf(false) }
    val dateFmt = remember { SimpleDateFormat("EEEE, MMM d · HH:mm", Locale.getDefault()) }
    val zoneTotal = session.timeBelowSeconds + session.timeInTargetSeconds + session.timeAboveSeconds
    val targetPct = if (zoneTotal > 0) session.timeInTargetSeconds * 100 / zoneTotal else 0

    if (showDeleteConfirm) {
        AlertDialog(
            onDismissRequest = { showDeleteConfirm = false },
            title = { Text("Delete this ride?") },
            text = { Text("This removes the saved session and its heart-rate samples from this device. It cannot be undone.") },
            confirmButton = {
                TextButton(onClick = {
                    showDeleteConfirm = false
                    onDelete()
                }) { Text("Delete", color = AerionColors.Error) }
            },
            dismissButton = {
                TextButton(onClick = { showDeleteConfirm = false }) { Text("Cancel") }
            }
        )
    }

    AerionScrollPage(maxWidth = 1080.dp) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(
                modifier = Modifier.size(36.dp).clip(RoundedCornerShape(12.dp)).background(AerionColors.SurfaceRaised).clickable { onBack() },
                contentAlignment = Alignment.Center
            ) {
                Text("‹", color = AerionColors.TextPrimary, fontSize = 22.sp, fontWeight = FontWeight.Bold)
            }
            Spacer(Modifier.width(10.dp))
            Text(
                text = session.resistanceLabel?.let { "Indoor Cycling · $it" } ?: "Indoor Cycling",
                color = AerionColors.TextPrimary,
                fontSize = 20.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.3).sp
            )
        }
        Text(dateFmt.format(Date(session.startedAtMs)), color = AerionColors.TextMuted, fontSize = 13.sp)

        // Stats grid
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            val stats = listOf(
                "Duration" to RideAnalytics.formatDuration(session.durationSeconds),
                "Avg HR" to "${session.avgHr} bpm",
                "Max HR" to "${session.maxHr} bpm",
                "Time in target" to "${RideAnalytics.formatDuration(session.timeInTargetSeconds)} · $targetPct%",
                "Min HR" to "${session.minHr} bpm",
                "Estimated load" to "%.0f".format(session.trimp)
            ) + buildList {
                if (session.durationSeconds >= 300) {
                    session.cardiacDriftPercent?.let { add("Cardiac drift" to "%.1f%%".format(it)) }
                }
                session.hrr60s?.let { add("HR recovery 1 min" to "$it bpm") }
            }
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
                            Text(value, color = AerionColors.TextPrimary, fontSize = 17.sp, fontWeight = FontWeight.Bold, style = AerionTabular, modifier = Modifier.padding(top = 2.dp))
                        }
                    }
                    if (pair.size == 1) Spacer(Modifier.weight(1f))
                }
            }
        }

        AerionCard(padding = PaddingValues(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Zone distribution", color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text("$targetPct% in target", color = AerionColors.Brand, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            AerionZoneBar(
                below = session.timeBelowSeconds,
                target = session.timeInTargetSeconds,
                above = session.timeAboveSeconds,
                modifier = Modifier.padding(top = 12.dp),
                height = 11.dp
            )
            Row(Modifier.fillMaxWidth().padding(top = 10.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                ZoneLegend("Below", AerionColors.BelowSky, RideAnalytics.formatDuration(session.timeBelowSeconds))
                ZoneLegend("Target", AerionColors.Brand, RideAnalytics.formatDuration(session.timeInTargetSeconds))
                ZoneLegend("Above", AerionColors.Stress, RideAnalytics.formatDuration(session.timeAboveSeconds))
            }
        }

        AerionCard(padding = PaddingValues(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Text("Heart rate", color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                Text("Avg ${session.avgHr} · Max ${session.maxHr} bpm", color = AerionColors.TextMuted, fontSize = 12.sp)
            }
            if (hrValues.size >= 2) {
                AerionLineChart(
                    values = hrValues.map { it.toFloat() },
                    color = AerionColors.Spo2,
                    modifier = Modifier.padding(top = 10.dp),
                    height = 140.dp
                )
                Row(Modifier.fillMaxWidth().padding(top = 2.dp), horizontalArrangement = Arrangement.SpaceBetween) {
                    Text("Start", color = AerionColors.TextSubtle, fontSize = 10.sp)
                    Text(RideAnalytics.formatDuration(session.durationSeconds / 2), color = AerionColors.TextSubtle, fontSize = 10.sp, style = AerionTabular)
                    Text(RideAnalytics.formatDuration(session.durationSeconds), color = AerionColors.TextSubtle, fontSize = 10.sp, style = AerionTabular)
                }
            } else {
                Text("No heart-rate trace saved for this ride.", color = AerionColors.TextMuted, fontSize = 13.sp, modifier = Modifier.padding(top = 10.dp))
            }
        }

        AerionCard(padding = PaddingValues(16.dp)) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                Text("Notes & effort", color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                if (savedBanner) Text("Saved", color = AerionColors.Brand, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.padding(top = 10.dp)) {
                OutlinedTextField(
                    value = rpeText,
                    onValueChange = { rpeText = it.filter(Char::isDigit).take(2) },
                    label = { Text("RPE (1–10)") },
                    singleLine = true,
                    keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                    colors = aerionHistoryFieldColors()
                )
                OutlinedTextField(
                    value = talkTest,
                    onValueChange = { talkTest = it },
                    label = { Text("Talk test") },
                    singleLine = true,
                    modifier = Modifier.weight(1.4f),
                    colors = aerionHistoryFieldColors()
                )
            }
            OutlinedTextField(
                value = notes,
                onValueChange = { notes = it },
                label = { Text("Notes") },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                colors = aerionHistoryFieldColors()
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                ActionChipHistory("Export CSV", onExportCsv)
                ActionChipHistory("Export FIT", { onExportFit(samples) })
                ActionChipHistory("Save notes", {
                    onSaveNotes(rpeText.toIntOrNull()?.coerceIn(1, 10), talkTest.ifBlank { null }, notes.trim())
                    savedBanner = true
                }, highlight = true)
            }
        }

        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 2.dp),
            verticalAlignment = Alignment.Top
        ) {
            Text("ⓘ ", color = AerionColors.TextSubtle, fontSize = 12.sp)
            Text(
                "Heart rate measured by watch. Resistance is set manually; power, calories and load are estimates.",
                color = AerionColors.TextMuted,
                fontSize = 12.sp,
                lineHeight = 17.sp
            )
        }
        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.Center) {
            Text(
                text = "Delete ride",
                color = AerionColors.Error,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                modifier = Modifier.clickable { showDeleteConfirm = true }.padding(10.dp)
            )
        }
    }
}

@Composable
private fun ZoneLegend(label: String, color: Color, value: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(7.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Text(label, color = AerionColors.TextMuted, fontSize = 11.sp)
        Text(value, color = AerionColors.TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, style = AerionTabular)
    }
}

@Composable
private fun aerionHistoryFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = AerionColors.Brand,
    unfocusedBorderColor = AerionColors.Border,
    focusedLabelColor = AerionColors.Brand,
    unfocusedLabelColor = AerionColors.TextMuted,
    focusedTextColor = AerionColors.TextPrimary,
    unfocusedTextColor = AerionColors.TextPrimary,
    cursorColor = AerionColors.Brand,
    focusedContainerColor = AerionColors.SurfaceRaised,
    unfocusedContainerColor = AerionColors.SurfaceRaised
)

@Composable
private fun ActionChipHistory(label: String, onClick: () -> Unit, highlight: Boolean = false) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(if (highlight) AerionColors.Brand else AerionColors.SurfaceRaised)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 9.dp)
    ) {
        Text(
            text = label,
            color = if (highlight) AerionColors.OnBrand else AerionColors.TextPrimary,
            fontSize = 12.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}
