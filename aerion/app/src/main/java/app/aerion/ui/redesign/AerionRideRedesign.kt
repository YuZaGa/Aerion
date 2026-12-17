package app.aerion.ui.redesign

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsBike
import androidx.compose.material.icons.outlined.Add
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Flag
import androidx.compose.material.icons.outlined.Pause
import androidx.compose.material.icons.outlined.PlayArrow
import androidx.compose.material.icons.outlined.Remove
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.drawscope.scale
import androidx.compose.ui.graphics.drawscope.translate
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import app.aerion.data.BikeTelemetryEstimator
import app.aerion.data.CyclingSession
import app.aerion.data.RideAnalytics
import app.aerion.data.SavedJourney
import app.aerion.ui.components.AerionScrollPage
import app.aerion.ui.ride.RideUiState
import app.aerion.ui.theme.AerionColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.Random
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.min
import kotlin.math.pow
import kotlin.math.sin

private data class WorldBuilding(
    val z0: Float,
    val side: Int,
    val sIn: Float,
    val sOut: Float,
    val depth: Float,
    val heightFactor: Float,
    val palette: Int
)

private data class WorldSpec(
    val wall: Color,
    val front: Color,
    val roof: Color
)

private val WorldPalettes = listOf(
    WorldSpec(Color(0xFF162A36), Color(0xFF0F1D27), Color(0xFF1C3441)),
    WorldSpec(Color(0xFF142531), Color(0xFF0E1A23), Color(0xFF1A303C)),
    WorldSpec(Color(0xFF182E3A), Color(0xFF11222D), Color(0xFF203B49)),
    WorldSpec(Color(0xFF13232E), Color(0xFF0D1922), Color(0xFF19303C))
)

@Composable
fun AerionRideExperience(
    sessionActive: Boolean,
    rideState: RideUiState,
    routes: List<SavedJourney>,
    activeRouteId: String,
    sessions: List<CyclingSession>,
    isTablet: Boolean,
    isConnected: Boolean,
    watchBatteryPercent: Int?,
    statusMessage: String,
    startPending: Boolean,
    targetLow: Int,
    targetHigh: Int,
    onStartOrToggle: () -> Unit,
    onFinish: () -> Unit,
    onAddLap: () -> Unit,
    onResistanceChange: (Int) -> Unit,
    onPrevRoute: () -> Unit,
    onNextRoute: () -> Unit,
    onImportGpx: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onDismissHrr: () -> Unit
) {
    // Keep an active recording immersive: system back must not leave the session accidentally.
    BackHandler(enabled = sessionActive) { }
    val ghostSpeedKmh: Float? = remember(sessions, rideState.resistanceLevel) {
        if (sessions.isEmpty()) {
            null
        } else {
            val recorded = sessions.mapNotNull { s ->
                Regex("\\d+").find(s.resistanceLabel ?: "")?.value?.toIntOrNull()?.let { lv ->
                    BikeTelemetryEstimator.estimateSpeedKmh(lv.coerceIn(1, 8), cadenceRpm = null).toFloat()
                }
            }
            recorded.maxOrNull() ?: BikeTelemetryEstimator.estimateSpeedKmh(rideState.resistanceLevel, cadenceRpm = null).toFloat()
        }
    }
    if (sessionActive) {
        LiveRideScreen(
            rideState = rideState,
            targetLow = targetLow,
            targetHigh = targetHigh,
            ghostSpeedKmh = ghostSpeedKmh,
            onTogglePause = onStartOrToggle,
            onFinish = onFinish,
            onAddLap = onAddLap,
            onResistanceChange = onResistanceChange,
            modifier = Modifier.fillMaxSize()
        )
        return
    }

    var showSetup by remember { mutableStateOf(false) }
    var modeIndoor by remember { mutableStateOf(true) }
    val activeRoute = routes.firstOrNull { it.id == activeRouteId } ?: routes.firstOrNull()
    val weekStart = remember { RideAnalytics.startOfWeekMs(System.currentTimeMillis()) }
    val weekly = remember(sessions, weekStart) { sessions.filter { it.startedAtMs >= weekStart } }
    val weeklyMinutes = weekly.sumOf { it.durationSeconds } / 60
    val weeklyInTarget = weekly.sumOf { it.timeInTargetSeconds } / 60
    val recentSessions = remember(sessions) { sessions.sortedByDescending { it.startedAtMs }.take(3) }

    AerionScrollPage(maxWidth = 1080.dp) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = "Ride",
                    color = AerionColors.TextPrimary,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )
                Text(
                    text = "Cycling sessions & routes",
                    color = AerionColors.TextMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }
            val connectedText = buildString {
                append(if (isConnected) "Watch connected" else "Watch disconnected")
                if (isConnected && watchBatteryPercent != null) append(" · $watchBatteryPercent%")
            }
            AerionPill(
                text = connectedText,
                color = if (isConnected) AerionColors.Brand else AerionColors.TextMuted,
                background = if (isConnected) AerionColors.Brand.copy(alpha = 0.13f) else AerionColors.SurfaceRaised,
                dotColor = if (isConnected) AerionColors.Brand else AerionColors.TextMuted
            )
        }

        rideState.hrrCountdownSeconds?.let { countdown ->
            AerionCard(borderColor = AerionColors.Brand.copy(alpha = 0.3f)) {
                Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                    Column(Modifier.weight(1f)) {
                        Text("Heart-rate recovery · 1 min", color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = "${rideState.hrrDropBpm ?: 0} bpm drop so far · ${countdown}s remaining",
                            color = AerionColors.TextMuted,
                            fontSize = 12.sp,
                            modifier = Modifier.padding(top = 2.dp)
                        )
                    }
                    AerionPill(
                        text = "Dismiss",
                        color = AerionColors.Brand,
                        background = AerionColors.Brand.copy(alpha = 0.13f),
                        modifier = Modifier.clickable { onDismissHrr() }
                    )
                }
            }
        }

        // Primary Start a ride card
        AerionCard(
            containerColor = AerionColors.Surface,
            borderColor = AerionColors.Brand.copy(alpha = 0.25f),
            padding = PaddingValues(18.dp)
        ) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                Column(Modifier.weight(1f)) {
                    Text("Ready when you are", color = AerionColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                    Text(
                        text = "Start a ride",
                        color = AerionColors.TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.3).sp,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                    Text(
                        text = buildString {
                            activeRoute?.let { append("${it.journey.name} · %.1f km".format(it.journey.totalKm)) }
                            append(" · HR target $targetLow–$targetHigh bpm")
                        },
                        color = AerionColors.TextMuted,
                        fontSize = 13.sp,
                        modifier = Modifier.padding(top = 4.dp)
                    )
                }
                RouteArt(modifier = Modifier.size(86.dp), color = AerionColors.Spo2)
            }
            AerionPrimaryButton(
                text = if (startPending) "Connecting…" else "Start a ride",
                onClick = { showSetup = true },
                leadingIcon = Icons.Outlined.PlayArrow,
                enabled = !startPending,
                modifier = Modifier.padding(top = 14.dp)
            )
        }

        if (isTablet) {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1.42f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    RecentRidesSection(recentSessions, onOpenHistory)
                    SavedRoutesSection(
                        routes = routes,
                        activeRouteId = activeRouteId,
                        onNextRoute = onNextRoute,
                        onImportGpx = onImportGpx
                    )
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    RideSensorsCard(
                        isConnected = isConnected,
                        watchBatteryPercent = watchBatteryPercent,
                        statusMessage = statusMessage,
                        resistanceLevel = rideState.resistanceLevel,
                        onResistanceChange = onResistanceChange,
                        onOpenSettings = onOpenSettings
                    )
                }
            }
        } else {
            RecentRidesSection(recentSessions, onOpenHistory)
            SavedRoutesSection(
                routes = routes,
                activeRouteId = activeRouteId,
                onNextRoute = onNextRoute,
                onImportGpx = onImportGpx
            )
            RideSensorsCard(
                isConnected = isConnected,
                watchBatteryPercent = watchBatteryPercent,
                statusMessage = statusMessage,
                resistanceLevel = rideState.resistanceLevel,
                onResistanceChange = onResistanceChange,
                onOpenSettings = onOpenSettings
            )
        }
    }

    if (showSetup) {
        PreRideSetupSheet(
            modeIndoor = modeIndoor,
            onModeChange = { modeIndoor = it },
            activeRoute = activeRoute,
            targetLow = targetLow,
            targetHigh = targetHigh,
            resistanceLevel = rideState.resistanceLevel,
            onResistanceChange = onResistanceChange,
            isConnected = isConnected,
            watchBatteryPercent = watchBatteryPercent,
            startPending = startPending,
            onDismiss = { showSetup = false },
            onStart = {
                showSetup = false
                onStartOrToggle()
            }
        )
    }
}

