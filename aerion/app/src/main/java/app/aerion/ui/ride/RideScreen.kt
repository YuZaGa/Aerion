package app.aerion.ui.ride

import android.content.res.Configuration
import android.graphics.Paint
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.nativeCanvas
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.data.RideAnalytics
import app.aerion.data.VirtualJourney
import app.aerion.ui.theme.AerionColors

data class RideUiState(
    val heartRate: Int? = null,
    val smoothedHr: Int? = null,
    val targetLow: Int = 120,
    val targetHigh: Int = 140,
    val elapsedSeconds: Int = 0,
    val timeBelowSeconds: Int = 0,
    val timeInTargetSeconds: Int = 0,
    val timeAboveSeconds: Int = 0,
    val avgHeartRate: Int? = null,
    val minHeartRate: Int? = null,
    val maxHeartRate: Int? = null,
    val cardiacDriftPercent: Float? = null,
    val isConnected: Boolean = false,
    val isLiveStreaming: Boolean = false,
    /** Connected + streaming, but the watch is reporting 0 bpm (not worn / no signal). */
    val isHrSignalMissing: Boolean = false,
    val watchBuzzEnabled: Boolean = false,
    val statusText: String = "DISCONNECTED",
    val isRunning: Boolean = false,
    /** True between Start and Finish, including while paused. */
    val hasActiveSession: Boolean = false,
    /** True while waiting for the watch to connect before starting/resuming. */
    val isStartPending: Boolean = false,
    val hrrCountdownSeconds: Int? = null,
    val hrrDropBpm: Int? = null,
    val hrHistory: List<Int> = emptyList(),
    val lapIndices: List<Int> = emptyList(),
    val journey: VirtualJourney? = null,
    val resistanceLevel: Int = 3,
    val recommendedLevel: Int = 3,
    val estimatedWatts: Int = 0,
    val estimatedSpeedKmh: Double = 0.0,
    val estimatedKcal: Int = 0,
    /** Measured cadence from an external sensor; null until a sensor is paired. */
    val cadenceRpm: Int? = null
)

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun RideScreen(
    state: RideUiState,
    onTogglePause: () -> Unit = {},
    onFinish: () -> Unit = {},
    onConnectionClick: () -> Unit = {},
    onToggleLiveStream: () -> Unit = {},
    onToggleWatchBuzz: () -> Unit = {},
    onAddLap: () -> Unit = {},
    onResistanceChange: (Int) -> Unit = {},
    onImportGpx: () -> Unit = {},
    onSwitchToMap: () -> Unit = {},
    onDismissHrr: () -> Unit = {}
) {
    var showElevationInPortrait by remember { mutableStateOf(false) }
    var isDimmed by remember { mutableStateOf(false) }
    // 0 = 1m (60 pts), 1 = 5m (300 pts), 2 = ALL
    var chartWindowMode by remember { mutableIntStateOf(1) }

    val displayHr = state.smoothedHr ?: state.heartRate
    val targetColor = when {
        displayHr == null -> AerionColors.TextMuted
        displayHr < state.targetLow -> AerionColors.BelowSky
        displayHr <= state.targetHigh -> AerionColors.TargetGreen
        else -> AerionColors.AboveCoral
    }
    val zoneColor by animateColorAsState(targetColor, label = "zoneColor")
    val baseZoneLabel = when {
        displayHr == null -> "WAITING FOR WATCH"
        displayHr < state.targetLow -> "BELOW TARGET"
        displayHr <= state.targetHigh -> "IN TARGET RANGE"
        else -> "ABOVE TARGET"
    }
    val isPaused = state.hasActiveSession && !state.isRunning
    val zoneLabel = when {
        state.isStartPending -> "STARTING WHEN WATCH CONNECTS"
        isPaused -> if (displayHr == null) "PAUSED · NO HR" else "PAUSED · $baseZoneLabel"
        displayHr == null && state.isHrSignalMissing -> "NO HR SIGNAL · CHECK WATCH"
        displayHr == null && state.isConnected && !state.isLiveStreaming -> "LIVE FEED OFF"
        displayHr == null -> "WAITING FOR WATCH"
        else -> baseZoneLabel
    }

    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    val (visibleSamples, visibleLaps) = remember(state.hrHistory, state.lapIndices, chartWindowMode) {
        val windowSize = when (chartWindowMode) {
            0 -> 60
            1 -> 300
            else -> Int.MAX_VALUE
        }
        val startOffset = (state.hrHistory.size - windowSize).coerceAtLeast(0)
        val sliced = state.hrHistory.drop(startOffset)
        val laps = state.lapIndices.mapNotNull { idx ->
            val shifted = idx - startOffset
            if (shifted in 0..sliced.lastIndex) shifted else null
        }
        sliced to laps
    }
    val allChartSeconds = if (state.hasActiveSession) {
        maxOf(state.elapsedSeconds, state.hrHistory.size)
    } else {
        state.hrHistory.size
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(AerionColors.Background)
                .padding(horizontal = 20.dp, vertical = 14.dp)
        ) {
            // Header toolbar. FlowRow keeps every control reachable on phones without
            // letting long connection messages push the action pills off-screen.
            FlowRow(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                HeaderPill(
                    text = if (state.isConnected) "● ${state.statusText}" else "○ ${state.statusText}",
                    color = if (state.isConnected) AerionColors.TargetGreen else AerionColors.TextMuted,
                    bg = AerionColors.Surface,
                    onClick = onConnectionClick
                )
                if (state.journey != null) {
                    HeaderPill(
                        text = "FULL MAP",
                        color = AerionColors.BelowSky,
                        bg = AerionColors.BelowSky.copy(alpha = 0.14f),
                        onClick = onSwitchToMap
                    )
                }
                if (state.isRunning) {
                    HeaderPill(
                        text = if (state.lapIndices.isEmpty()) "LAP" else "LAP ${state.lapIndices.size}",
                        color = AerionColors.LoadAmber,
                        bg = AerionColors.LoadAmber.copy(alpha = 0.14f),
                        onClick = onAddLap
                    )
                }
                if (state.isConnected) {
                    HeaderPill(
                        text = if (state.watchBuzzEnabled) "BUZZ ON" else "BUZZ",
                        color = if (state.watchBuzzEnabled) AerionColors.SleepIndigo else AerionColors.TextMuted,
                        bg = if (state.watchBuzzEnabled) AerionColors.SleepIndigo.copy(alpha = 0.16f) else AerionColors.Surface,
                        onClick = onToggleWatchBuzz
                    )
                }
                HeaderPill(
                    text = if (isDimmed) "BRIGHT" else "DIM",
                    color = if (isDimmed) AerionColors.LoadAmber else AerionColors.TextMuted,
                    bg = AerionColors.Surface,
                    onClick = { isDimmed = !isDimmed }
                )
                if (state.isConnected) {
                    HeaderPill(
                        text = if (state.isLiveStreaming) "LIVE ON" else "LIVE OFF",
                        color = if (state.isLiveStreaming) AerionColors.TargetGreen else AerionColors.TextMuted,
                        bg = if (state.isLiveStreaming) AerionColors.TargetGreen.copy(alpha = 0.16f) else AerionColors.Surface,
                        onClick = onToggleLiveStream
                    )
                }
            }

            // Optional HRR 60s recovery banner
            if (state.hrrCountdownSeconds != null) {
                Spacer(modifier = Modifier.height(10.dp))
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(18.dp),
                    border = BorderStroke(1.dp, AerionColors.SleepIndigo.copy(alpha = 0.4f)),
                    colors = CardDefaults.cardColors(containerColor = AerionColors.SurfaceElevated)
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (state.hrrCountdownSeconds > 0) {
                                "HR Recovery: ${state.hrrCountdownSeconds}s left (drop ${state.hrrDropBpm ?: 0} bpm)"
                            } else {
                                "HRR 60s saved: −${state.hrrDropBpm ?: 0} bpm"
                            },
                            color = AerionColors.SleepIndigo,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Text(
                            text = "OK",
                            color = AerionColors.TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { onDismissHrr() }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            if (isLandscape) {
                // Two-column cockpit for Xiaomi Pad 6 / Phone Landscape
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(24.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(0.42f)
                            .fillMaxHeight()
                            .padding(vertical = 8.dp),
                        verticalArrangement = Arrangement.SpaceBetween,
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Spacer(modifier = Modifier.height(8.dp))
                        HeroBpmBlock(displayHr, zoneColor, zoneLabel, state.targetLow, state.targetHigh, isPaused)
                        ActionButtonsRow(
                            isRunning = state.isRunning,
                            hasActiveSession = state.hasActiveSession,
                            isStartPending = state.isStartPending,
                            onTogglePause = onTogglePause,
                            onFinish = onFinish
                        )
                    }
                    Column(
                        modifier = Modifier
                            .weight(0.58f)
                            .fillMaxHeight()
                            .padding(vertical = 4.dp),
                        verticalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        MetricsStrip(state)
                        ZoneBreakdownBlock(
                            state.timeBelowSeconds,
                            state.timeInTargetSeconds,
                            state.timeAboveSeconds
                        )
                        HrTraceCard(
                            samples = visibleSamples,
                            lapIndices = visibleLaps,
                            targetLow = state.targetLow,
                            targetHigh = state.targetHigh,
                            minHr = state.minHeartRate,
                            maxHr = state.maxHeartRate,
                            windowMode = chartWindowMode,
                            onWindowModeChange = { chartWindowMode = it },
                            allSeconds = allChartSeconds,
                            isPreview = !state.hasActiveSession,
                            lineColor = zoneColor,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        )
                        state.journey?.let { journey ->
                            JourneyCard(
                                journey = journey,
                                resistanceLevel = state.resistanceLevel,
                                recommendedLevel = state.recommendedLevel,
                                estimatedWatts = state.estimatedWatts,
                                estimatedSpeedKmh = state.estimatedSpeedKmh,
                                estimatedKcal = state.estimatedKcal,
                                onResistanceChange = onResistanceChange,
                                onImportGpx = onImportGpx
                            )
                        }
                    }
                }
            } else {
                // Scrollable Phone Portrait layout
                Column(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxWidth()
                        .verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    HeroBpmBlock(displayHr, zoneColor, zoneLabel, state.targetLow, state.targetHigh, isPaused)
                    MetricsStrip(state)
                    ZoneBreakdownBlock(
                        state.timeBelowSeconds,
                        state.timeInTargetSeconds,
                        state.timeAboveSeconds
                    )
                    if (state.journey != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(50))
                                .background(AerionColors.Surface)
                                .padding(4.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            ToggleTab("HR TRACE", !showElevationInPortrait, { showElevationInPortrait = false }, Modifier.weight(1f))
                            ToggleTab("ROUTE & ELEV", showElevationInPortrait, { showElevationInPortrait = true }, Modifier.weight(1f))
                        }
                    }
                    if (showElevationInPortrait && state.journey != null) {
                        JourneyCard(
                            journey = state.journey,
                            resistanceLevel = state.resistanceLevel,
                            recommendedLevel = state.recommendedLevel,
                            estimatedWatts = state.estimatedWatts,
                            estimatedSpeedKmh = state.estimatedSpeedKmh,
                            estimatedKcal = state.estimatedKcal,
                            onResistanceChange = onResistanceChange,
                            onImportGpx = onImportGpx
                        )
                    } else {
                        HrTraceCard(
                            samples = visibleSamples,
                            lapIndices = visibleLaps,
                            targetLow = state.targetLow,
                            targetHigh = state.targetHigh,
                            minHr = state.minHeartRate,
                            maxHr = state.maxHeartRate,
                            windowMode = chartWindowMode,
                            onWindowModeChange = { chartWindowMode = it },
                            allSeconds = allChartSeconds,
                            isPreview = !state.hasActiveSession,
                            lineColor = zoneColor,
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(200.dp)
                        )
                    }
                    ActionButtonsRow(
                        isRunning = state.isRunning,
                        hasActiveSession = state.hasActiveSession,
                        isStartPending = state.isStartPending,
                        onTogglePause = onTogglePause,
                        onFinish = onFinish
                    )
                    Spacer(modifier = Modifier.height(6.dp))
                }
            }
        }

        // Glare-free dim scrim overlay for dark-room rides
        if (isDimmed) {
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(Color.Black.copy(alpha = 0.58f))
                    .clickable { isDimmed = false }
            )
        }
    }
}

