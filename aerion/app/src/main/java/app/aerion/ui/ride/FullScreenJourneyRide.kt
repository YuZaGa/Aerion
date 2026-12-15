package app.aerion.ui.ride

import androidx.compose.animation.animateColorAsState
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateMapOf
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
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.ColorMatrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.asImageBitmap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.IntSize
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.data.RideAnalytics
import app.aerion.data.VirtualJourney
import app.aerion.ui.theme.AerionColors
import kotlinx.coroutines.launch
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.floor
import kotlin.math.roundToInt

/**
 * Full-screen Journey Ride experience inspired by clean dark HUD cycling apps:
 * - Edge-to-edge dark route map auto-focused around the rider
 * - Single calm translucent floating HUD card at the top
 * - Full-width elevation profile docked along the bottom with grade + shift coaching
 * Shows BOTH Map and Elevation simultaneously with minimal chrome.
 */
@Composable
fun FullScreenJourneyRide(
    state: RideUiState,
    journey: VirtualJourney,
    routeCount: Int = 1,
    onPrevRoute: () -> Unit = {},
    onNextRoute: () -> Unit = {},
    onTogglePause: () -> Unit,
    onFinish: () -> Unit,
    onConnectionClick: () -> Unit,
    onToggleWatchBuzz: () -> Unit,
    onAddLap: () -> Unit,
    onResistanceChange: (Int) -> Unit,
    onResetRoute: () -> Unit = {},
    onSwitchToCockpit: () -> Unit
) {
    var followRider by remember { mutableStateOf(true) }
    val displayHr = state.smoothedHr ?: state.heartRate
    val targetColor = when {
        displayHr == null -> AerionColors.TextMuted
        displayHr < state.targetLow -> AerionColors.BelowSky
        displayHr <= state.targetHigh -> AerionColors.TargetGreen
        else -> AerionColors.AboveCoral
    }
    val zoneColor by animateColorAsState(targetColor, label = "mapZoneColor")
    val zoneLabel = when {
        displayHr == null -> "WAITING FOR WATCH"
        displayHr < state.targetLow -> "BELOW TARGET"
        displayHr <= state.targetHigh -> "IN TARGET"
        else -> "ABOVE TARGET"
    }

    val currentPoint = journey.pointAt(journey.completedKm)
    val grade = currentPoint?.gradePercent ?: 0.0
    val gradeArrow = when {
        grade >= 0.5 -> "↗"
        grade <= -0.5 -> "↘"
        else -> "→"
    }
    val coachText = when {
        state.recommendedLevel > state.resistanceLevel -> "↗ Shift to LV ${state.recommendedLevel}"
        state.recommendedLevel < state.resistanceLevel -> "↓ Drop to LV ${state.recommendedLevel}"
        else -> "Hold LV ${state.resistanceLevel}"
    }
    val coachColor = when {
        state.recommendedLevel > state.resistanceLevel -> AerionColors.LoadAmber
        state.recommendedLevel < state.resistanceLevel -> AerionColors.AboveCoral
        else -> AerionColors.TargetGreen
    }

    Box(
        modifier = Modifier
            .fillMaxSize()
            .background(Color(0xFF071318))
    ) {
        // 1. Edge-to-edge live route map canvas (2D Follow Navigation OR Full Route Fit)
        FullRouteMapBackground(
            journey = journey,
            zoneColor = zoneColor,
            followRider = followRider,
            modifier = Modifier.fillMaxSize()
        )

        // Subtle vignette so floating cards read razor-sharp
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xAA071318),
                            Color.Transparent,
                            Color.Transparent,
                            Color(0xCC071318)
                        )
                    )
                )
        )

        // 2. Top floating translucent HUD card
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.TopCenter)
                .padding(horizontal = 20.dp, vertical = 14.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            Card(
                modifier = Modifier.widthIn(max = 560.dp).fillMaxWidth(),
                shape = RoundedCornerShape(28.dp),
                border = BorderStroke(1.dp, Color(0xFF1F3038)),
                colors = CardDefaults.cardColors(containerColor = Color(0xDF0E161C))
            ) {
                Column(
                    modifier = Modifier.padding(horizontal = 20.dp, vertical = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    // Thin meta row + route switcher
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = RideAnalytics.formatDuration(state.elapsedSeconds),
                                color = AerionColors.TextMuted,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                            Text(
                                text = if (state.isConnected) "● CONNECTED" else "○ DISCONNECTED",
                                color = if (state.isConnected) AerionColors.TargetGreen else AerionColors.TextMuted,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.clickable { onConnectionClick() }
                            )
                        }
                        Row(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (routeCount > 1) {
                                Text("‹", color = AerionColors.TargetGreen, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { onPrevRoute() }.padding(horizontal = 4.dp))
                            }
                            Text(
                                text = journey.name.take(20),
                                color = AerionColors.TextPrimary.copy(alpha = 0.85f),
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            if (routeCount > 1) {
                                Text("›", color = AerionColors.TargetGreen, fontSize = 16.sp, fontWeight = FontWeight.Bold, modifier = Modifier.clickable { onNextRoute() }.padding(horizontal = 4.dp))
                            }
                        }
                    }

                    // Hero BPM + Watts + Resistance
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.Bottom
                    ) {
                        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = displayHr?.toString() ?: "--",
                                color = AerionColors.TextPrimary,
                                fontSize = 68.sp,
                                fontWeight = FontWeight.Bold,
                                lineHeight = 68.sp,
                                style = TextStyle(fontFeatureSettings = "tnum")
                            )
                            Text(
                                text = "bpm",
                                color = AerionColors.TextMuted,
                                fontSize = 18.sp,
                                fontWeight = FontWeight.Medium,
                                modifier = Modifier.padding(bottom = 12.dp)
                            )
                        }

                        Column(horizontalAlignment = Alignment.End, verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                TinyStepChip("−") { onResistanceChange((state.resistanceLevel - 1).coerceAtLeast(1)) }
                                Text(
                                    text = "LV ${state.resistanceLevel}",
                                    color = AerionColors.TextMuted,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.Bold,
                                    style = TextStyle(fontFeatureSettings = "tnum")
                                )
                                TinyStepChip("+") { onResistanceChange((state.resistanceLevel + 1).coerceAtMost(8)) }
                            }
                            Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
                                Text(
                                    text = "${state.estimatedWatts}",
                                    color = AerionColors.TextPrimary,
                                    fontSize = 36.sp,
                                    fontWeight = FontWeight.Bold,
                                    lineHeight = 36.sp,
                                    style = TextStyle(fontFeatureSettings = "tnum")
                                )
                                Text(
                                    text = "W*",
                                    color = AerionColors.TextMuted,
                                    fontSize = 14.sp,
                                    modifier = Modifier.padding(bottom = 6.dp)
                                )
                            }
                        }
                    }

                    // Sleek Zone Progress Gauge
                    Canvas(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(14.dp)
                    ) {
                        val barH = 7f
                        val cy = size.height / 2f
                        val top = cy - barH / 2f
                        val s1 = size.width * 0.30f
                        val s2 = size.width * 0.70f
                        drawRoundRect(AerionColors.BelowSky.copy(alpha = 0.25f), Offset(0f, top), Size(s1 - 4f, barH))
                        drawRoundRect(AerionColors.TargetGreen.copy(alpha = 0.38f), Offset(s1, top), Size(s2 - s1 - 4f, barH))
                        drawRoundRect(AerionColors.AboveCoral.copy(alpha = 0.25f), Offset(s2, top), Size(size.width - s2, barH))
                        if (displayHr != null) {
                            val frac = when {
                                displayHr < state.targetLow -> ((displayHr - (state.targetLow - 35f)) / 35f).coerceIn(0f, 1f) * 0.30f
                                displayHr <= state.targetHigh -> 0.30f + ((displayHr - state.targetLow) / (state.targetHigh - state.targetLow).coerceAtLeast(1).toFloat()) * 0.40f
                                else -> 0.70f + ((displayHr - state.targetHigh) / 30f).coerceIn(0f, 1f) * 0.30f
                            }
                            val dx = size.width * frac.coerceIn(0.02f, 0.98f)
                            drawCircle(zoneColor.copy(alpha = 0.32f), 11f, Offset(dx, cy))
                            drawCircle(zoneColor, 6f, Offset(dx, cy))
                        }
                    }

                    // Quiet footer inside HUD card
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "$zoneLabel · ${state.targetLow}–${state.targetHigh}",
                            color = zoneColor,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                        Text(
                            text = "%.1f km/h* · ${state.estimatedKcal} kcal* · Avg ${state.avgHeartRate ?: "--"}".format(state.estimatedSpeedKmh),
                            color = AerionColors.TextMuted,
                            fontSize = 11.sp,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                    }
                }
            }

            // Minimal floating secondary pills right below HUD card
            Row(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                FloatPill("STATS", AerionColors.TextPrimary, onSwitchToCockpit)
                FloatPill(if (followRider) "NAV ZOOM" else "FULL ROUTE", AerionColors.BelowSky) {
                    followRider = !followRider
                }
                if (state.isRunning) {
                    FloatPill(if (state.lapIndices.isEmpty()) "LAP" else "LAP ${state.lapIndices.size}", AerionColors.LoadAmber, onAddLap)
                }
                if (state.isConnected) {
                    FloatPill(if (state.watchBuzzEnabled) "BUZZ ON" else "BUZZ", if (state.watchBuzzEnabled) AerionColors.SleepIndigo else AerionColors.TextMuted, onToggleWatchBuzz)
                }
                if (journey.completedKm > 0.05) {
                    FloatPill("RESET", AerionColors.TextMuted, onResetRoute)
                }
            }
        }

        // 3. Bottom-docked grade badge + controls + full-width Elevation Strip
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .align(Alignment.BottomCenter)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                // Grade & coaching badge
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(Color(0xE00E161C))
                        .padding(horizontal = 14.dp, vertical = 8.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "$gradeArrow %.0f%%".format(abs(grade)),
                        color = AerionColors.TextPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold,
                        style = TextStyle(fontFeatureSettings = "tnum")
                    )
                    Text("·", color = AerionColors.TextMuted)
                    Text(
                        text = coachText,
                        color = coachColor,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold
                    )
                }

                // Compact Start/Pause & Finish buttons
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    Button(
                        onClick = onTogglePause,
                        shape = RoundedCornerShape(50),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = AerionColors.TargetGreen,
                            contentColor = AerionColors.Background
                        )
                    ) {
                        Text(if (state.isRunning) "Pause" else "Start", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = onFinish,
                        shape = RoundedCornerShape(50),
                        border = BorderStroke(1.dp, Color(0xFF2B3F49))
                    ) {
                        Text("Finish", color = AerionColors.TextPrimary)
                    }
                }
            }

            // Full-width docked elevation strip
            DockedElevationStrip(
                journey = journey,
                modifier = Modifier
                    .fillMaxWidth()
                    .height(82.dp)
                    .background(Color(0xE80A1116))
            )
        }
    }
}