@Composable
private fun RecentRidesSection(sessions: List<CyclingSession>, onOpenHistory: () -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AerionSectionHeader(title = "Recent rides", actionLabel = "See all", onAction = onOpenHistory)
        if (sessions.isEmpty()) {
            AerionCard(onClick = onOpenHistory) {
                Text("No rides yet", color = AerionColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "Tap Start a ride to record one.",
                    color = AerionColors.TextMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        } else {
            sessions.forEach { session ->
                AerionCard(onClick = onOpenHistory, padding = PaddingValues(12.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Box(
                            modifier = Modifier
                                .size(54.dp)
                                .clip(RoundedCornerShape(12.dp))
                                .background(AerionColors.SurfaceRaised),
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
                                text = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(session.startedAtMs)) +
                                    " · ${RideAnalytics.formatDuration(session.durationSeconds)} · Avg HR ${session.avgHr}",
                                color = AerionColors.TextMuted,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            AerionZoneBar(
                                below = session.timeBelowSeconds,
                                target = session.timeInTargetSeconds,
                                above = session.timeAboveSeconds,
                                modifier = Modifier.padding(top = 3.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun SavedRoutesSection(
    routes: List<SavedJourney>,
    activeRouteId: String,
    onNextRoute: () -> Unit,
    onImportGpx: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AerionSectionHeader(
            title = "Saved routes",
            actionLabel = "Import GPX",
            onAction = onImportGpx
        )
        AerionCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
            routes.forEachIndexed { index, route ->
                val active = route.id == activeRouteId
                if (index > 0) AerionDivider()
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { if (routes.size > 1) onNextRoute() }
                        .padding(vertical = 12.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    AerionIconChip(Icons.AutoMirrored.Outlined.DirectionsBike, if (active) AerionColors.Spo2 else AerionColors.TextMuted)
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = route.journey.name,
                                color = AerionColors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false)
                            )
                            if (active) {
                                AerionPill(text = "Active", color = AerionColors.Brand, background = AerionColors.Brand.copy(alpha = 0.13f))
                            }
                        }
                        Text(
                            text = "%.1f km".format(route.journey.totalKm) +
                                if (route.journey.hasElevation) " · elevation profile" else " · virtual route",
                            color = AerionColors.TextMuted,
                            fontSize = 12.sp
                        )
                    }
                    if (routes.size > 1) {
                        Text("›", color = AerionColors.TextSubtle, fontSize = 20.sp)
                    }
                }
            }
            if (routes.isEmpty()) {
                Text(
                    text = "No routes yet — import a GPX file to ride a virtual route.",
                    color = AerionColors.TextMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            }
        }
    }
}

@Composable
private fun RideSensorsCard(
    isConnected: Boolean,
    watchBatteryPercent: Int?,
    statusMessage: String,
    resistanceLevel: Int,
    onResistanceChange: (Int) -> Unit,
    onOpenSettings: () -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        AerionSectionHeader(title = "Bike & sensors", actionLabel = "Manage", onAction = onOpenSettings)
        AerionCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth().clickable { onOpenSettings() }.padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AerionIconChip(Icons.Outlined.FavoriteBorder, AerionColors.Heart)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Redmi Watch 2 Lite", color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = if (isConnected) {
                            "Connected" + (watchBatteryPercent?.let { " · $it% battery" } ?: "") + " · HR streaming ready"
                        } else {
                            statusMessage.ifBlank { "Disconnected" }
                        },
                        color = AerionColors.TextMuted,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
                Text("›", color = AerionColors.TextSubtle, fontSize = 20.sp)
            }
            AerionDivider()
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text("Resistance level", color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("LV 1–8 · $resistanceLevel active", color = AerionColors.TextMuted, fontSize = 12.sp)
                }
                ResistanceStepper(resistanceLevel, onResistanceChange)
            }
        }
    }
}

@Composable
private fun ResistanceStepper(level: Int, onChange: (Int) -> Unit) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(12.dp))
            .background(AerionColors.SurfaceRaised)
            .padding(3.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        StepperButton(Icons.Outlined.Remove) { onChange((level - 1).coerceIn(1, 8)) }
        Text(
            text = "LV $level",
            color = AerionColors.TextPrimary,
            fontSize = 13.sp,
            fontWeight = FontWeight.Bold,
            style = AerionTabular,
            textAlign = TextAlign.Center,
            modifier = Modifier.width(46.dp)
        )
        StepperButton(Icons.Outlined.Add) { onChange((level + 1).coerceIn(1, 8)) }
    }
}

@Composable
private fun StepperButton(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(32.dp)
            .clip(RoundedCornerShape(9.dp))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Icon(icon, contentDescription = null, tint = AerionColors.TextPrimary, modifier = Modifier.size(17.dp))
    }
}

@Composable
private fun RouteArt(modifier: Modifier = Modifier, color: Color) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val path = Path().apply {
            moveTo(w * 0.05f, h * 0.88f)
            cubicTo(w * 0.25f, h * 0.76f, w * 0.25f, h * 0.45f, w * 0.5f, h * 0.42f)
            cubicTo(w * 0.72f, h * 0.4f, w * 0.8f, h * 0.24f, w * 0.95f, h * 0.1f)
        }
        drawPath(path, color.copy(alpha = 0.22f), style = Stroke(width = w * 0.055f, cap = StrokeCap.Round))
        drawPath(path, color, style = Stroke(width = w * 0.022f, cap = StrokeCap.Round))
        drawCircle(AerionColors.Brand, radius = w * 0.05f, center = Offset(w * 0.05f, h * 0.88f))
        drawCircle(AerionColors.TextPrimary, radius = w * 0.045f, center = Offset(w * 0.95f, h * 0.1f))
    }
}

