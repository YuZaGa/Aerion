package app.aerion.ui.ride

import android.content.res.Configuration
import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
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
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.data.RideAnalytics
import app.aerion.data.VirtualJourney
import app.aerion.ui.theme.AerionColors
import app.aerion.ui.theme.AerionTheme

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
    val isConnected: Boolean = false,
    val isLiveStreaming: Boolean = false,
    val statusText: String = "DISCONNECTED",
    val isRunning: Boolean = false,
    val hrrCountdownSeconds: Int? = null,
    val hrrDropBpm: Int? = null,
    val hrHistory: List<Int> = emptyList(),
    val journey: VirtualJourney? = null,
    val resistanceLevel: Int = 3,
    val estimatedWatts: Int = 0,
    val estimatedSpeedKmh: Double = 0.0
)

@Composable
fun RideScreen(
    state: RideUiState,
    onTogglePause: () -> Unit = {},
    onFinish: () -> Unit = {},
    onConnectionClick: () -> Unit = {},
    onToggleLiveStream: () -> Unit = {},
    onResistanceChange: (Int) -> Unit = {},
    onImportGpx: () -> Unit = {},
    onDismissHrr: () -> Unit = {}
) {
    var showElevationInPortrait by remember { mutableStateOf(false) }
    val displayHr = state.smoothedHr ?: state.heartRate
    val targetColor = when {
        displayHr == null -> AerionColors.TextMuted
        displayHr < state.targetLow -> AerionColors.BelowSky
        displayHr <= state.targetHigh -> AerionColors.TargetGreen
        else -> AerionColors.AboveCoral
    }
    val zoneColor by animateColorAsState(targetColor, label = "zoneColor")
    val zoneLabel = when {
        displayHr == null -> "WAITING FOR WATCH"
        displayHr < state.targetLow -> "BELOW TARGET"
        displayHr <= state.targetHigh -> "IN TARGET RANGE"
        else -> "ABOVE TARGET"
    }

    val isLandscape = LocalConfiguration.current.orientation == Configuration.ORIENTATION_LANDSCAPE

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AerionColors.Background)
            .padding(horizontal = 20.dp, vertical = 14.dp)
    ) {
        // Status header
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                modifier = Modifier
                    .clip(RoundedCornerShape(50))
                    .background(AerionColors.Surface)
                    .clickable { onConnectionClick() }
                    .padding(horizontal = 12.dp, vertical = 6.dp)
            ) {
                Text(
                    text = if (state.isConnected) "● ${state.statusText}" else "○ ${state.statusText}",
                    color = if (state.isConnected) AerionColors.TargetGreen else AerionColors.TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    letterSpacing = 0.6.sp
                )
            }
            if (state.isConnected) {
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(if (state.isLiveStreaming) AerionColors.TargetGreen.copy(alpha = 0.16f) else AerionColors.Surface)
                        .clickable { onToggleLiveStream() }
                        .padding(horizontal = 12.dp, vertical = 6.dp)
                ) {
                    Text(
                        text = if (state.isLiveStreaming) "LIVE ON" else "LIVE OFF",
                        color = if (state.isLiveStreaming) AerionColors.TargetGreen else AerionColors.TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.6.sp
                    )
                }
            }
        }

        // Optional HRR 60s recovery banner
        if (state.hrrCountdownSeconds != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(18.dp),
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
            // Two-column cockpit for Phone Landscape / Xiaomi Pad 6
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
                    HeroBpmBlock(displayHr, zoneColor, zoneLabel, state.targetLow, state.targetHigh)
                    ActionButtonsRow(state.isRunning, onTogglePause, onFinish)
                }
                Column(
                    modifier = Modifier
                        .weight(0.58f)
                        .fillMaxHeight()
                        .padding(vertical = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp)
                ) {
                    MetricsStrip(state)
                    ZoneDistributionBar(
                        state.timeBelowSeconds,
                        state.timeInTargetSeconds,
                        state.timeAboveSeconds
                    )
                    HrTraceCard(
                        state = state,
                        lineColor = zoneColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .weight(1f)
                    )
                    state.journey?.let { journey ->
                        JourneyCard(
                            journey = journey,
                            resistanceLevel = state.resistanceLevel,
                            estimatedWatts = state.estimatedWatts,
                            estimatedSpeedKmh = state.estimatedSpeedKmh,
                            onResistanceChange = onResistanceChange,
                            onImportGpx = onImportGpx
                        )
                    }
                }
            }
        } else {
            // Scrollable Phone Portrait layout with clean HR Trace / Elevation toggle
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth()
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(16.dp)
            ) {
                HeroBpmBlock(displayHr, zoneColor, zoneLabel, state.targetLow, state.targetHigh)
                MetricsStrip(state)
                ZoneDistributionBar(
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
                        ToggleTab(
                            label = "HR TRACE",
                            selected = !showElevationInPortrait,
                            onClick = { showElevationInPortrait = false },
                            modifier = Modifier.weight(1f)
                        )
                        ToggleTab(
                            label = "ELEVATION",
                            selected = showElevationInPortrait,
                            onClick = { showElevationInPortrait = true },
                            modifier = Modifier.weight(1f)
                        )
                    }
                }
                if (showElevationInPortrait && state.journey != null) {
                    JourneyCard(
                        journey = state.journey,
                        resistanceLevel = state.resistanceLevel,
                        estimatedWatts = state.estimatedWatts,
                        estimatedSpeedKmh = state.estimatedSpeedKmh,
                        onResistanceChange = onResistanceChange,
                        onImportGpx = onImportGpx
                    )
                } else {
                    HrTraceCard(
                        state = state,
                        lineColor = zoneColor,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(170.dp)
                    )
                }
                ActionButtonsRow(state.isRunning, onTogglePause, onFinish)
                Spacer(modifier = Modifier.height(4.dp))
            }
        }
    }
}