@Composable
private fun FullRouteMapBackground(
    journey: VirtualJourney,
    zoneColor: Color,
    followRider: Boolean,
    modifier: Modifier = Modifier
) {
    val context = LocalContext.current
    val density = LocalDensity.current
    val currentPoint = journey.pointAt(journey.completedKm)
    val pts = journey.points
    if (pts.size < 2) return

    val minLat = pts.minOf { it.lat }
    val maxLat = pts.maxOf { it.lat }
    val minLon = pts.minOf { it.lon }
    val maxLon = pts.maxOf { it.lon }

    val loadedTiles = remember(journey.name, minLat, maxLon) {
        mutableStateMapOf<String, android.graphics.Bitmap>()
    }

    BoxWithConstraints(modifier = modifier) {
        val viewW = with(density) { maxWidth.toPx() }.coerceAtLeast(100f)
        val viewH = with(density) { maxHeight.toPx() }.coerceAtLeast(100f)

        val zoom = remember(minLat, maxLat, minLon, maxLon, viewW, viewH, followRider) {
            if (followRider) {
                15
            } else {
                DarkMapTileLoader.pickZoomForBounds(minLat, maxLat, minLon, maxLon, viewW, viewH)
            }
        }
        val focusLat = if (followRider) (currentPoint?.lat ?: ((minLat + maxLat) / 2.0)) else (minLat + maxLat) / 2.0
        val focusLon = if (followRider) (currentPoint?.lon ?: ((minLon + maxLon) / 2.0)) else (minLon + maxLon) / 2.0
        val (centerWx, centerWy) = remember(focusLat, focusLon, zoom) {
            DarkMapTileLoader.latLonToWorldPx(focusLat, focusLon, zoom)
        }
        // Shift rider slightly lower than center so the road ahead sits cleanly below the top HUD card
        val verticalOffsetPx = if (followRider) viewH * 0.14 else viewH * 0.10
        val topLeftWx = centerWx - viewW / 2.0
        val topLeftWy = centerWy - viewH / 2.0 - verticalOffsetPx

        val minTileX = floor(topLeftWx / 256.0).toInt()
        val maxTileX = ceil((topLeftWx + viewW) / 256.0).toInt()
        val minTileY = floor(topLeftWy / 256.0).toInt()
        val maxTileY = ceil((topLeftWy + viewH) / 256.0).toInt()

        LaunchedEffect(zoom, minTileX, maxTileX, minTileY, maxTileY) {
            for (tx in minTileX..maxTileX) {
                for (ty in minTileY..maxTileY) {
                    val key = "${zoom}_${tx}_${ty}"
                    if (loadedTiles.containsKey(key)) continue
                    launch {
                        DarkMapTileLoader.getTile(context, zoom, tx, ty)?.let { bmp ->
                            loadedTiles[key] = bmp
                        }
                    }
                }
            }
        }

        val darkMapFilter = remember {
            // Invert standard OSM tiles into a sleek low-contrast dark teal-slate night map
            ColorFilter.colorMatrix(
                ColorMatrix(
                    floatArrayOf(
                        -0.65f, 0f, 0f, 0f, 185f,
                        0f, -0.60f, 0f, 0f, 195f,
                        0f, 0f, -0.55f, 0f, 200f,
                        0f, 0f, 0f, 1f, 0f
                    )
                )
            )
        }

        Canvas(modifier = Modifier.fillMaxSize()) {
            // 1. Real dark OpenStreetMap tiles (exact Web Mercator alignment, zero API key)
            var drewAnyTile = false
            for (tx in minTileX..maxTileX) {
                for (ty in minTileY..maxTileY) {
                    val bmp = loadedTiles["${zoom}_${tx}_${ty}"] ?: continue
                    val dx = (tx * 256.0 - topLeftWx).roundToInt()
                    val dy = (ty * 256.0 - topLeftWy).roundToInt()
                    drawImage(
                        image = bmp.asImageBitmap(),
                        dstOffset = IntOffset(dx, dy),
                        dstSize = IntSize(257, 257), // +1px prevents subpixel seams
                        colorFilter = darkMapFilter
                    )
                    drewAnyTile = true
                }
            }

            // Fallback subtle grid if offline & uncached
            if (!drewAnyTile) {
                val gridStep = 90f
                var gx = 0f
                while (gx < size.width) {
                    drawLine(Color(0xFF10242C), Offset(gx, 0f), Offset(gx, size.height), 1f)
                    gx += gridStep
                }
                var gy = 0f
                while (gy < size.height) {
                    drawLine(Color(0xFF10242C), Offset(0f, gy), Offset(size.width, gy), 1f)
                    gy += gridStep
                }
            }

            fun xyFor(lat: Double, lon: Double): Offset {
                val (wx, wy) = DarkMapTileLoader.latLonToWorldPx(lat, lon, zoom)
                return Offset((wx - topLeftWx).toFloat(), (wy - topLeftWy).toFloat())
            }

            // 2. Remaining route outer glow + core line
            val fullPath = Path()
            pts.forEachIndexed { i, p ->
                val o = xyFor(p.lat, p.lon)
                if (i == 0) fullPath.moveTo(o.x, o.y) else fullPath.lineTo(o.x, o.y)
            }
            drawPath(fullPath, Color(0xFF0A1D24), style = Stroke(18f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            drawPath(fullPath, Color(0xFF5FA2BB), style = Stroke(7f, cap = StrokeCap.Round, join = StrokeJoin.Round))

            // 3. Completed emerald trail
            val donePts = pts.filter { it.cumulativeKm <= journey.completedKm }
            if (donePts.size >= 2) {
                val donePath = Path()
                donePts.forEachIndexed { i, p ->
                    val o = xyFor(p.lat, p.lon)
                    if (i == 0) donePath.moveTo(o.x, o.y) else donePath.lineTo(o.x, o.y)
                }
                drawPath(donePath, AerionColors.TargetGreen.copy(alpha = 0.28f), style = Stroke(22f, cap = StrokeCap.Round, join = StrokeJoin.Round))
                drawPath(donePath, AerionColors.TargetGreen, style = Stroke(8f, cap = StrokeCap.Round, join = StrokeJoin.Round))
            }

            // 4. Start & Finish pins
            drawCircle(AerionColors.TextPrimary, 7f, xyFor(pts.first().lat, pts.first().lon))
            drawCircle(AerionColors.LoadAmber, 8f, xyFor(pts.last().lat, pts.last().lon))

            // 5. Glowing live rider marker
            val dotPoint = currentPoint ?: pts.first()
            val dot = xyFor(dotPoint.lat, dotPoint.lon)
            drawCircle(zoneColor.copy(alpha = 0.24f), 32f, dot)
            drawCircle(zoneColor.copy(alpha = 0.45f), 18f, dot)
            drawCircle(Color(0xFF071318), 11f, dot)
            drawCircle(zoneColor, 8f, dot)
        }

        // OpenStreetMap attribution
        Text(
            text = "© OpenStreetMap",
            color = AerionColors.TextMuted.copy(alpha = 0.50f),
            fontSize = 9.sp,
            modifier = Modifier
                .align(Alignment.BottomEnd)
                .padding(end = 10.dp, bottom = 88.dp)
        )
    }
}

@Composable
private fun DockedElevationStrip(journey: VirtualJourney, modifier: Modifier = Modifier) {
    val currentPoint = journey.pointAt(journey.completedKm)
    Canvas(modifier = modifier.padding(top = 12.dp, bottom = 6.dp)) {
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
        drawPath(fullPath, AerionColors.TextMuted.copy(alpha = 0.45f), style = Stroke(3f, cap = StrokeCap.Round, join = StrokeJoin.Round))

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
            doneFill.lineTo(xyFor(donePts.last().cumulativeKm, donePts.last().elevationM).x, size.height)
            doneFill.lineTo(0f, size.height)
            doneFill.close()
            drawPath(
                doneFill,
                Brush.verticalGradient(listOf(AerionColors.TargetGreen.copy(alpha = 0.25f), Color.Transparent))
            )
            drawPath(donePath, AerionColors.TargetGreen, style = Stroke(4f, cap = StrokeCap.Round, join = StrokeJoin.Round))
        }

        val dotPoint = currentPoint ?: pts.first()
        val dot = xyFor(dotPoint.cumulativeKm, dotPoint.elevationM)
        drawLine(AerionColors.BelowSky.copy(alpha = 0.45f), Offset(dot.x, 0f), Offset(dot.x, size.height), 2f)
        drawCircle(AerionColors.TargetGreen.copy(alpha = 0.30f), 11f, dot)
        drawCircle(AerionColors.TargetGreen, 5.5f, dot)
    }
}

@Composable
private fun FloatPill(text: String, color: Color, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(Color(0xD90E161C))
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 6.dp)
    ) {
        Text(text, color = color, fontSize = 11.sp, fontWeight = FontWeight.Bold, letterSpacing = 0.6.sp)
    }
}

@Composable
private fun TinyStepChip(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(Color(0xFF19272F))
            .clickable { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(label, color = AerionColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}