@Composable
private fun PreRideSetupSheet(
    modeIndoor: Boolean,
    onModeChange: (Boolean) -> Unit,
    activeRoute: SavedJourney?,
    targetLow: Int,
    targetHigh: Int,
    resistanceLevel: Int,
    onResistanceChange: (Int) -> Unit,
    isConnected: Boolean,
    watchBatteryPercent: Int?,
    startPending: Boolean,
    onDismiss: () -> Unit,
    onStart: () -> Unit
) {
    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(Color(0xAA02060A))
                .clickable(
                    interactionSource = remember { MutableInteractionSource() },
                    indication = null
                ) { onDismiss() },
            contentAlignment = Alignment.BottomCenter
        ) {
            Column(
                modifier = Modifier
                    .widthIn(max = 520.dp)
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    .background(AerionColors.Surface)
                    .border(1.dp, AerionColors.Border, RoundedCornerShape(topStart = 26.dp, topEnd = 26.dp))
                    .clickable(
                        interactionSource = remember { MutableInteractionSource() },
                        indication = null
                    ) {}
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                Box(
                    modifier = Modifier
                        .align(Alignment.CenterHorizontally)
                        .width(38.dp)
                        .height(4.dp)
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xFF2A3B48))
                )
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Start a ride",
                        color = AerionColors.TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = (-0.3).sp
                    )
                    AerionPill(
                        text = "Close",
                        color = AerionColors.TextMuted,
                        modifier = Modifier.clickable { onDismiss() }
                    )
                }
                AerionSegmented(
                    options = listOf("Indoor", "Outdoor"),
                    selectedIndex = if (modeIndoor) 0 else 1,
                    onSelect = { onModeChange(it == 0) },
                    modifier = Modifier.fillMaxWidth().padding(top = 14.dp)
                )
                SetupRow(
                    icon = Icons.Outlined.FavoriteBorder,
                    tint = AerionColors.Heart,
                    title = "Redmi Watch 2 Lite",
                    subtitle = if (isConnected) {
                        "Connected" + (watchBatteryPercent?.let { " · $it% battery" } ?: "") + " · HR streaming ready"
                    } else {
                        "Not connected · tap start to connect"
                    },
                    trailing = {
                        if (isConnected) {
                            AerionPill(
                                text = "Ready",
                                color = AerionColors.Brand,
                                background = AerionColors.Brand.copy(alpha = 0.13f),
                                dotColor = AerionColors.Brand
                            )
                        }
                    }
                )
                AerionDivider()
                SetupRow(
                    icon = Icons.AutoMirrored.Outlined.DirectionsBike,
                    tint = AerionColors.Spo2,
                    title = activeRoute?.journey?.name ?: "No route selected",
                    subtitle = activeRoute?.let {
                        (if (modeIndoor) "Virtual indoor route · " else "Route · ") +
                            "%.1f km".format(it.journey.totalKm)
                    } ?: "Import a GPX route from the Ride tab"
                )
                AerionDivider()
                SetupRow(
                    icon = Icons.Outlined.FavoriteBorder,
                    tint = AerionColors.Heart,
                    title = "Target HR $targetLow–$targetHigh bpm",
                    subtitle = "Your configured target range"
                )
                if (modeIndoor) {
                    AerionDivider()
                    SetupRow(
                        icon = Icons.Outlined.Add,
                        tint = AerionColors.Stress,
                        title = "Resistance level",
                        subtitle = "Starting level · adjust during ride"
                    ) {
                        ResistanceStepper(resistanceLevel, onResistanceChange)
                    }
                }
                AerionPrimaryButton(
                    text = when {
                        startPending -> "Connecting…"
                        isConnected -> "Start recording"
                        else -> "Connect & start"
                    },
                    onClick = onStart,
                    enabled = !startPending,
                    leadingIcon = Icons.Outlined.PlayArrow,
                    modifier = Modifier.padding(top = 16.dp, bottom = 14.dp)
                )
            }
        }
    }
}

@Composable
private fun SetupRow(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    tint: Color,
    title: String,
    subtitle: String,
    trailing: @Composable (() -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        AerionIconChip(icon, tint)
        Spacer(Modifier.width(12.dp))
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = subtitle,
                color = AerionColors.TextMuted,
                fontSize = 12.sp,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )
        }
        if (trailing != null) {
            Spacer(Modifier.width(8.dp))
            trailing()
        }
    }
}

@Composable
private fun LiveRideScreen(
    rideState: RideUiState,
    targetLow: Int,
    targetHigh: Int,
    ghostSpeedKmh: Float? = null,
    onTogglePause: () -> Unit,
    onFinish: () -> Unit,
    onAddLap: () -> Unit,
    onResistanceChange: (Int) -> Unit,
    modifier: Modifier = Modifier
) {
    var worldMode by remember { mutableStateOf(false) }
    val ghostGapKm: Float? = ghostSpeedKmh?.let {
        ((rideState.estimatedSpeedKmh.toFloat() - it) * rideState.elapsedSeconds / 3600f)
    }

    if (worldMode) {
        Box(modifier.fillMaxSize().background(Color(0xFF071017))) {
            RideWorldCanvas(
                modifier = Modifier.fillMaxSize(),
                running = rideState.isRunning,
                speedKmh = rideState.estimatedSpeedKmh.toFloat(),
                resistanceLevel = rideState.resistanceLevel,
                ghostGapKm = ghostGapKm
            )
            Column(
                modifier = Modifier.fillMaxSize().padding(horizontal = 14.dp, vertical = 10.dp)
            ) {
                LiveTopBar(rideState, worldMode = true, onModeChange = { worldMode = it })
                if (ghostSpeedKmh != null) {
                    val gapText = when {
                        ghostGapKm == null || abs(ghostGapKm) < 0.01f -> "alongside"
                        ghostGapKm > 0f -> "%.2f km ahead".format(ghostGapKm)
                        else -> "%.2f km behind".format(-ghostGapKm)
                    }
                    Box(
                        modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
                        contentAlignment = Alignment.Center
                    ) {
                        AerionPill(
                            text = "Ghost · best %.1f km/h · %s".format(ghostSpeedKmh, gapText),
                            color = AerionColors.Spo2,
                            background = Color(0xCC0B1219),
                            dotColor = AerionColors.Spo2
                        )
                    }
                }
                Spacer(Modifier.weight(1f))
                WorldStatsStrip(rideState)
                Spacer(Modifier.height(8.dp))
                LiveRouteStrip(rideState)
                Spacer(Modifier.height(8.dp))
                LiveControls(
                    rideState = rideState,
                    targetLow = targetLow,
                    targetHigh = targetHigh,
                    onTogglePause = onTogglePause,
                    onFinish = onFinish,
                    onAddLap = onAddLap,
                    onResistanceChange = onResistanceChange
                )
            }
        }
    } else {
        Column(modifier.fillMaxSize().background(
            Brush.verticalGradient(
                colors = listOf(Color(0xFF0C1922), AerionColors.Background, AerionColors.Background),
                endY = 900f
            )
        )) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState())
                    .padding(horizontal = 16.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                LiveTopBar(rideState, worldMode = false, onModeChange = { worldMode = it })
                Box(Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    ZonePill(rideState)
                }
                HeroHr(rideState)
                ZoneGauge(
                    bpm = rideState.smoothedHr ?: rideState.heartRate,
                    targetLow = targetLow,
                    targetHigh = targetHigh,
                    modifier = Modifier.fillMaxWidth().padding(horizontal = 4.dp)
                )
                LiveMetricRow(rideState)
                HrTraceCard(rideState)
                LiveRouteStrip(rideState)
                Spacer(Modifier.height(2.dp))
            }
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .background(Color(0xE60A0F14))
                    .padding(horizontal = 16.dp, vertical = 10.dp)
            ) {
                LiveControls(
                    rideState = rideState,
                    targetLow = targetLow,
                    targetHigh = targetHigh,
                    onTogglePause = onTogglePause,
                    onFinish = onFinish,
                    onAddLap = onAddLap,
                    onResistanceChange = onResistanceChange
                )
            }
        }
    }
}