@Composable
private fun ToggleTab(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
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
private fun HeroBpmBlock(
    displayHr: Int?,
    zoneColor: Color,
    zoneLabel: String,
    targetLow: Int,
    targetHigh: Int
) {
    Box(
        modifier = Modifier
            .fillMaxWidth()
            .background(
                Brush.radialGradient(
                    colors = listOf(zoneColor.copy(alpha = 0.14f), Color.Transparent),
                    radius = 380f
                )
            )
            .padding(vertical = 8.dp),
        contentAlignment = Alignment.Center
    ) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = displayHr?.toString() ?: "--",
                color = zoneColor,
                fontSize = 108.sp,
                fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
            Text(
                text = "BPM",
                color = AerionColors.TextMuted,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 2.5.sp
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
private fun MetricsStrip(state: RideUiState) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        MetricTile("SESSION", RideAnalytics.formatDuration(state.elapsedSeconds), Modifier.weight(1f))
        MetricTile("IN TARGET", RideAnalytics.formatDuration(state.timeInTargetSeconds), Modifier.weight(1f))
        MetricTile("AVG HR", state.avgHeartRate?.toString() ?: "--", Modifier.weight(1f))
    }
}

@Composable
private fun MetricTile(label: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(22.dp),
        border = BorderStroke(1.dp, AerionColors.CardBorder),
        colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 12.dp, horizontal = 10.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = value,
                color = AerionColors.TextPrimary,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
            Spacer(modifier = Modifier.height(2.dp))
            Text(
                text = label,
                color = AerionColors.TextMuted,
                fontSize = 10.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.8.sp
            )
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
private fun HrTraceCard(state: RideUiState, lineColor: Color, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, AerionColors.CardBorder),
        colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
    ) {
        HrTraceChart(
            samples = state.hrHistory,
            targetLow = state.targetLow,
            targetHigh = state.targetHigh,
            lineColor = lineColor,
            modifier = Modifier
                .fillMaxSize()
                .padding(16.dp)
        )
    }
}