@Composable
private fun HeaderPill(text: String, color: Color, bg: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(bg)
            .clickable { onClick() }
            .padding(horizontal = 11.dp, vertical = 6.dp)
    ) {
        Text(
            text = text,
            color = color,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.5.sp,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis
        )
    }
}

@Composable
private fun HeroBpmBlock(
    displayHr: Int?,
    zoneColor: Color,
    zoneLabel: String,
    targetLow: Int,
    targetHigh: Int,
    isPaused: Boolean = false
) {
    val compact = LocalConfiguration.current.screenWidthDp < 520
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.radialGradient(
                    colors = listOf(zoneColor.copy(alpha = 0.16f), Color.Transparent),
                    radius = 400f
                )
            )
            .padding(vertical = if (compact) 2.dp else 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .alpha(if (isPaused) 0.55f else 1f),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = displayHr?.toString() ?: "--",
                color = zoneColor,
                fontSize = if (compact) 84.sp else 112.sp,
                fontWeight = FontWeight.Bold,
                lineHeight = if (compact) 88.sp else 116.sp,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
            Text(
                text = "BPM",
                color = AerionColors.TextMuted,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 2.5.sp
            )
            Spacer(modifier = Modifier.height(if (compact) 8.dp else 14.dp))

            // Horizontal Zone Gauge with live glowing position dot
            ZoneGaugeBar(
                bpm = displayHr,
                targetLow = targetLow,
                targetHigh = targetHigh,
                dotColor = zoneColor,
                modifier = Modifier
                    .fillMaxWidth(if (compact) 0.9f else 0.76f)
                    .height(18.dp)
            )

            Spacer(modifier = Modifier.height(10.dp))
            Box(
                modifier = Modifier
                    .background(zoneColor.copy(alpha = 0.16f), RoundedCornerShape(50))
                    .padding(horizontal = 20.dp, vertical = 7.dp)
            ) {
                Text(
                    text = zoneLabel,
                    color = zoneColor,
                    fontSize = 12.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
            }
            Spacer(modifier = Modifier.height(6.dp))
            Text(
                text = "TARGET $targetLow–$targetHigh",
                color = AerionColors.TextMuted,
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.8.sp,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
        }
    }
}