@Composable
private fun LiveTopBar(rideState: RideUiState, worldMode: Boolean, onModeChange: (Boolean) -> Unit) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            val connected = rideState.isConnected
            AerionPill(
                text = if (connected) "Connected" else rideState.statusText.lowercase(Locale.getDefault()).replaceFirstChar { it.uppercase() },
                color = if (connected) AerionColors.Brand else AerionColors.TextMuted,
                background = if (connected) AerionColors.Brand.copy(alpha = 0.13f) else (if (worldMode) Color(0xCC0A141B) else AerionColors.SurfaceRaised),
                dotColor = if (connected) AerionColors.Brand else AerionColors.TextMuted
            )
            Text(
                text = formatDurationShort(rideState.elapsedSeconds),
                color = AerionColors.TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold,
                style = AerionTabular
            )
        }
        AerionSegmented(
            options = listOf("Cockpit", "World"),
            selectedIndex = if (worldMode) 1 else 0,
            onSelect = { onModeChange(it == 1) },
            modifier = Modifier.width(210.dp).align(Alignment.CenterHorizontally)
        )
    }
}

@Composable
private fun ZonePill(rideState: RideUiState) {
    val bpm = rideState.smoothedHr ?: rideState.heartRate
    val label = when {
        bpm == null -> "Waiting for heart rate"
        bpm < rideState.targetLow -> "Below target"
        bpm > rideState.targetHigh -> "Above target"
        else -> "In target"
    }
    val color = when {
        bpm == null -> AerionColors.TextMuted
        bpm < rideState.targetLow -> AerionColors.BelowSky
        bpm > rideState.targetHigh -> AerionColors.Stress
        else -> AerionColors.Brand
    }
    AerionPill(
        text = "$label · ${rideState.targetLow}–${rideState.targetHigh} bpm",
        color = color,
        background = color.copy(alpha = 0.13f),
        dotColor = color
    )
}

@Composable
private fun HeroHr(rideState: RideUiState) {
    val bpm = rideState.smoothedHr ?: rideState.heartRate
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.Center,
        verticalAlignment = Alignment.Bottom
    ) {
        Text(
            text = bpm?.toString() ?: "--",
            color = AerionColors.TextPrimary,
            fontSize = 76.sp,
            fontWeight = FontWeight.ExtraBold,
            letterSpacing = (-3.4).sp,
            lineHeight = 80.sp,
            style = AerionTabular
        )
        Text(
            text = " bpm",
            color = AerionColors.TextMuted,
            fontSize = 20.sp,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(bottom = 10.dp)
        )
    }
}

@Composable
private fun ZoneGauge(
    bpm: Int?,
    targetLow: Int,
    targetHigh: Int,
    modifier: Modifier = Modifier
) {
    Column(modifier) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(22.dp)
        ) {
            val w = size.width
            val cy = size.height / 2f
            val gap = 4f
            val total = w - gap * 3f
            val w1 = total * 0.33f
            val w2 = total * 0.33f
            val w3 = total * 0.25f
            val w4 = total * 0.09f
            val h = 9f
            fun drawSeg(x: Float, ww: Float, color: Color) {
                drawRoundRect(
                    color = color,
                    topLeft = Offset(x, cy - h / 2f),
                    size = androidx.compose.ui.geometry.Size(ww, h),
                    cornerRadius = androidx.compose.ui.geometry.CornerRadius(h / 2f)
                )
            }
            drawSeg(0f, w1, AerionColors.BelowSky)
            drawSeg(w1 + gap, w2, AerionColors.Brand)
            drawSeg(w1 + w2 + gap * 2, w3, AerionColors.Stress)
            drawSeg(w1 + w2 + w3 + gap * 3, w4, AerionColors.Heart)
            if (bpm != null) {
                val lowEdge = targetLow - 20f
                val highEdge = targetHigh + 20f
                val frac = when {
                    bpm <= targetLow -> ((bpm - lowEdge) / (targetLow - lowEdge).coerceAtLeast(1f)).coerceIn(0f, 1f) * 0.33f
                    bpm <= targetHigh -> 0.33f + ((bpm - targetLow).toFloat() / (targetHigh - targetLow).toFloat().coerceAtLeast(1f)).coerceIn(0f, 1f) * 0.33f
                    bpm <= targetHigh + 20 -> 0.66f + ((bpm - targetHigh) / 20f).coerceIn(0f, 1f) * 0.25f
                    else -> 0.91f + ((bpm - highEdge) / 20f).coerceIn(0f, 1f) * 0.09f
                }
                val x = w * frac.coerceIn(0f, 1f)
                drawCircle(AerionColors.Brand.copy(alpha = 0.2f), radius = 13f, center = Offset(x, cy))
                drawCircle(AerionColors.Brand, radius = 8f, center = Offset(x, cy))
                drawCircle(Color(0xFFEAFFF7), radius = 4f, center = Offset(x, cy))
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf(
                "${(targetLow - 20).coerceAtLeast(60)}",
                "$targetLow",
                "$targetHigh",
                "${targetHigh + 20}+"
            ).forEach {
                Text(it, color = AerionColors.TextSubtle, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, style = AerionTabular)
            }
        }
    }
}