@Composable
fun HrTraceChart(
    samples: List<Int>,
    targetLow: Int,
    targetHigh: Int,
    lineColor: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val minHr = minOf(targetLow - 15, samples.minOrNull() ?: (targetLow - 15)).toFloat()
        val maxHr = maxOf(targetHigh + 15, samples.maxOrNull() ?: (targetHigh + 15)).toFloat()
        val range = (maxHr - minHr).coerceAtLeast(10f)

        fun yFor(hr: Float): Float = size.height * (1f - (hr - minHr) / range)

        val bandTop = yFor(targetHigh.toFloat())
        val bandBottom = yFor(targetLow.toFloat())
        drawRect(
            color = AerionColors.TargetGreen.copy(alpha = 0.09f),
            topLeft = Offset(0f, bandTop),
            size = Size(size.width, (bandBottom - bandTop).coerceAtLeast(0f))
        )
        val dashEffect = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
        drawLine(
            color = AerionColors.TargetGreen.copy(alpha = 0.30f),
            start = Offset(0f, bandTop),
            end = Offset(size.width, bandTop),
            strokeWidth = 1.5f,
            pathEffect = dashEffect
        )
        drawLine(
            color = AerionColors.TargetGreen.copy(alpha = 0.30f),
            start = Offset(0f, bandBottom),
            end = Offset(size.width, bandBottom),
            strokeWidth = 1.5f,
            pathEffect = dashEffect
        )

        if (samples.size >= 2) {
            val fillPath = Path()
            samples.forEachIndexed { idx, hr ->
                val x = size.width * idx / (samples.size - 1)
                val y = yFor(hr.toFloat())
                if (idx == 0) fillPath.moveTo(x, y) else fillPath.lineTo(x, y)
            }
            fillPath.lineTo(size.width, size.height)
            fillPath.lineTo(0f, size.height)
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
                val x1 = size.width * idx / (samples.size - 1)
                val y1 = yFor(hr1.toFloat())
                val x2 = size.width * (idx + 1) / (samples.size - 1)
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

            // Glowing live head dot on latest reading
            val lastY = yFor(samples.last().toFloat())
            val head = Offset(size.width, lastY)
            drawCircle(color = lineColor.copy(alpha = 0.28f), radius = 11f, center = head)
            drawCircle(color = lineColor, radius = 5f, center = head)
        }
    }
}

@Composable
private fun ActionButtonsRow(
    isRunning: Boolean,
    onTogglePause: () -> Unit,
    onFinish: () -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        Button(
            onClick = onTogglePause,
            modifier = Modifier
                .weight(1f)
                .height(54.dp),
            shape = RoundedCornerShape(27.dp),
            colors = ButtonDefaults.buttonColors(
                containerColor = AerionColors.TargetGreen,
                contentColor = AerionColors.Background
            )
        ) {
            Text(
                text = if (isRunning) "Pause" else "Start",
                fontSize = 16.sp,
                fontWeight = FontWeight.Bold
            )
        }
        OutlinedButton(
            onClick = onFinish,
            modifier = Modifier
                .weight(1f)
                .height(54.dp),
            shape = RoundedCornerShape(27.dp)
        ) {
            Text(
                text = "Finish",
                color = AerionColors.TextPrimary,
                fontSize = 16.sp,
                fontWeight = FontWeight.SemiBold
            )
        }
    }
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun RidePortraitPreview() {
    AerionTheme {
        RideScreen(
            state = RideUiState(
                heartRate = 128,
                smoothedHr = 128,
                elapsedSeconds = 1476,
                timeBelowSeconds = 180,
                timeInTargetSeconds = 1122,
                timeAboveSeconds = 174,
                avgHeartRate = 124,
                isConnected = true,
                statusText = "CONNECTED",
                isRunning = true,
                hrHistory = listOf(102, 108, 115, 121, 125, 128, 130, 127, 126, 129, 132, 128)
            )
        )
    }
}

@Preview(showBackground = true, widthDp = 960, heightDp = 600)
@Composable
private fun RideTabletLandscapePreview() {
    AerionTheme {
        RideScreen(
            state = RideUiState(
                heartRate = 131,
                smoothedHr = 131,
                elapsedSeconds = 1812,
                timeBelowSeconds = 200,
                timeInTargetSeconds = 1400,
                timeAboveSeconds = 212,
                avgHeartRate = 127,
                isConnected = true,
                statusText = "CONNECTED",
                isRunning = true,
                hrHistory = listOf(105, 112, 118, 124, 129, 131, 133, 130, 128, 131, 134, 131)
            )
        )
    }
}
