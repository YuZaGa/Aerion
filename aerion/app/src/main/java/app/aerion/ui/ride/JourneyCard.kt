package app.aerion.ui.ride

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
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
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.data.VirtualJourney
import app.aerion.ui.theme.AerionColors

@Composable
fun JourneyCard(
    journey: VirtualJourney,
    resistanceLevel: Int,
    estimatedWatts: Int,
    estimatedSpeedKmh: Double,
    onResistanceChange: (Int) -> Unit,
    onImportGpx: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val currentPoint = journey.pointAt(journey.completedKm)
    val grade = currentPoint?.gradePercent ?: 0.0
    val gradeArrow = when {
        grade >= 0.5 -> "↗"
        grade <= -0.5 -> "↘"
        else -> "→"
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, AerionColors.CardBorder),
        colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp)
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    Text(
                        text = journey.name,
                        color = AerionColors.TextPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(AerionColors.SurfaceElevated)
                            .clickable { onImportGpx() }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = "+ GPX",
                            color = AerionColors.TargetGreen,
                            fontSize = 10.sp,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(AerionColors.SurfaceElevated)
                        .padding(horizontal = 10.dp, vertical = 4.dp)
                ) {
                    Text(
                        text = "%.1f / %.1f km · %s %.0f%%".format(
                            journey.completedKm,
                            journey.totalKm,
                            gradeArrow,
                            kotlin.math.abs(grade)
                        ),
                        color = AerionColors.TextMuted,
                        fontSize = 11.sp,
                        fontWeight = FontWeight.Medium,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
            }

            // Elevation profile with completed emerald gradient + glowing live rider dot
            Canvas(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(72.dp)
            ) {
                val pts = journey.points
                if (pts.size < 2) return@Canvas
                val minEle = pts.minOf { it.elevationM }
                val maxEle = pts.maxOf { it.elevationM }
                val eleRange = (maxEle - minEle).coerceAtLeast(10.0)
                val totalKm = journey.totalKm.coerceAtLeast(0.1)

                fun xyFor(km: Double, ele: Double): Offset {
                    val x = (km / totalKm).toFloat().coerceIn(0f, 1f) * size.width
                    val y = size.height * (1f - ((ele - minEle) / eleRange).toFloat())
                    return Offset(x, y)
                }

                val fullPath = Path()
                pts.forEachIndexed { i, p ->
                    val o = xyFor(p.cumulativeKm, p.elevationM)
                    if (i == 0) fullPath.moveTo(o.x, o.y) else fullPath.lineTo(o.x, o.y)
                }
                drawPath(
                    path = fullPath,
                    color = AerionColors.TextMuted.copy(alpha = 0.35f),
                    style = Stroke(width = 4f, cap = StrokeCap.Round)
                )

                val donePts = pts.filter { it.cumulativeKm <= journey.completedKm }
                if (donePts.size >= 2) {
                    val donePath = Path()
                    val doneFill = Path()
                    donePts.forEachIndexed { i, p ->
                        val o = xyFor(p.cumulativeKm, p.elevationM)
                        if (i == 0) {
                            donePath.moveTo(o.x, o.y)
                            doneFill.moveTo(o.x, o.y)
                        } else {
                            donePath.lineTo(o.x, o.y)
                            doneFill.lineTo(o.x, o.y)
                        }
                    }
                    val lastDoneX = xyFor(donePts.last().cumulativeKm, donePts.last().elevationM).x
                    val firstDoneX = xyFor(donePts.first().cumulativeKm, donePts.first().elevationM).x
                    doneFill.lineTo(lastDoneX, size.height)
                    doneFill.lineTo(firstDoneX, size.height)
                    doneFill.close()
                    drawPath(
                        path = doneFill,
                        brush = Brush.verticalGradient(
                            colors = listOf(AerionColors.TargetGreen.copy(alpha = 0.22f), Color.Transparent),
                            startY = 0f,
                            endY = size.height
                        )
                    )
                    drawPath(
                        path = donePath,
                        color = AerionColors.TargetGreen,
                        style = Stroke(width = 5f, cap = StrokeCap.Round)
                    )
                }

                val dotPoint = currentPoint ?: pts.first()
                val dot = xyFor(dotPoint.cumulativeKm, dotPoint.elevationM)
                drawCircle(color = AerionColors.TargetGreen.copy(alpha = 0.25f), radius = 14f, center = dot)
                drawCircle(color = AerionColors.TargetGreen, radius = 6.5f, center = dot)
            }

            // Large, sweat-friendly resistance stepper + estimated watts/speed
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StepButton("−") { onResistanceChange((resistanceLevel - 1).coerceAtLeast(1)) }
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Text(
                            text = "LV $resistanceLevel",
                            color = AerionColors.TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                        Text(
                            text = "RESISTANCE",
                            color = AerionColors.TextMuted,
                            fontSize = 9.sp,
                            letterSpacing = 0.6.sp
                        )
                    }
                    StepButton("+") { onResistanceChange((resistanceLevel + 1).coerceAtMost(8)) }
                }
                Spacer(Modifier.weight(1f))
                Column(horizontalAlignment = Alignment.End) {
                    Text(
                        text = "$estimatedWatts W*",
                        color = AerionColors.TextPrimary,
                        fontSize = 15.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                    Text(
                        text = "%.1f km/h*".format(estimatedSpeedKmh),
                        color = AerionColors.TextMuted,
                        fontSize = 11.sp,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                }
            }
        }
    }
}

@Composable
private fun StepButton(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(14.dp))
            .background(AerionColors.SurfaceElevated)
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = AerionColors.TextPrimary, fontSize = 20.sp, fontWeight = FontWeight.Bold)
    }
}