@Composable
private fun ZoneGaugeBar(
    bpm: Int?,
    targetLow: Int,
    targetHigh: Int,
    dotColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val barH = 8f
        val cy = size.height / 2f
        val top = cy - barH / 2f
        val seg1End = size.width * 0.32f
        val seg2End = size.width * 0.68f
        val gap = 4f

        drawRoundRect(
            color = AerionColors.BelowSky.copy(alpha = 0.35f),
            topLeft = Offset(0f, top),
            size = Size(seg1End - gap, barH)
        )
        drawRoundRect(
            color = AerionColors.TargetGreen.copy(alpha = 0.45f),
            topLeft = Offset(seg1End, top),
            size = Size(seg2End - seg1End - gap, barH)
        )
        drawRoundRect(
            color = AerionColors.AboveCoral.copy(alpha = 0.35f),
            topLeft = Offset(seg2End, top),
            size = Size(size.width - seg2End, barH)
        )

        if (bpm != null) {
            val frac = when {
                bpm < targetLow -> {
                    val span = 35f
                    ((bpm - (targetLow - span)) / span).coerceIn(0f, 1f) * 0.32f
                }
                bpm <= targetHigh -> {
                    val span = (targetHigh - targetLow).coerceAtLeast(1).toFloat()
                    0.32f + ((bpm - targetLow) / span) * 0.36f
                }
                else -> {
                    val span = 30f
                    0.68f + ((bpm - targetHigh) / span).coerceIn(0f, 1f) * 0.32f
                }
            }
            val dx = size.width * frac.coerceIn(0.02f, 0.98f)
            drawCircle(color = dotColor.copy(alpha = 0.30f), radius = 14f, center = Offset(dx, cy))
            drawCircle(color = dotColor, radius = 7.5f, center = Offset(dx, cy))
        }
    }
}