@Composable
private fun LiveMetricRow(rideState: RideUiState) {
    val zoneTotal = rideState.timeBelowSeconds + rideState.timeInTargetSeconds + rideState.timeAboveSeconds
    val targetPct = if (zoneTotal > 0) rideState.timeInTargetSeconds * 100 / zoneTotal else 0
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp)
    ) {
        LiveMetricTile(
            label = "Time in target",
            value = formatDurationShort(rideState.timeInTargetSeconds),
            sub = if (zoneTotal > 0) "$targetPct%" else "—",
            subColor = AerionColors.Brand,
            modifier = Modifier.weight(1f)
        )
        LiveMetricTile(
            label = "Avg HR",
            value = rideState.avgHeartRate?.toString() ?: "--",
            sub = "bpm",
            modifier = Modifier.weight(1f)
        )
        if (rideState.cadenceRpm != null) {
            LiveMetricTile(
                label = "Cadence",
                value = rideState.cadenceRpm.toString(),
                sub = "rpm",
                subColor = AerionColors.Brand,
                modifier = Modifier.weight(1f)
            )
        } else {
            LiveMetricTile(
                label = "Power",
                value = rideState.estimatedWatts.toString(),
                sub = "W · est.",
                modifier = Modifier.weight(1f)
            )
        }
        LiveMetricTile(
            label = "Calories",
            value = rideState.estimatedKcal.toString(),
            sub = "kcal · est.",
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun LiveMetricTile(
    label: String,
    value: String,
    sub: String,
    modifier: Modifier = Modifier,
    subColor: Color = AerionColors.TextMuted
) {
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .background(AerionColors.Surface)
            .border(1.dp, AerionColors.Border, RoundedCornerShape(14.dp))
            .padding(vertical = 9.dp, horizontal = 3.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        Text(label, color = AerionColors.TextMuted, fontSize = 10.sp, lineHeight = 12.sp, fontWeight = FontWeight.Medium, maxLines = 1)
        Text(
            text = value,
            color = AerionColors.TextPrimary,
            fontSize = 17.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = (-0.3).sp,
            style = AerionTabular,
            maxLines = 1
        )
        Text(sub, color = subColor, fontSize = 10.sp, lineHeight = 12.sp, maxLines = 1)
    }
}

@Composable
private fun HrTraceCard(rideState: RideUiState) {
    AerionCard(padding = PaddingValues(14.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Heart rate", color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = "Target ${rideState.targetLow}–${rideState.targetHigh} bpm",
                color = AerionColors.TextMuted,
                fontSize = 12.sp
            )
        }
        val history = remember(rideState.hrHistory) { rideState.hrHistory.takeLast(180) }
        Box(Modifier.fillMaxWidth().height(136.dp).padding(top = 10.dp)) {
            Canvas(Modifier.fillMaxSize()) {
                val w = size.width
                val h = size.height
                val top = 6f
                val bottom = h - 6f
                val minHr = 70f
                val maxHr = 180f
                fun yOf(hr: Float): Float = bottom - ((hr - minHr) / (maxHr - minHr)).coerceIn(0f, 1f) * (bottom - top)
                // gridlines
                listOf(100f, 140f, 180f).forEach { v ->
                    val y = yOf(v)
                    drawLine(Color(0xFF1B2833), Offset(0f, y), Offset(w, y), strokeWidth = 1f)
                }
                // target band
                val bandTop = yOf(rideState.targetHigh.toFloat())
                val bandBottom = yOf(rideState.targetLow.toFloat())
                drawRect(
                    color = AerionColors.Brand.copy(alpha = 0.10f),
                    topLeft = Offset(0f, bandTop),
                    size = androidx.compose.ui.geometry.Size(w, bandBottom - bandTop)
                )
                if (history.size >= 2) {
                    val pts = history.mapIndexed { idx, hr ->
                        val x = if (history.size == 1) w else w * idx / (history.size - 1).toFloat()
                        Offset(x, yOf(hr.toFloat()))
                    }
                    // fill under line
                    val fill = Path().apply {
                        moveTo(pts.first().x, bottom)
                        pts.forEach { lineTo(it.x, it.y) }
                        lineTo(pts.last().x, bottom)
                        close()
                    }
                    drawPath(fill, color = AerionColors.Spo2.copy(alpha = 0.16f))
                    val line = Path().apply {
                        moveTo(pts.first().x, pts.first().y)
                        pts.drop(1).forEach { lineTo(it.x, it.y) }
                    }
                    drawPath(
                        line,
                        color = AerionColors.Spo2,
                        style = Stroke(width = 2.4f * density, cap = StrokeCap.Round, join = StrokeJoin.Round)
                    )
                    drawCircle(AerionColors.Spo2, radius = 4.5f * density, center = pts.last())
                } else {
                    drawLine(
                        AerionColors.Spo2.copy(alpha = 0.25f),
                        Offset(0f, yOf((rideState.smoothedHr ?: 110).toFloat())),
                        Offset(w, yOf((rideState.smoothedHr ?: 110).toFloat())),
                        strokeWidth = 2f
                    )
                }
            }
            Text("180", color = AerionColors.TextSubtle, fontSize = 9.sp, modifier = Modifier.align(Alignment.TopStart))
            Text("140", color = AerionColors.TextSubtle, fontSize = 9.sp, modifier = Modifier.align(Alignment.CenterStart))
            Text("100", color = AerionColors.TextSubtle, fontSize = 9.sp, modifier = Modifier.align(Alignment.BottomStart))
        }
        Row(
            modifier = Modifier.fillMaxWidth().padding(top = 2.dp),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Start", color = AerionColors.TextSubtle, fontSize = 9.sp)
            val total = formatDurationShort(rideState.elapsedSeconds)
            Text(total, color = AerionColors.TextSubtle, fontSize = 9.sp, style = AerionTabular)
        }
    }
}

@Composable
private fun LiveRouteStrip(rideState: RideUiState) {
    val journey = rideState.journey
    AerionCard(padding = PaddingValues(horizontal = 14.dp, vertical = 12.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = journey?.name ?: "No route",
                color = AerionColors.TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = journey?.let { "%.1f / %.1f km".format(it.completedKm, it.totalKm) } ?: "—",
                color = AerionColors.TextMuted,
                fontSize = 12.sp,
                fontWeight = FontWeight.SemiBold,
                style = AerionTabular
            )
        }
        AerionProgressBar(
            fraction = journey?.progressFraction ?: 0f,
            color = AerionColors.Spo2,
            modifier = Modifier.padding(top = 8.dp)
        )
    }
}

