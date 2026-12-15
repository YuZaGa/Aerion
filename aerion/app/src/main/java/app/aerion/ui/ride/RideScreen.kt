package app.aerion.ui.ride

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.ui.theme.AerionColors
import app.aerion.ui.theme.AerionTheme

data class RideUiState(
    val heartRate: Int? = null,
    val targetLow: Int = 120,
    val targetHigh: Int = 140,
    val elapsedSeconds: Int = 0,
    val timeInTargetSeconds: Int = 0,
    val avgHeartRate: Int? = null,
    val batteryPercent: Int? = null,
    val isConnected: Boolean = false,
    val statusText: String = "DISCONNECTED",
    val isRunning: Boolean = false,
    val hrHistory: List<Int> = emptyList()
)

@Composable
fun RideScreen(
    state: RideUiState,
    onTogglePause: () -> Unit = {},
    onFinish: () -> Unit = {},
    onConnectionClick: () -> Unit = {}
) {
    val zoneColor = when {
        state.heartRate == null -> AerionColors.TextMuted
        state.heartRate < state.targetLow -> AerionColors.BelowSky
        state.heartRate <= state.targetHigh -> AerionColors.TargetGreen
        else -> AerionColors.AboveCoral
    }
    val zoneLabel = when {
        state.heartRate == null -> "WAITING FOR WATCH"
        state.heartRate < state.targetLow -> "BELOW TARGET"
        state.heartRate <= state.targetHigh -> "IN TARGET RANGE"
        else -> "ABOVE TARGET"
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AerionColors.Background)
            .padding(20.dp),
        verticalArrangement = Arrangement.SpaceBetween
    ) {
        // Status row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = if (state.isConnected) "● ${state.statusText}" else "○ ${state.statusText}",
                color = if (state.isConnected) AerionColors.TargetGreen else AerionColors.TextMuted,
                fontSize = 13.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.8.sp,
                modifier = Modifier.clickable { onConnectionClick() }
            )
            Text(
                text = "TARGET ${state.targetLow}–${state.targetHigh}",
                color = AerionColors.TextMuted,
                fontSize = 13.sp,
                fontWeight = FontWeight.Medium,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
        }

        // Main Hero BPM
        Column(
            modifier = Modifier.fillMaxWidth(),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            Text(
                text = state.heartRate?.toString() ?: "--",
                color = zoneColor,
                fontSize = 108.sp,
                fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
            Text(
                text = "BPM",
                color = AerionColors.TextMuted,
                fontSize = 18.sp,
                fontWeight = FontWeight.Medium,
                letterSpacing = 2.sp
            )
            Spacer(modifier = Modifier.height(12.dp))
            Box(
                modifier = Modifier
                    .background(zoneColor.copy(alpha = 0.16f), RoundedCornerShape(50))
                    .padding(horizontal = 20.dp, vertical = 8.dp)
            ) {
                Text(
                    text = zoneLabel,
                    color = zoneColor,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.sp
                )
            }
        }

        // Stats row
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            MetricTile("SESSION", formatTime(state.elapsedSeconds), Modifier.weight(1f))
            MetricTile("IN TARGET", formatTime(state.timeInTargetSeconds), Modifier.weight(1f))
            MetricTile("AVG HR", state.avgHeartRate?.toString() ?: "--", Modifier.weight(1f))
        }

        // Live HR trace
        Card(
            modifier = Modifier
                .fillMaxWidth()
                .height(150.dp),
            shape = RoundedCornerShape(24.dp),
            colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
        ) {
            HrTraceChart(
                samples = state.hrHistory,
                targetLow = state.targetLow,
                targetHigh = state.targetHigh,
                lineColor = zoneColor,
                modifier = Modifier
                    .fillMaxSize()
                    .padding(16.dp)
            )
        }

        // Actions
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Button(
                onClick = onTogglePause,
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp),
                shape = RoundedCornerShape(28.dp),
                colors = ButtonDefaults.buttonColors(
                    containerColor = AerionColors.TargetGreen,
                    contentColor = AerionColors.Background
                )
            ) {
                Text(
                    text = if (state.isRunning) "Pause" else "Start",
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
            }
            OutlinedButton(
                onClick = onFinish,
                modifier = Modifier
                    .weight(1f)
                    .height(56.dp),
                shape = RoundedCornerShape(28.dp)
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
}

@Composable
private fun MetricTile(label: String, value: String, modifier: Modifier = Modifier) {
    Card(
        modifier = modifier,
        shape = RoundedCornerShape(20.dp),
        colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(vertical = 14.dp, horizontal = 12.dp),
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
                fontSize = 11.sp,
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.8.sp
            )
        }
    }
}

@Composable
private fun HrTraceChart(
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
            color = AerionColors.TargetGreen.copy(alpha = 0.10f),
            topLeft = Offset(0f, bandTop),
            size = androidx.compose.ui.geometry.Size(size.width, (bandBottom - bandTop).coerceAtLeast(0f))
        )

        if (samples.size >= 2) {
            val path = Path()
            samples.forEachIndexed { idx, hr ->
                val x = size.width * idx / (samples.size - 1)
                val y = yFor(hr.toFloat())
                if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
            }
            drawPath(
                path = path,
                color = lineColor,
                style = Stroke(width = 5f, cap = StrokeCap.Round)
            )
        }
    }
}

private fun formatTime(seconds: Int): String {
    val mins = seconds / 60
    val secs = seconds % 60
    return "%02d:%02d".format(mins, secs)
}

@Preview(showBackground = true, widthDp = 390, heightDp = 844)
@Composable
private fun RideScreenPreview() {
    AerionTheme {
        RideScreen(
            state = RideUiState(
                heartRate = 128,
                elapsedSeconds = 1476,
                timeInTargetSeconds = 1122,
                avgHeartRate = 124,
                isConnected = true,
                isRunning = true,
                hrHistory = listOf(102, 108, 115, 121, 125, 128, 130, 127, 126, 129, 132, 128)
            )
        )
    }
}