@Composable
private fun MetricsStrip(state: RideUiState) {
    val totalZone = state.timeBelowSeconds + state.timeInTargetSeconds + state.timeAboveSeconds
    val pctTarget = if (totalZone > 0) "${(state.timeInTargetSeconds * 100) / totalZone}%" else null
    val compact = LocalConfiguration.current.screenWidthDp < 520

    if (compact) {
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile("SESSION", RideAnalytics.formatDuration(state.elapsedSeconds), null, Modifier.weight(1f))
                MetricTile("IN TARGET", RideAnalytics.formatDuration(state.timeInTargetSeconds), pctTarget, Modifier.weight(1f))
                MetricTile("AVG HR", state.avgHeartRate?.toString() ?: "--", null, Modifier.weight(1f))
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricTile("KCAL*", state.estimatedKcal.toString(), null, Modifier.weight(1f))
                MetricTile("DRIFT*", RideAnalytics.formatDrift(state.cardiacDriftPercent), null, Modifier.weight(1f))
            }
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            MetricTile("SESSION", RideAnalytics.formatDuration(state.elapsedSeconds), null, Modifier.weight(1f))
            MetricTile("IN TARGET", RideAnalytics.formatDuration(state.timeInTargetSeconds), pctTarget, Modifier.weight(1f))
            MetricTile("AVG HR", state.avgHeartRate?.toString() ?: "--", null, Modifier.weight(1f))
            MetricTile("KCAL*", state.estimatedKcal.toString(), null, Modifier.weight(0.85f))
            MetricTile("DRIFT*", RideAnalytics.formatDrift(state.cardiacDriftPercent), null, Modifier.weight(0.85f))
        }
    }
}

