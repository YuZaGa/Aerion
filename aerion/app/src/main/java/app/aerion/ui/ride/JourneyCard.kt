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
import androidx.compose.ui.graphics.StrokeJoin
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
    recommendedLevel: Int,
    estimatedWatts: Int,
    estimatedSpeedKmh: Double,
    estimatedKcal: Int,
    onResistanceChange: (Int) -> Unit,
    onImportGpx: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    var showMap by remember { mutableStateOf(false) }

    val currentPoint = journey.pointAt(journey.completedKm)
    val grade = currentPoint?.gradePercent ?: 0.0
    val gradeArrow = when {
        grade >= 0.5 -> "↗"
        grade <= -0.5 -> "↘"
        else -> "→"
    }

    val coachText = when {
        recommendedLevel > resistanceLevel -> "↗ SHIFT TO LV $recommendedLevel"
        recommendedLevel < resistanceLevel -> "↓ DROP TO LV $recommendedLevel"
        else -> "✓ HOLD LV $resistanceLevel"
    }
    val coachColor = when {
        recommendedLevel > resistanceLevel -> AerionColors.LoadAmber
        recommendedLevel < resistanceLevel -> AerionColors.AboveCoral
        else -> AerionColors.TargetGreen
    }

    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        border = BorderStroke(1.dp, AerionColors.CardBorder),
        colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
    ) {
        Column(
            modifier = Modifier.padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            // Header: route name + GPX import + ELEV / MAP toggle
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
                        fontSize = 13.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(AerionColors.SurfaceElevated)
                            .clickable { onImportGpx() }
                            .padding(horizontal = 8.dp, vertical = 3.dp)
                    ) {
                        Text("+ GPX", color = AerionColors.TargetGreen, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                    }
                }
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(AerionColors.SurfaceElevated)
                        .padding(2.dp),
                    horizontalArrangement = Arrangement.spacedBy(2.dp)
                ) {
                    MiniToggle("ELEV", !showMap) { showMap = false }
                    MiniToggle("MAP", showMap) { showMap = true }
                }
            }

            // Progress + Grade + Coaching Pill
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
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
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(coachColor.copy(alpha = 0.14f))
                        .padding(horizontal = 10.dp, vertical = 3.dp)
                ) {
                    Text(
                        text = coachText,
                        color = coachColor,
                        fontSize = 10.sp,
                        fontWeight = FontWeight.Bold,
                        letterSpacing = 0.4.sp
                    )
                }
            }

            // Elevation OR 2D Offline Route Map
            if (showMap) {
                RouteMapCanvas(
                    journey = journey,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(82.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(Color(0xFF0D1117))
                )
            } else {
                ElevationCanvas(
                    journey = journey,
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(72.dp)
                )
            }

            // Large sweat-friendly resistance stepper + Watts / Speed / Kcal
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
                        text = "%.1f km/h* · $estimatedKcal kcal*".format(estimatedSpeedKmh),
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
private fun ElevationCanvas(journey: VirtualJourney, modifier: Modifier = Modifier) {
    val currentPoint = journey.pointAt(journey.completedKm)
    Canvas(modifier = modifier) {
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

        // Faint horizontal guide lines
        for (i in 1..2) {
            val gy = size.height * i / 3f
            drawLine(
                color = AerionColors.CardBorder.copy(alpha = 0.6f),
                start = Offset(0f, gy),
                end = Offset(size.width, gy),
                strokeWidth = 1f
            )
        }

        val fullPath = Path()
        pts.forEachIndexed { i, p ->
            val o = xyFor(p.cumulativeKm, p.elevationM)
            if (i == 0) fullPath.moveTo(o.x, o.y) else fullPath.lineTo(o.x, o.y)
        }
        drawPath(
            path = fullPath,
            color = AerionColors.TextMuted.copy(alpha = 0.35f),
            style = Stroke(width = 4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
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
                    colors = listOf(AerionColors.TargetGreen.copy(alpha = 0.24f), Color.Transparent),
                    startY = 0f,
                    endY = size.height
                )
            )
            drawPath(
                path = donePath,
                color = AerionColors.TargetGreen,
                style = Stroke(width = 5f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }

        val dotPoint = currentPoint ?: pts.first()
        val dot = xyFor(dotPoint.cumulativeKm, dotPoint.elevationM)
        drawCircle(color = AerionColors.TargetGreen.copy(alpha = 0.28f), radius = 14f, center = dot)
        drawCircle(color = AerionColors.TargetGreen, radius = 6.5f, center = dot)
    }
}

@Composable
private fun RouteMapCanvas(journey: VirtualJourney, modifier: Modifier = Modifier) {
    val currentPoint = journey.pointAt(journey.completedKm)
    Canvas(modifier = modifier) {
        val pts = journey.points
        if (pts.size < 2) return@Canvas

        // Subtle dark map grid
        val step = 32f
        var gx = step
        while (gx < size.width) {
            drawLine(AerionColors.CardBorder.copy(alpha = 0.35f), Offset(gx, 0f), Offset(gx, size.height), 1f)
            gx += step
        }
        var gy = step
        while (gy < size.height) {
            drawLine(AerionColors.CardBorder.copy(alpha = 0.35f), Offset(0f, gy), Offset(size.width, gy), 1f)
            gy += step
        }

        val pad = 16f
        val minLat = pts.minOf { it.lat }
        val maxLat = pts.maxOf { it.lat }
        val minLon = pts.minOf { it.lon }
        val maxLon = pts.maxOf { it.lon }
        val latRange = (maxLat - minLat).coerceAtLeast(0.0005)
        val lonRange = (maxLon - minLon).coerceAtLeast(0.0005)

        fun xyFor(lat: Double, lon: Double): Offset {
            val x = pad + ((lon - minLon) / lonRange).toFloat() * (size.width - pad * 2)
            val y = pad + (1f - ((lat - minLat) / latRange).toFloat()) * (size.height - pad * 2)
            return Offset(x, y)
        }

        val fullPath = Path()
        pts.forEachIndexed { i, p ->
            val o = xyFor(p.lat, p.lon)
            if (i == 0) fullPath.moveTo(o.x, o.y) else fullPath.lineTo(o.x, o.y)
        }
        drawPath(
            path = fullPath,
            color = AerionColors.BelowSky.copy(alpha = 0.38f),
            style = Stroke(width = 6f, cap = StrokeCap.Round, join = StrokeJoin.Round)
        )

        val donePts = pts.filter { it.cumulativeKm <= journey.completedKm }
        if (donePts.size >= 2) {
            val donePath = Path()
            donePts.forEachIndexed { i, p ->
                val o = xyFor(p.lat, p.lon)
                if (i == 0) donePath.moveTo(o.x, o.y) else donePath.lineTo(o.x, o.y)
            }
            drawPath(
                path = donePath,
                color = AerionColors.TargetGreen,
                style = Stroke(width = 7f, cap = StrokeCap.Round, join = StrokeJoin.Round)
            )
        }

        // Start & finish pins
        drawCircle(color = AerionColors.TextMuted, radius = 4f, center = xyFor(pts.first().lat, pts.first().lon))
        drawCircle(color = AerionColors.LoadAmber, radius = 4.5f, center = xyFor(pts.last().lat, pts.last().lon))

        // Live rider dot
        val dotPoint = currentPoint ?: pts.first()
        val dot = xyFor(dotPoint.lat, dotPoint.lon)
        drawCircle(color = AerionColors.TargetGreen.copy(alpha = 0.30f), radius = 14f, center = dot)
        drawCircle(color = AerionColors.TargetGreen, radius = 6.5f, center = dot)
    }
}

@Composable
private fun MiniToggle(label: String, selected: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) AerionColors.CardBorder else Color.Transparent)
            .clickable { onClick() }
            .padding(horizontal = 10.dp, vertical = 3.dp)
    ) {
        Text(
            text = label,
            color = if (selected) AerionColors.TextPrimary else AerionColors.TextMuted,
            fontSize = 10.sp,
            fontWeight = FontWeight.Bold
        )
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