@Composable
private fun WorldStatsStrip(rideState: RideUiState) {
    val zoneTotal = rideState.timeBelowSeconds + rideState.timeInTargetSeconds + rideState.timeAboveSeconds
    val targetPct = if (zoneTotal > 0) rideState.timeInTargetSeconds * 100 / zoneTotal else 0
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(20.dp))
            .background(Color(0xDC0B1219))
            .border(1.dp, Color(0x17FFFFFF), RoundedCornerShape(20.dp))
            .padding(vertical = 12.dp, horizontal = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        WorldStat(
            label = "Heart rate",
            value = (rideState.smoothedHr ?: rideState.heartRate)?.let { "$it" } ?: "--",
            unit = "bpm",
            valueColor = AerionColors.Heart,
            modifier = Modifier.weight(1f)
        )
        Box(Modifier.width(1.dp).height(38.dp).background(AerionColors.Border))
        WorldStat(
            label = if (rideState.cadenceRpm != null) "Cadence" else "Power",
            value = rideState.cadenceRpm?.toString() ?: rideState.estimatedWatts.toString(),
            unit = if (rideState.cadenceRpm != null) "rpm" else "W · est.",
            valueColor = AerionColors.Brand,
            modifier = Modifier.weight(1f)
        )
        Box(Modifier.width(1.dp).height(38.dp).background(AerionColors.Border))
        WorldStat(
            label = "In target",
            value = formatDurationShort(rideState.timeInTargetSeconds),
            unit = if (zoneTotal > 0) "$targetPct%" else "",
            valueColor = AerionColors.TextPrimary,
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun WorldStat(
    label: String,
    value: String,
    unit: String,
    valueColor: Color,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Text(label, color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(value, color = valueColor, fontSize = 22.sp, fontWeight = FontWeight.Bold, style = AerionTabular, letterSpacing = (-0.4).sp)
            if (unit.isNotEmpty()) {
                Text(unit, color = AerionColors.TextMuted, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(start = 3.dp, bottom = 3.dp))
            }
        }
    }
}

@Composable
private fun LiveControls(
    rideState: RideUiState,
    targetLow: Int,
    targetHigh: Int,
    onTogglePause: () -> Unit,
    onFinish: () -> Unit,
    onAddLap: () -> Unit,
    onResistanceChange: (Int) -> Unit
) {
    Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
        if (rideState.hrrCountdownSeconds != null) {
            AerionCard(padding = PaddingValues(10.dp), borderColor = AerionColors.Brand.copy(alpha = 0.3f)) {
                Text(
                    text = "HR recovery ${rideState.hrrCountdownSeconds}s · ${rideState.hrrDropBpm ?: 0} bpm drop",
                    color = AerionColors.Brand,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.SemiBold
                )
            }
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text("Resistance", color = AerionColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
            Spacer(Modifier.width(8.dp))
            ResistanceStepper(rideState.resistanceLevel, onResistanceChange)
            Spacer(Modifier.weight(1f))
            Text(
                text = if (rideState.cadenceRpm != null) {
                    "${rideState.cadenceRpm} rpm"
                } else {
                    "${rideState.estimatedWatts} W · Est."
                },
                color = AerionColors.TextPrimary,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                style = AerionTabular
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            // Pause / Resume
            Row(
                modifier = Modifier
                    .weight(1.4f)
                    .height(50.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(AerionColors.Brand)
                    .clickable { onTogglePause() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(
                    imageVector = if (rideState.isRunning) Icons.Outlined.Pause else Icons.Outlined.PlayArrow,
                    contentDescription = null,
                    tint = AerionColors.OnBrand,
                    modifier = Modifier.size(19.dp)
                )
                Spacer(Modifier.width(6.dp))
                Text(
                    text = if (rideState.isRunning) "Pause" else "Resume",
                    color = AerionColors.OnBrand,
                    fontSize = 14.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            // Lap
            Row(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(AerionColors.SurfaceRaised)
                    .border(1.dp, AerionColors.Border, RoundedCornerShape(14.dp))
                    .clickable { onAddLap() },
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.Center
            ) {
                Icon(Icons.Outlined.Flag, contentDescription = null, tint = AerionColors.TextPrimary, modifier = Modifier.size(18.dp))
                Spacer(Modifier.width(5.dp))
                Text("Lap", color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
            // Finish
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(50.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(Color(0xFF2A1A20))
                    .border(1.dp, AerionColors.Heart.copy(alpha = 0.3f), RoundedCornerShape(14.dp))
                    .clickable { onFinish() },
                contentAlignment = Alignment.Center
            ) {
                Text("Finish", color = Color(0xFFFF8A95), fontSize = 14.sp, fontWeight = FontWeight.Bold)
            }
        }
    }
}

@Composable
private fun RideWorldCanvas(
    modifier: Modifier = Modifier,
    running: Boolean,
    speedKmh: Float,
    resistanceLevel: Int,
    ghostGapKm: Float? = null
) {
    val buildings = remember {
        val rnd = Random(12172026L)
        val list = ArrayList<WorldBuilding>()
        listOf(-1, 1).forEach { side ->
            val perSide = 9
            val slot = 15f / perSide
            val order = (0 until perSide).toMutableList()
            for (i in order.lastIndex downTo 1) {
                val j = rnd.nextInt(i + 1)
                val tmp = order[i]; order[i] = order[j]; order[j] = tmp
            }
            for (k in 0 until perSide) {
                val z0 = order[k] * slot + rnd.nextFloat() * slot * 0.55f + 0.3f
                val sIn = (1.26f + rnd.nextFloat() * 0.16f) * side
                val wid = 0.7f + rnd.nextFloat() * 0.62f
                val dep = 0.8f + rnd.nextFloat() * 1.25f
                val hf = 0.62f + rnd.nextFloat() * 1.12f
                val pal = rnd.nextInt(WorldPalettes.size)
                list.add(WorldBuilding(z0, side, sIn, sIn + side * wid, dep, hf, pal))
            }
        }
        list
    }
    val skyline = remember {
        val rnd = Random(77L)
        (0 until 26).map { i ->
            Triple(i * 16f - 8f + rnd.nextFloat() * 6f, 10f + rnd.nextFloat() * 10f, 8f + rnd.nextFloat() * 26f)
        }
    }
    var travel by remember { mutableFloatStateOf(0f) }
    var crank by remember { mutableFloatStateOf(306f) }
    LaunchedEffect(running, speedKmh) {
        if (!running) return@LaunchedEffect
        var last = 1010101010L
        while (true) {
            withFrameNanos { now ->
                if (last != 1010101010L) {
                    val dt = ((now - last) / 1_000_000_000f).coerceIn(0f, 0.05f)
                    val speedScale = (speedKmh.coerceAtLeast(8f) / 17.8f).coerceIn(0.5f, 2.2f)
                    travel += dt * 1.55f * speedScale
                    crank += dt * 84f / 60f * 2f * PI.toFloat() * 0.55f
                }
                last = now
            }
        }
    }

    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val horizon = h * 0.34f
        val cx = w * 0.5f
        val f = 1.55f
        val zRange = 15f
        val unit = h / 812f

        fun pr(z: Float): Float = f / (f + max(z, 0.04f))
        fun gy(p: Float): Float = horizon + (h - horizon) * p * p
        fun halfRoad(p: Float): Float = w * (0.0256f + 0.528f * p * p)
        fun sx(s: Float, p: Float): Float = cx + s * halfRoad(p)
        fun bh(p: Float, hf: Float): Float = h * 0.138f * p.pow(1.5f) * hf
        fun wrapZ(z: Float): Float = ((z % zRange) + zRange) % zRange

        // sky
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color(0xFF040B10), Color(0xFF08151D), Color(0xFF0F2630)),
                startY = 0f,
                endY = horizon + h * 0.06f
            ),
            size = androidx.compose.ui.geometry.Size(w, horizon + h * 0.08f)
        )
        // soft horizon glow
        drawRect(
            brush = Brush.radialGradient(
                colors = listOf(AerionColors.Spo2.copy(alpha = 0.16f), AerionColors.Brand.copy(alpha = 0.05f), Color.Transparent),
                center = Offset(cx, horizon),
                radius = w * 0.62f
            ),
            topLeft = Offset(0f, 0f),
            size = androidx.compose.ui.geometry.Size(w, horizon + h * 0.1f)
        )
        // distant skyline
        skyline.forEach { (x, bw, bhh) ->
            drawRect(
                color = Color(0xEB0B1820),
                topLeft = Offset((x / 390f) * w, horizon - bhh * unit),
                size = androidx.compose.ui.geometry.Size(bw * unit, (bhh + 4f) * unit)
            )
        }
        // ground base
        drawRect(color = Color(0xFF0A141B), topLeft = Offset(0f, horizon), size = androidx.compose.ui.geometry.Size(w, h - horizon))

        fun groundBand(s1: Float, s2: Float, color: Color) {
            val path = Path()
            var first = true
            var p = 0f
            while (p <= 1.0001f) {
                val x = sx(s1, min(p, 1f)); val y = gy(min(p, 1f))
                if (first) { path.moveTo(x, y); first = false } else path.lineTo(x, y)
                p += 0.05f
            }
            p = 1f
            while (p >= -0.0001f) {
                val p2 = max(p, 0f)
                path.lineTo(sx(s2, p2), gy(p2))
                p -= 0.05f
            }
            path.close()
            drawPath(path, color)
        }
        groundBand(1.02f, 1.30f, Color(0xFF0F1C25))
        groundBand(-1.30f, -1.02f, Color(0xFF0F1C25))
        // road
        val roadPath = Path()
        var first = true
        var p = 0f
        while (p <= 1.0001f) {
            val pp = min(p, 1f)
            val x = sx(-1f, pp); val y = gy(pp)
            if (first) { roadPath.moveTo(x, y); first = false } else roadPath.lineTo(x, y)
            p += 0.05f
        }
        p = 1f
        while (p >= -0.0001f) {
            val pp = max(p, 0f)
            roadPath.lineTo(sx(1f, pp), gy(pp))
            p -= 0.05f
        }
        roadPath.close()
        drawPath(
            roadPath,
            brush = Brush.verticalGradient(
                colors = listOf(Color(0xFF0A141B), Color(0xFF12202A), Color(0xFF1B2C37)),
                startY = horizon,
                endY = h
            )
        )
        groundBand(0.968f, 0.992f, AerionColors.TextMuted.copy(alpha = 0.30f))
        groundBand(-0.992f, -0.968f, AerionColors.TextMuted.copy(alpha = 0.30f))

        // center dashes
        val spacing = 1.35f
        val dashLen = 0.5f
        val rem = ((travel % spacing) + spacing) % spacing
        for (k in 1..12) {
            val zN = k * spacing - rem
            if (zN < 0.10f || zN > 12.8f) continue
            val zF = zN + dashLen
            val pN = pr(zN); val pF = pr(zF)
            val yN = gy(pN); val yF = gy(pF)
            val wN = (1.2f + 5.2f * pN) * unit; val wF = (1.2f + 5.2f * pF) * unit
            val path = Path().apply {
                moveTo(cx - wF, yF); lineTo(cx + wF, yF); lineTo(cx + wN, yN); lineTo(cx - wN, yN); close()
            }
            drawPath(path, Color(0x66E9F1F7))
        }

        // buildings far to near
        val visible = buildings.map { it to wrapZ(it.z0 - travel) }
            .filter { it.second > 0.09f && it.second < zRange - 0.12f }
            .sortedByDescending { it.second }
        visible.forEach { (b, z) ->
            val pn = pr(z); val pf = pr(z + b.depth)
            val yn = gy(pn); val yf = gy(pf)
            val hn = bh(pn, b.heightFactor); val hf = bh(pf, b.heightFactor)
            val nIn = sx(b.sIn, pn); val nOut = sx(b.sOut, pn)
            val fIn = sx(b.sIn, pf); val fOut = sx(b.sOut, pf)
            val pal = WorldPalettes[b.palette]

            fun poly(points: List<Offset>, color: Color) {
                val path = Path().apply {
                    moveTo(points[0].x, points[0].y)
                    points.drop(1).forEach { lineTo(it.x, it.y) }
                    close()
                }
                drawPath(path, color)
            }
            // road-facing wall
            poly(listOf(Offset(fIn, yf - hf), Offset(nIn, yn - hn), Offset(nIn, yn), Offset(fIn, yf)), pal.wall)
            // windows on road-facing wall
            fun wallPoint(wf: Float, v: Float): Offset {
                val x = nIn * (1f - wf) + fIn * wf
                val yb = yn * (1f - wf) + yf * wf
                val yt = (yn - hn) * (1f - wf) + (yf - hf) * wf
                return Offset(x, yt + (yb - yt) * v)
            }
            for (c in 0..2) {
                for (r in 0..2) {
                    if (((c * 7 + r * 3 + b.palette + b.z0.toInt()) % 5) == 0) continue
                    val w0 = 0.16f + c * 0.27f
                    val w1 = w0 + 0.12f
                    val vTop = 0.16f + r * 0.25f
                    val vBot = vTop + 0.11f
                    poly(
                        listOf(wallPoint(w0, vTop), wallPoint(w1, vTop), wallPoint(w1, vBot), wallPoint(w0, vBot)),
                        if ((c + r + b.palette) % 4 == 0) Color(0x66FFC857) else Color(0x285CC8FF)
                    )
                }
            }
            // camera-facing wall
            poly(listOf(Offset(nIn, yn - hn), Offset(nOut, yn - hn), Offset(nOut, yn), Offset(nIn, yn)), pal.front)
            // roof
            poly(listOf(Offset(nIn, yn - hn), Offset(nOut, yn - hn), Offset(fOut, yf - hf), Offset(fIn, yf - hf)), pal.roof)
            if (abs(nIn - nOut) > 2f) {
                drawLine(
                    Color(0x2992BED2),
                    Offset(nIn, yn - hn),
                    Offset(fIn, yf - hf),
                    strokeWidth = 1f
                )
            }
        }

        // bottom legibility gradient
        drawRect(
            brush = Brush.verticalGradient(
                colors = listOf(Color.Transparent, Color(0xA0060B10)),
                startY = h * 0.62f,
                endY = h
            ),
            topLeft = Offset(0f, h * 0.62f),
            size = androidx.compose.ui.geometry.Size(w, h * 0.38f)
        )

        // ghost rider (personal best pace) + main cyclist
        val scaleFactor = unit
        if (ghostGapKm != null) {
            val ghostShiftDesign = (ghostGapKm * 900f).coerceIn(-52f, 52f)
            translate(left = cx + 34f * scaleFactor, top = ghostShiftDesign * scaleFactor) {
                scale(scaleX = scaleFactor, scaleY = scaleFactor, pivot = Offset(0f, 0f)) {
                    drawCyclist(crank * 0.92f, ghost = true)
                }
            }
        }
        translate(left = cx, top = 0f) {
            scale(scaleX = scaleFactor, scaleY = scaleFactor, pivot = Offset(0f, 0f)) {
                drawCyclist(crank)
            }
        }
    }
}

private fun DrawScope.drawCyclist(a: Float, cx: Float = 0f, ghost: Boolean = false) {
    val shadowColor = if (ghost) Color(0x22000000) else Color(0x6B000000)
    val farWheelColor = if (ghost) Color(0x66DAE8F0) else Color(0x52DAE8F0)
    val handleColor = if (ghost) Color(0x99DCE8F0) else Color(0xFFDCE8F0)
    val frameColor = if (ghost) Color(0x8C5CC8FF) else AerionColors.Brand
    val rearWheelColor = if (ghost) Color(0x99BFE8FF) else AerionColors.TextPrimary
    val spokeColor = if (ghost) Color(0x559FB0BD) else Color(0x738EA0AE)
    val legFar = if (ghost) Color(0x6622333E) else Color(0xFF22333E)
    val legNear = if (ghost) Color(0x732B3F4C) else Color(0xFF2B3F4C)
    val shoeColor = if (ghost) Color(0x99BFE8FF) else AerionColors.TextPrimary
    val jerseyColor = if (ghost) Color(0x735CC8FF) else Color(0xFF2EC79A)
    val stripeColor = if (ghost) Color(0x33052018) else Color(0x6B052018)
    val armColor = if (ghost) Color(0x99E3EEF5) else Color(0xFFE3EEF5)
    val helmetColor = if (ghost) Color(0xB3BFE8FF) else AerionColors.TextPrimary
    val bob = sin(a * 2f) * 1.2f
    val yShift = -210f + bob
    fun y(v: Float) = v + yShift
    // shadow
    drawOval(
        color = shadowColor,
        topLeft = Offset(cx - 46f, y(748f)),
        size = androidx.compose.ui.geometry.Size(92f, 18f)
    )
    // far front wheel
    drawOval(
        color = farWheelColor,
        topLeft = Offset(cx - 6.5f, y(656f)),
        size = androidx.compose.ui.geometry.Size(13f, 46f),
        style = Stroke(width = 4f)
    )
    // handlebar
    drawLine(handleColor, Offset(cx - 32f, y(641f)), Offset(cx + 32f, y(641f)), strokeWidth = 5f, cap = StrokeCap.Round)
    // stem
    drawLine(frameColor, Offset(cx, y(641f)), Offset(cx, y(666f)), strokeWidth = 4f, cap = StrokeCap.Round)
    // rear wheel
    drawOval(
        color = rearWheelColor,
        topLeft = Offset(cx - 10f, y(672f)),
        size = androidx.compose.ui.geometry.Size(20f, 70f),
        style = Stroke(width = 5f)
    )
    drawLine(spokeColor, Offset(cx, y(677f)), Offset(cx, y(737f)), strokeWidth = 1.4f)
    drawLine(spokeColor, Offset(cx - 8f, y(700f)), Offset(cx + 8f, y(714f)), strokeWidth = 1.4f)
    drawLine(spokeColor, Offset(cx + 8f, y(700f)), Offset(cx - 8f, y(714f)), strokeWidth = 1.4f)
    // frame stays
    drawLine(frameColor, Offset(cx, y(707f)), Offset(cx - 12f, y(676f)), strokeWidth = 4.5f, cap = StrokeCap.Round)
    drawLine(frameColor, Offset(cx - 12f, y(676f)), Offset(cx, y(667f)), strokeWidth = 4.5f, cap = StrokeCap.Round)
    drawLine(frameColor, Offset(cx, y(707f)), Offset(cx + 12f, y(676f)), strokeWidth = 4.5f, cap = StrokeCap.Round)
    drawLine(frameColor, Offset(cx + 12f, y(676f)), Offset(cx, y(667f)), strokeWidth = 4.5f, cap = StrokeCap.Round)
    // legs
    val hipL = Offset(cx - 8f, y(662f)); val hipR = Offset(cx + 8f, y(662f))
    val pedL = Offset(cx + cos(a) * 15f, y(681f + sin(a) * 4f))
    val pedR = Offset(cx - cos(a) * 15f, y(681f - sin(a) * 4f))
    fun leg(hip: Offset, ped: Offset, color: Color) {
        val knee = Offset(
            (hip.x + ped.x) / 2f + (if (ped.x < cx) -7f else 7f),
            (hip.y + ped.y) / 2f - 5f
        )
        val path = Path().apply {
            moveTo(hip.x, hip.y); lineTo(knee.x, knee.y); lineTo(ped.x, ped.y)
        }
        drawPath(path, color, style = Stroke(width = 8.5f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        drawCircle(shoeColor, radius = 4f, center = ped)
    }
    leg(hipL, pedL, legFar)
    leg(hipR, pedR, legNear)
    // torso
    val torso = Path().apply {
        val l = cx - 19f; val t = y(619f); val r = cx + 19f; val b = y(665f); val rad = 14f
        moveTo(l + rad, t); lineTo(r - rad, t); quadraticBezierTo(r, t, r, t + rad)
        lineTo(r, b - rad); quadraticBezierTo(r, b, r - rad, b); lineTo(l + rad, b)
        quadraticBezierTo(l, b, l, b - rad); lineTo(l, t + rad); quadraticBezierTo(l, t, l + rad, t); close()
    }
    drawPath(torso, jerseyColor)
    // back stripe
    drawRoundRect(
        color = stripeColor,
        topLeft = Offset(cx - 3f, y(625f)),
        size = androidx.compose.ui.geometry.Size(6f, 34f),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(3f, 3f)
    )
    // arms
    val arms = Path().apply {
        moveTo(cx - 17f, y(630f)); lineTo(cx - 27f, y(638f)); lineTo(cx - 31f, y(640f))
        moveTo(cx + 17f, y(630f)); lineTo(cx + 27f, y(638f)); lineTo(cx + 31f, y(640f))
    }
    drawPath(arms, armColor, style = Stroke(width = 7f, cap = StrokeCap.Round, join = StrokeJoin.Round))
    // helmet
    drawCircle(helmetColor, radius = 15f, center = Offset(cx, y(602f)))
    drawLine(Color(0x800A0F14), Offset(cx - 6f, y(591f)), Offset(cx - 4f, y(600f)), strokeWidth = 2f, cap = StrokeCap.Round)
    drawLine(Color(0x800A0F14), Offset(cx, y(589f)), Offset(cx, y(599f)), strokeWidth = 2f, cap = StrokeCap.Round)
    drawLine(Color(0x800A0F14), Offset(cx + 6f, y(591f)), Offset(cx + 4f, y(600f)), strokeWidth = 2f, cap = StrokeCap.Round)
    // helmet band
    val band = Path().apply {
        moveTo(cx - 13f, y(610f)); quadraticBezierTo(cx, y(615f), cx + 13f, y(610f))
    }
    drawPath(band, frameColor, style = Stroke(width = 3f, cap = StrokeCap.Round))
}

private fun formatMinutesTotal(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return if (h > 0) "${h}h ${m.toString().padStart(2, '0')}m" else "${m}m"
}