@Composable
private fun MetricTile(label: String, value: String, sub: String?, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        border = BorderStroke(1.dp, AerionColors.CardBorder),
        colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 10.dp, horizontal = 6.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                color = AerionColors.TextPrimary,
                fontSize = 19.sp,
                fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = if (sub != null) "$label · $sub" else label,
                color = AerionColors.TextMuted,
                fontSize = 9.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.6.sp
            )
        }
    }
}

@Composable
private fun ZoneBreakdownBlock(below: Int, target: Int, above: Int) {
    if (below + target + above <= 0) return
    Column(verticalArrangement = Arrangement.spacedBy(5.dp)) {
        ZoneDistributionBar(below, target, above)
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Text("Below ${RideAnalytics.formatDuration(below)}", color = AerionColors.BelowSky, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, style = TextStyle(fontFeatureSettings = "tnum"))
            Text("Target ${RideAnalytics.formatDuration(target)}", color = AerionColors.TargetGreen, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, style = TextStyle(fontFeatureSettings = "tnum"))
            Text("Above ${RideAnalytics.formatDuration(above)}", color = AerionColors.AboveCoral, fontSize = 10.sp, fontWeight = FontWeight.SemiBold, style = TextStyle(fontFeatureSettings = "tnum"))
        }
    }
}

@Composable
fun ZoneDistributionBar(below: Int, target: Int, above: Int, modifier: Modifier = Modifier) {
    val total = below + target + above
    if (total <= 0) return
    val totalF = total.toFloat()
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(AerionColors.Surface),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (below > 0) Box(Modifier.weight(below / totalF).fillMaxHeight().background(AerionColors.BelowSky))
        if (target > 0) Box(Modifier.weight(target / totalF).fillMaxHeight().background(AerionColors.TargetGreen))
        if (above > 0) Box(Modifier.weight(above / totalF).fillMaxHeight().background(AerionColors.AboveCoral))
    }
}

@Composable
private fun HrTraceCard(
    samples: List<Int>,
    lapIndices: List<Int>,
    targetLow: Int,
    targetHigh: Int,
    minHr: Int?,
    maxHr: Int?,
    windowMode: Int,
    onWindowModeChange: (Int) -> Unit,
    allSeconds: Int,
    isPreview: Boolean = false,
    lineColor: Color,
    modifier: Modifier = Modifier
) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, AerionColors.CardBorder),
        colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 12.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        if (isPreview) "LIVE PREVIEW" else "HR TRACE",
                        color = AerionColors.TextMuted,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.8.sp
                    )
                    if (isPreview) {
                        Text(
                            text = "NOT RECORDING",
                            color = AerionColors.LoadAmber,
                            fontSize = 9.sp,
                            fontWeight = FontWeight.SemiBold,
                            letterSpacing = 0.4.sp
                        )
                    } else if (minHr != null && maxHr != null) {
                        Text(
                            text = "MIN $minHr · PEAK $maxHr",
                            color = AerionColors.TextPrimary.copy(alpha = 0.72f),
                            fontSize = 10.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(AerionColors.SurfaceElevated)
                        .padding(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    listOf("1m", "5m", "ALL").forEachIndexed { idx, label ->
                        val selected = windowMode == idx
                        val display = if (idx == 2 && allSeconds > 0) {
                            if (allSeconds >= 60) "ALL (${allSeconds / 60}m)" else "ALL (${allSeconds}s)"
                        } else {
                            label
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(50))
                                .background(if (selected) AerionColors.CardBorder else Color.Transparent)
                                .clickable { onWindowModeChange(idx) }
                                .padding(horizontal = 9.dp, vertical = 2.dp)
                        ) {
                            Text(
                                text = display,
                                color = if (selected) AerionColors.TextPrimary else AerionColors.TextMuted,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }
            }

            HrTraceChart(
                samples = samples,
                targetLow = targetLow,
                targetHigh = targetHigh,
                lineColor = lineColor,
                lapIndices = lapIndices,
                showAxisLabels = true,
                modifier = Modifier
                    .fillMaxWidth()
                    .weight(1f)
            )
        }
    }
}

@Composable
fun HrTraceChart(
    samples: List<Int>,
    targetLow: Int,
    targetHigh: Int,
    lineColor: Color,
    lapIndices: List<Int> = emptyList(),
    showAxisLabels: Boolean = false,
    modifier: Modifier = Modifier
) {
    val labelPaint = remember {
        Paint().apply {
            isAntiAlias = true
            color = android.graphics.Color.parseColor("#8A94A6")
            textSize = 24f
        }
    }

    Canvas(modifier = modifier) {
        val leftPad = if (showAxisLabels) 52f else 0f
        val chartW = (size.width - leftPad).coerceAtLeast(10f)
        val minHr = minOf(targetLow - 15, samples.minOrNull() ?: (targetLow - 15)).toFloat()
        val maxHr = maxOf(targetHigh + 15, samples.maxOrNull() ?: (targetHigh + 15)).toFloat()
        val range = (maxHr - minHr).coerceAtLeast(10f)

        fun yFor(hr: Float): Float = size.height * (1f - (hr - minHr) / range)
        fun xFor(idx: Int, count: Int): Float = leftPad + chartW * idx / (count - 1).coerceAtLeast(1)

        val bandTop = yFor(targetHigh.toFloat())
        val bandBottom = yFor(targetLow.toFloat())
        drawRect(
            color = AerionColors.TargetGreen.copy(alpha = 0.09f),
            topLeft = Offset(leftPad, bandTop),
            size = Size(chartW, (bandBottom - bandTop).coerceAtLeast(0f))
        )

        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
        drawLine(
            color = AerionColors.TargetGreen.copy(alpha = 0.30f),
            start = Offset(leftPad, bandTop),
            end = Offset(size.width, bandTop),
            strokeWidth = 1.5f,
            pathEffect = dashEffect
        )
        drawLine(
            color = AerionColors.TargetGreen.copy(alpha = 0.30f),
            start = Offset(leftPad, bandBottom),
            end = Offset(size.width, bandBottom),
            strokeWidth = 1.5f,
            pathEffect = dashEffect
        )

        if (showAxisLabels) {
            drawContext.canvas.nativeCanvas.apply {
                drawText("$targetHigh", 0f, (bandTop + 8f).coerceIn(22f, size.height), labelPaint)
                drawText("$targetLow", 0f, (bandBottom + 8f).coerceIn(22f, size.height), labelPaint)
            }
        }

        // Lap vertical markers
        if (samples.size >= 2 && lapIndices.isNotEmpty()) {
            lapIndices.forEach { lapIdx ->
                val lx = xFor(lapIdx, samples.size)
                drawLine(
                    color = AerionColors.LoadAmber.copy(alpha = 0.55f),
                    start = Offset(lx, 0f),
                    end = Offset(lx, size.height),
                    strokeWidth = 2f,
                    pathEffect = dashEffect
                )
            }
        }

        if (samples.size >= 2) {
            val fillPath = Path()
            samples.forEachIndexed { idx, hr ->
                val x = xFor(idx, samples.size)
                val y = yFor(hr.toFloat())
                if (idx == 0) fillPath.moveTo(x, y) else fillPath.lineTo(x, y)
            }
            fillPath.lineTo(size.width, size.height)
            fillPath.lineTo(leftPad, size.height)
            fillPath.close()
            drawPath(
                path = fillPath,
                brush = Brush.verticalGradient(
                    colors = listOf(lineColor.copy(alpha = 0.16f), Color.Transparent),
                    startY = 0f,
                    endY = size.height
                )
            )

            for (idx in 0 until samples.size - 1) {
                val hr1 = samples[idx]
                val hr2 = samples[idx + 1]
                val x1 = xFor(idx, samples.size)
                val y1 = yFor(hr1.toFloat())
                val x2 = xFor(idx + 1, samples.size)
                val y2 = yFor(hr2.toFloat())
                val segColor = when {
                    hr2 < targetLow -> AerionColors.BelowSky
                    hr2 <= targetHigh -> AerionColors.TargetGreen
                    else -> AerionColors.AboveCoral
                }
                drawLine(
                    color = segColor,
                    start = Offset(x1, y1),
                    end = Offset(x2, y2),
                    strokeWidth = 5f,
                    cap = StrokeCap.Round
                )
            }

            val lastY = yFor(samples.last().toFloat())
            val head = Offset(size.width, lastY)
            drawCircle(color = lineColor.copy(alpha = 0.28f), radius = 11f, center = head)
            drawCircle(color = lineColor, radius = 5f, center = head)
        }
    }
}

@Composable
private fun ToggleTab(label: String, selected: Boolean, onClick: () -> Unit, modifier: Modifier = Modifier) {
    Box(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) AerionColors.SurfaceElevated else Color.Transparent)
            .clickable { onClick() }
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = label,
            color = if (selected) AerionColors.TextPrimary else AerionColors.TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.Bold,
            letterSpacing = 0.8.sp
        )
    }
}

@Composable
private fun ActionButtonsRow(
    isRunning: Boolean,
    hasActiveSession: Boolean,
    isStartPending: Boolean,
    onTogglePause: () -> Unit,
    onFinish: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Button(
            onClick = onTogglePause,
            enabled = !isStartPending,
            modifier = Modifier
                .weight(1f)
                .height(54.dp),
            shape = RoundedCornerShape(27.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = AerionColors.TargetGreen,
                contentColor = AerionColors.Background
            )
        ) {
            val label = when {
                isRunning -> "Pause"
                isStartPending -> "Connecting…"
                hasActiveSession -> "Resume"
                else -> "Start"
            }
            Text(label, fontSize = 16.sp, fontWeight = FontWeight.Bold)
        }
        OutlinedButton(
            onClick = onFinish,
            enabled = hasActiveSession || isRunning,
            modifier = Modifier
                .weight(1f)
                .height(54.dp),
            shape = RoundedCornerShape(27.dp)
        ) {
            Text(
                "Finish",
                color = if (hasActiveSession || isRunning) AerionColors.TextPrimary else AerionColors.TextMuted,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}
