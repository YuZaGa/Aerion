package app.aerion.ui.health

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.data.HealthInsights
import app.aerion.data.HealthRange
import app.aerion.data.SleepSession
import app.aerion.data.SleepStageKind
import app.aerion.data.SleepStageSample
import app.aerion.ui.theme.AerionColors
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun HealthCard(
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit
) {
    Card(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)
    ) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(10.dp),
            content = content
        )
    }
}

@Composable
fun CardSectionLabel(text: String, trailing: String? = null) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = text,
            color = AerionColors.TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            letterSpacing = 0.8.sp
        )
        trailing?.let {
            Text(text = it, color = AerionColors.TextMuted, fontSize = 11.sp)
        }
    }
}

@Composable
fun RangeToggle(
    selected: HealthRange,
    onSelect: (HealthRange) -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(AerionColors.Surface)
            .padding(4.dp),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        HealthRange.entries.forEach { range ->
            val active = range == selected
            Box(
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (active) AerionColors.TargetGreen else Color.Transparent)
                    .clickable { onSelect(range) }
                    .padding(vertical = 9.dp),
                contentAlignment = Alignment.Center
            ) {
                Text(
                    text = range.title,
                    color = if (active) AerionColors.Background else AerionColors.TextMuted,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Bold
                )
            }
        }
    }
}

@Composable
fun DetailTopBar(
    title: String,
    subtitle: String,
    onBack: () -> Unit,
    onShiftDay: ((Int) -> Unit)? = null
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(14.dp))
                .background(AerionColors.SurfaceElevated)
                .clickable { onBack() }
                .padding(horizontal = 14.dp, vertical = 9.dp)
        ) {
            Text("‹ Back", color = AerionColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
        }
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, color = AerionColors.TextPrimary, fontSize = 28.sp, fontWeight = FontWeight.Bold)
            if (onShiftDay != null) {
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    DayShiftButton("‹", enabled = true) { onShiftDay(-1) }
                    Text(subtitle, color = AerionColors.TextMuted, fontSize = 13.sp)
                    DayShiftButton("›", enabled = true) { onShiftDay(1) }
                }
            } else {
                Text(subtitle, color = AerionColors.TextMuted, fontSize = 13.sp)
            }
        }
    }
}

@Composable
private fun DayShiftButton(symbol: String, enabled: Boolean, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(RoundedCornerShape(8.dp))
            .background(AerionColors.SurfaceElevated)
            .clickable(enabled = enabled) { onClick() },
        contentAlignment = Alignment.Center
    ) {
        Text(symbol, color = if (enabled) AerionColors.TextPrimary else AerionColors.TextMuted, fontSize = 15.sp, fontWeight = FontWeight.Bold)
    }
}

@Composable
fun HeroValue(
    value: String,
    unit: String,
    caption: String,
    accent: Color = AerionColors.TextPrimary,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(3.dp)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(
                text = value,
                color = accent,
                fontSize = 40.sp,
                fontWeight = FontWeight.Bold,
                style = TextStyle(fontFeatureSettings = "tnum")
            )
            if (unit.isNotEmpty()) {
                Text(
                    text = unit,
                    color = AerionColors.TextMuted,
                    fontSize = 15.sp,
                    fontWeight = FontWeight.Medium,
                    modifier = Modifier.padding(bottom = 7.dp)
                )
            }
        }
        Text(caption, color = AerionColors.TextMuted, fontSize = 12.sp)
    }
}

data class StatItem(val label: String, val value: String, val sub: String? = null, val accent: Color = AerionColors.TextPrimary)

@Composable
fun StatGrid(items: List<StatItem>, columns: Int = 2, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        items.chunked(columns).forEach { rowItems ->
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                rowItems.forEach { item ->
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clip(RoundedCornerShape(16.dp))
                            .background(AerionColors.SurfaceElevated)
                            .padding(horizontal = 12.dp, vertical = 10.dp),
                        verticalArrangement = Arrangement.spacedBy(2.dp)
                    ) {
                        Text(item.label.uppercase(Locale.getDefault()), color = AerionColors.TextMuted, fontSize = 9.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.6.sp, maxLines = 1)
                        Text(
                            text = item.value,
                            color = item.accent,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            style = TextStyle(fontFeatureSettings = "tnum")
                        )
                        item.sub?.let {
                            Text(it, color = AerionColors.TextMuted, fontSize = 10.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
                repeat(columns - rowItems.size) { Spacer(Modifier.weight(1f)) }
            }
        }
    }
}

@Composable
fun LegendDot(color: Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(5.dp)) {
        Box(Modifier.size(8.dp).clip(RoundedCornerShape(2.dp)).background(color))
        Text(label, color = AerionColors.TextMuted, fontSize = 10.sp)
    }
}

/** Full-day line chart with a 00-24h x-axis and right-hand y labels. */
@Composable
fun DayLineChart(
    points: List<Pair<Long, Int>>,
    dayStartMs: Long,
    dayEndMs: Long,
    color: Color,
    yMin: Int,
    yMax: Int,
    modifier: Modifier = Modifier,
    xLabels: List<String> = listOf("00:00", "06:00", "12:00", "18:00", "24:00")
) {
    val safeMin = yMin.coerceAtLeast(0)
    val safeMax = yMax.coerceAtLeast(safeMin + 1)
    Column(modifier = modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().height(160.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                Canvas(Modifier.fillMaxSize()) {
                    val rangeX = (dayEndMs - dayStartMs).coerceAtLeast(1L).toFloat()
                    val rangeY = (safeMax - safeMin).toFloat()
                    fun xFor(t: Long): Float = size.width * ((t - dayStartMs).toFloat() / rangeX).coerceIn(0f, 1f)
                    fun yFor(v: Int): Float = size.height * (1f - (v - safeMin) / rangeY).coerceIn(0f, 1f)

                    for (i in 0..2) {
                        val gy = size.height * i / 2f
                        drawLine(AerionColors.CardBorder.copy(alpha = 0.55f), Offset(0f, gy), Offset(size.width, gy), 1f)
                    }
                    for (i in 1..3) {
                        val gx = size.width * i / 4f
                        drawLine(AerionColors.CardBorder.copy(alpha = 0.35f), Offset(gx, 0f), Offset(gx, size.height), 1f)
                    }
                    if (points.isEmpty()) return@Canvas

                    val maxGapMs = 15 * 60_000L
                    val runs = ArrayList<List<Pair<Long, Int>>>()
                    var currentRun = ArrayList<Pair<Long, Int>>()
                    points.forEach { point ->
                        if (currentRun.isNotEmpty() && point.first - currentRun.last().first > maxGapMs) {
                            runs.add(currentRun)
                            currentRun = ArrayList()
                        }
                        currentRun.add(point)
                    }
                    if (currentRun.isNotEmpty()) runs.add(currentRun)

                    runs.forEach { run ->
                        if (run.size == 1) {
                            val (ts, v) = run.first()
                            drawCircle(color, 4f, Offset(xFor(ts), yFor(v)))
                            return@forEach
                        }
                        val path = Path()
                        run.forEachIndexed { idx, (ts, v) ->
                            val x = xFor(ts)
                            val y = yFor(v)
                            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                        }
                        val fill = Path().apply {
                            addPath(path)
                            lineTo(xFor(run.last().first), size.height)
                            lineTo(xFor(run.first().first), size.height)
                            close()
                        }
                        drawPath(fill, Brush.verticalGradient(listOf(color.copy(alpha = 0.24f), Color.Transparent)))
                        drawPath(path, color, style = Stroke(width = 4f, cap = StrokeCap.Round))
                    }
                    val last = points.last()
                    val dot = Offset(xFor(last.first), yFor(last.second))
                    drawCircle(color.copy(alpha = 0.28f), 10f, dot)
                    drawCircle(color, 5f, dot)
                }
            }
            Column(
                modifier = Modifier.width(38.dp).fillMaxHeight().padding(start = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                Text("$safeMax", color = AerionColors.TextMuted, fontSize = 10.sp)
                Text("${(safeMin + safeMax) / 2}", color = AerionColors.TextMuted, fontSize = 10.sp)
                Text("$safeMin", color = AerionColors.TextMuted, fontSize = 10.sp)
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth().padding(end = 38.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            xLabels.forEach { label ->
                Text(label, color = AerionColors.TextMuted, fontSize = 10.sp)
            }
        }
    }
}

data class DayBar(
    val label: String,
    val min: Int? = null,
    val max: Int? = null,
    val avg: Int? = null
)

/**
 * Vertical day-by-day bars. By default bars span daily min..max (range bars);
 * with spanFromZero=true each bar runs from 0 up to its value.
 */
@Composable
fun DayBarChart(
    bars: List<DayBar>,
    color: Color,
    modifier: Modifier = Modifier,
    yMin: Int? = null,
    yMax: Int? = null,
    spanFromZero: Boolean = false,
    height: Int = 160
) {
    val values = bars.flatMap { listOfNotNull(it.min, it.max, it.avg) }
    if (values.isEmpty()) {
        Box(
            modifier = modifier.fillMaxWidth().height(height.dp),
            contentAlignment = Alignment.Center
        ) {
            Text("No measured data in this range.", color = AerionColors.TextMuted, fontSize = 13.sp)
        }
        return
    }
    val low = yMin ?: (if (spanFromZero) 0 else (values.minOrNull() ?: 0).let { if (it > 10) it - 10 else 0 })
    val high = yMax ?: (values.maxOrNull() ?: 1).let { it + 5 }
    val safeHigh = high.coerceAtLeast(low + 1)
    val dense = bars.size > 12
    Column(modifier = modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().height(height.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                Canvas(Modifier.fillMaxSize()) {
                    for (i in 0..2) {
                        val gy = size.height * i / 2f
                        drawLine(AerionColors.CardBorder.copy(alpha = 0.55f), Offset(0f, gy), Offset(size.width, gy), 1f)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(if (dense) 2.dp else 6.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    bars.forEach { bar ->
                        BoxWithConstraints(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            contentAlignment = Alignment.BottomCenter
                        ) {
                            val topValue = bar.max ?: bar.avg ?: bar.min
                            if (topValue != null) {
                                val top = topValue.coerceIn(low, safeHigh)
                                val bottomValue = if (spanFromZero) low else (bar.min ?: topValue).coerceIn(low, safeHigh)
                                val topFrac = 1f - (top - low).toFloat() / (safeHigh - low)
                                val bottomFrac = 1f - (bottomValue - low).toFloat() / (safeHigh - low)
                                val barHeightFrac = (bottomFrac - topFrac).coerceIn(0.02f, 1f)
                                val barWidth = if (dense) 0.72f else 0.42f
                                Box(
                                    modifier = Modifier
                                        .fillMaxWidth(barWidth)
                                        .fillMaxHeight(barHeightFrac)
                                        .offset(y = maxHeight * topFrac)
                                        .clip(RoundedCornerShape(if (dense) 3.dp else 6.dp))
                                        .background(color)
                                )
                            }
                        }
                    }
                }
            }
            Column(
                modifier = Modifier.width(38.dp).fillMaxHeight().padding(start = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                Text("$safeHigh", color = AerionColors.TextMuted, fontSize = 10.sp)
                Text("${(low + safeHigh) / 2}", color = AerionColors.TextMuted, fontSize = 10.sp)
                Text("$low", color = AerionColors.TextMuted, fontSize = 10.sp)
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth().padding(end = 38.dp)) {
            bars.forEachIndexed { idx, bar ->
                val showLabel = !dense || idx == 0 || idx == bars.lastIndex || idx % 5 == 0
                Text(
                    text = if (showLabel) bar.label else "",
                    color = AerionColors.TextMuted,
                    fontSize = 9.sp,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

/** Distinct colour used for daytime nap sessions in the combined sleep timeline. */
val SleepNapColor = Color(0xFFF472B6)

data class SleepChartSession(
    val session: SleepSession,
    val stages: List<SleepStageSample>,
    val isPrimary: Boolean
)

/**
 * Combined sleep timeline: main night stages plus naps (in a distinct colour block), optional
 * x-axis time labels, and an optional heart-rate overlay.
 */
@Composable
fun SleepStageChart(
    sessions: List<SleepChartSession>,
    startMs: Long,
    endMs: Long,
    hrPoints: List<Pair<Long, Int>> = emptyList(),
    showHeartRate: Boolean = false,
    modifier: Modifier = Modifier
) {
    val sortedSessions = sessions.sortedBy { it.session.startMs }
    if (sortedSessions.isEmpty() || endMs <= startMs) return
    val totalMs = (endMs - startMs).coerceAtLeast(1L).toFloat()
    val timeFmt = remember(startMs, endMs) { SimpleDateFormat("HH:mm", Locale.getDefault()) }
    fun level(stage: Int): Int = when (stage) {
        2 -> 0 // deep (bottom)
        3 -> 1 // light
        4 -> 2 // rem
        5 -> 3 // awake (top)
        else -> 1
    }
    fun colorFor(stage: Int, isPrimary: Boolean): Color = when {
        stage == 5 -> AerionColors.LoadAmber
        !isPrimary -> SleepNapColor
        stage == 2 -> AerionColors.SleepIndigo
        stage == 3 -> AerionColors.BelowSky
        stage == 4 -> AerionColors.TargetGreen
        else -> AerionColors.TextMuted
    }
    Column(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(AerionColors.SurfaceElevated)
            .padding(8.dp)
    ) {
        Canvas(Modifier.fillMaxWidth().height(150.dp)) {
            val rowH = size.height / 4f
            val blockH = rowH * 16f / 32f
            fun yFor(level: Int): Float = size.height - (level + 0.5f) * rowH
            val dashed = PathEffect.dashPathEffect(floatArrayOf(8f, 8f), 0f)
            for (i in 0..3) {
                val gy = size.height - i * rowH
                drawLine(AerionColors.CardBorder.copy(alpha = 0.55f), Offset(0f, gy), Offset(size.width, gy), 1f, pathEffect = dashed)
            }
            for (i in 1..3) {
                val gx = size.width * i / 4f
                drawLine(AerionColors.CardBorder.copy(alpha = 0.28f), Offset(gx, 0f), Offset(gx, size.height), 1f, pathEffect = dashed)
            }
            // Nap session background blocks.
            sortedSessions.filter { !it.isPrimary }.forEach { chartSession ->
                val x1 = size.width * ((chartSession.session.startMs - startMs) / totalMs).coerceIn(0f, 1f)
                val x2 = size.width * ((chartSession.session.endMs - startMs) / totalMs).coerceIn(0f, 1f)
                val w = (x2 - x1).coerceAtLeast(4f)
                drawRoundRect(
                    color = SleepNapColor.copy(alpha = 9f / 100f),
                    topLeft = Offset(x1, 0f),
                    size = Size(w, size.height),
                    cornerRadius = CornerRadius(6f, 6f)
                )
                drawRoundRect(
                    color = SleepNapColor.copy(alpha = 45f / 100f),
                    topLeft = Offset(x1, 0f),
                    size = Size(w, size.height),
                    cornerRadius = CornerRadius(6f, 6f),
                    style = Stroke(width = 1f)
                )
            }
            sortedSessions.forEach { chartSession ->
                val session = chartSession.session
                val stages = chartSession.stages
                    .filter { it.timestampMs in session.startMs..session.endMs }
                    .sortedBy { it.timestampMs }
                var prevY: Float? = null
                stages.forEachIndexed { idx, stage ->
                    val segStart = stage.timestampMs.coerceIn(session.startMs, session.endMs)
                    val nextTs = stages.getOrNull(idx + 1)?.timestampMs?.coerceAtMost(session.endMs) ?: session.endMs
                    val segEnd = nextTs.coerceAtLeast(segStart)
                    if (segEnd <= segStart) return@forEachIndexed
                    val x1 = size.width * ((segStart - startMs) / totalMs).coerceIn(0f, 1f)
                    val x2 = size.width * ((segEnd - startMs) / totalMs).coerceIn(0f, 1f)
                    val y = yFor(level(stage.stage))
                    val color = colorFor(stage.stage, chartSession.isPrimary)
                    prevY?.let { py ->
                        if (kotlin.math.abs(py - y) > 1f) {
                            drawLine(color.copy(alpha = 0.82f), Offset(x1, py), Offset(x1, y), 2f)
                        }
                    }
                    drawRoundRect(
                        color = color,
                        topLeft = Offset(x1, y - blockH / 2f),
                        size = Size((x2 - x1).coerceAtLeast(2f), blockH),
                        cornerRadius = CornerRadius(3f, 3f)
                    )
                    prevY = y
                }
            }
            if (showHeartRate) {
                val hr = hrPoints
                    .filter { it.first in startMs..endMs && it.second in 30..240 }
                    .sortedBy { it.first }
                if (hr.size >= 2) {
                    val minHr = hr.minOf { it.second }.toFloat()
                    val maxHr = hr.maxOf { it.second }.toFloat()
                    val span = (maxHr - minHr).coerceAtLeast(8f)
                    val lo = minHr - span * 0.12f
                    val hi = maxHr + span * 0.12f
                    val path = Path()
                    hr.forEachIndexed { idx, (ts, bpm) ->
                        val x = size.width * ((ts - startMs) / totalMs).coerceIn(0f, 1f)
                        val y = size.height * (1f - ((bpm - lo) / (hi - lo)).coerceIn(0f, 1f))
                        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, AerionColors.AboveCoral, style = Stroke(width = 2.5f, cap = StrokeCap.Round))
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            for (i in 0..4) {
                val ts = startMs + ((endMs - startMs) * i / 4)
                Text(
                    text = timeFmt.format(Date(ts)),
                    color = AerionColors.TextMuted,
                    fontSize = 9.sp,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
            }
        }
    }
}

@Composable
fun SleepStageShareRow(
    kind: SleepStageKind,
    minutes: Int,
    percent: Int,
    color: Color,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.Bottom) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                LegendDot(color, kind.label)
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.Bottom) {
                Text(
                    text = if (minutes > 0) "$percent%" else "--",
                    color = AerionColors.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    style = TextStyle(fontFeatureSettings = "tnum")
                )
                Text(
                    text = if (minutes > 0) app.aerion.data.HealthFormat.formatMinutes(minutes) else "",
                    color = AerionColors.TextMuted,
                    fontSize = 11.sp
                )
            }
        }
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(12.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(AerionColors.SurfaceElevated)
        ) {
            if (minutes > 0 && percent > 0) {
                Box(
                    Modifier
                        .fillMaxWidth((percent / 100f).coerceIn(0f, 1f))
                        .fillMaxHeight()
                        .background(color.copy(alpha = 0.9f))
                )
            }
        }
    }
}

@Composable
fun HourlyStandingBars(hours: List<Boolean>, modifier: Modifier = Modifier) {
    Column(modifier = modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth().height(110.dp),
            horizontalArrangement = Arrangement.spacedBy(3.dp)
        ) {
            hours.forEach { active ->
                Box(
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    contentAlignment = Alignment.Center
                ) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth(0.68f)
                            .fillMaxHeight()
                            .clip(RoundedCornerShape(3.dp))
                            .background(if (active) AerionColors.BelowSky else AerionColors.BelowSky.copy(alpha = 0.16f))
                    )
                }
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            listOf("00:00", "06:00", "12:00", "18:00", "24:00").forEach { label ->
                Text(label, color = AerionColors.TextMuted, fontSize = 10.sp)
            }
        }
    }
}

@Composable
fun SleepStackedBars(
    sessions: List<SleepSession>,
    modifier: Modifier = Modifier,
    highlightStartMs: Long? = null,
    dayIsos: List<String>? = null
) {
    if (sessions.isEmpty()) return
    val byDate = remember(sessions) { sessions.associateBy { it.dateIso } }
    val slots = dayIsos?.takeIf { it.isNotEmpty() }
        ?: sessions.map { it.dateIso }.distinct().sorted()
    if (slots.isEmpty()) return
    val dense = slots.size > 10
    val topMinutes = maxOf(480, sessions.maxOf { it.totalMinutes })
    val dayFmt = remember { SimpleDateFormat("EEE d", Locale.getDefault()) }
    val denseFmt = remember { SimpleDateFormat("M/d", Locale.getDefault()) }
    val isoFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    fun dateFor(iso: String): Date = runCatching { isoFmt.parse(iso) }.getOrNull() ?: Date()
    fun axisLabel(minutes: Int): String = if (minutes <= 0) "0h" else "${minutes / 60}h"
    Column(modifier = modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().height(140.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                Canvas(Modifier.fillMaxSize()) {
                    for (i in 0..2) {
                        val gy = size.height * i / 2f
                        drawLine(AerionColors.CardBorder.copy(alpha = 0.55f), Offset(0f, gy), Offset(size.width, gy), 1f)
                    }
                }
                Row(
                    modifier = Modifier.fillMaxSize(),
                    horizontalArrangement = Arrangement.spacedBy(if (dense) 2.dp else 6.dp),
                    verticalAlignment = Alignment.Bottom
                ) {
                    slots.forEach { iso ->
                        val session = byDate[iso]
                        BoxWithConstraints(
                            modifier = Modifier.weight(1f).fillMaxHeight(),
                            contentAlignment = Alignment.BottomCenter
                        ) {
                            if (session != null) {
                                val total = session.totalMinutes.coerceAtLeast(0)
                                val frac = (total / topMinutes.toFloat()).coerceIn(0.03f, 1f)
                                val deep = session.deepMinutes ?: 0
                                val light = session.lightMinutes ?: 0
                                val rem = session.remMinutes ?: 0
                                val awake = session.awakeMinutes ?: 0
                                val hasStages = deep + light + rem + awake > 0
                                val barWidth = minOf(
                                    maxWidth * (if (dense) 0.78f else 0.5f),
                                    if (dense) 18.dp else 36.dp
                                )
                                if (hasStages) {
                                    Column(
                                        modifier = Modifier
                                            .width(barWidth)
                                            .fillMaxHeight(frac)
                                            .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp))
                                    ) {
                                        if (awake > 0) Box(Modifier.weight(awake.toFloat()).fillMaxWidth().background(AerionColors.LoadAmber))
                                        if (rem > 0) Box(Modifier.weight(rem.toFloat()).fillMaxWidth().background(AerionColors.TargetGreen))
                                        if (light > 0) Box(Modifier.weight(light.toFloat()).fillMaxWidth().background(AerionColors.BelowSky))
                                        if (deep > 0) Box(Modifier.weight(deep.toFloat()).fillMaxWidth().background(AerionColors.SleepIndigo))
                                    }
                                } else {
                                    Box(
                                        modifier = Modifier
                                            .width(barWidth)
                                            .fillMaxHeight(frac)
                                            .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp))
                                            .background(AerionColors.SleepIndigo)
                                    )
                                }
                            }
                        }
                    }
                }
            }
            Column(
                modifier = Modifier.width(38.dp).fillMaxHeight().padding(start = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                Text(axisLabel(topMinutes), color = AerionColors.TextMuted, fontSize = 10.sp)
                Text(axisLabel(topMinutes / 2), color = AerionColors.TextMuted, fontSize = 10.sp)
                Text("0h", color = AerionColors.TextMuted, fontSize = 10.sp)
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(
            modifier = Modifier.fillMaxWidth().padding(end = 38.dp),
            horizontalArrangement = Arrangement.spacedBy(if (dense) 2.dp else 6.dp)
        ) {
            slots.forEachIndexed { idx, iso ->
                val highlighted = highlightStartMs != null && byDate[iso]?.startMs == highlightStartMs
                val showLabel = !dense || idx == 0 || idx == slots.lastIndex || idx % 5 == 0
                Text(
                    text = if (showLabel) (if (dense) denseFmt else dayFmt).format(dateFor(iso)) else "",
                    color = if (highlighted) AerionColors.TargetGreen else AerionColors.TextMuted,
                    fontSize = 9.sp,
                    fontWeight = if (highlighted) FontWeight.Bold else FontWeight.Normal,
                    textAlign = TextAlign.Center,
                    maxLines = 1,
                    modifier = Modifier.weight(1f)
                )
            }
        }
    }
}

@Composable
fun ClockLineChart(
    values: List<Pair<Long, Int>>,
    color: Color,
    modifier: Modifier = Modifier,
    yPadMinutes: Int = 30
) {
    if (values.size < 2) return
    val low = (values.minOf { it.second } - yPadMinutes) / 30 * 30
    val high = ((values.maxOf { it.second } + yPadMinutes) / 30 + 1) * 30
    val safeHigh = high.coerceAtLeast(low + 30)
    Column(modifier = modifier.fillMaxWidth()) {
        Row(Modifier.fillMaxWidth().height(110.dp)) {
            Box(Modifier.weight(1f).fillMaxHeight()) {
                Canvas(Modifier.fillMaxSize()) {
                    val minX = values.first().first
                    val maxX = values.last().first
                    val rangeX = (maxX - minX).coerceAtLeast(1L).toFloat()
                    val rangeY = (safeHigh - low).toFloat()
                    fun xFor(t: Long): Float = if (values.size == 1) size.width / 2f else size.width * ((t - minX) / rangeX)
                    fun yFor(v: Int): Float = size.height * (1f - (v - low) / rangeY).coerceIn(0f, 1f)
                    for (i in 0..2) {
                        val gy = size.height * i / 2f
                        drawLine(AerionColors.CardBorder.copy(alpha = 0.55f), Offset(0f, gy), Offset(size.width, gy), 1f)
                    }
                    val path = Path()
                    values.forEachIndexed { idx, (ts, v) ->
                        val x = xFor(ts)
                        val y = yFor(v)
                        if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
                    }
                    drawPath(path, color, style = Stroke(width = 4f, cap = StrokeCap.Round))
                    values.forEach { (ts, v) ->
                        drawCircle(color, 5f, Offset(xFor(ts), yFor(v)))
                    }
                }
            }
            Column(
                modifier = Modifier.width(44.dp).fillMaxHeight().padding(start = 6.dp),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                Text(HealthInsights.formatClockMinute(safeHigh), color = AerionColors.TextMuted, fontSize = 10.sp)
                Text(HealthInsights.formatClockMinute(((low + safeHigh) / 2)), color = AerionColors.TextMuted, fontSize = 10.sp)
                Text(HealthInsights.formatClockMinute(low), color = AerionColors.TextMuted, fontSize = 10.sp)
            }
        }
        Spacer(Modifier.height(4.dp))
        Row(Modifier.fillMaxWidth().padding(end = 44.dp), horizontalArrangement = Arrangement.SpaceBetween) {
            val dayFmt = SimpleDateFormat("EEE", Locale.getDefault())
            values.forEachIndexed { idx, (ts, _) ->
                val show = values.size <= 8 || idx == 0 || idx == values.lastIndex || idx % 5 == 0
                Text(
                    text = if (show) dayFmt.format(Date(ts)) else "",
                    color = AerionColors.TextMuted,
                    fontSize = 9.sp,
                    modifier = Modifier.weight(1f),
                    textAlign = TextAlign.Center
                )
            }
        }
    }
}

@Composable
fun MiniSparkline(
    points: List<Pair<Long, Int>>,
    color: Color,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        if (points.size < 2) {
            val y = size.height / 2f
            drawLine(color.copy(alpha = 0.25f), Offset(0f, y), Offset(size.width, y), 2f)
            return@Canvas
        }
        val minV = points.minOf { it.second }
        val maxV = points.maxOf { it.second }
        val range = (maxV - minV).coerceAtLeast(1).toFloat()
        val minX = points.first().first
        val maxX = points.last().first
        val rangeX = (maxX - minX).coerceAtLeast(1L).toFloat()
        val path = Path()
        points.forEachIndexed { idx, (ts, v) ->
            val x = size.width * ((ts - minX) / rangeX).coerceIn(0f, 1f)
            val y = size.height * (1f - (v - minV) / range)
            if (idx == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        drawPath(path, color, style = Stroke(width = 3f, cap = StrokeCap.Round))
    }
}

@Composable
fun MiniSleepStageBar(session: SleepSession?, modifier: Modifier = Modifier) {
    val deep = session?.deepMinutes ?: 0
    val light = session?.lightMinutes ?: 0
    val rem = session?.remMinutes ?: 0
    val awake = session?.awakeMinutes ?: 0
    val total = deep + light + rem + awake
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(AerionColors.SurfaceElevated),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (total > 0) {
            if (deep > 0) Box(Modifier.weight(deep.toFloat()).fillMaxHeight().background(AerionColors.SleepIndigo))
            if (light > 0) Box(Modifier.weight(light.toFloat()).fillMaxHeight().background(AerionColors.BelowSky))
            if (rem > 0) Box(Modifier.weight(rem.toFloat()).fillMaxHeight().background(AerionColors.TargetGreen))
            if (awake > 0) Box(Modifier.weight(awake.toFloat()).fillMaxHeight().background(AerionColors.LoadAmber))
        }
    }
}

@Composable
fun MiniDistributionBar(segments: List<Pair<Int, Color>>, modifier: Modifier = Modifier) {
    val total = segments.sumOf { it.first }
    Row(
        modifier = modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(4.dp))
            .background(AerionColors.SurfaceElevated),
        horizontalArrangement = Arrangement.spacedBy(2.dp)
    ) {
        if (total > 0) {
            segments.forEach { (value, color) ->
                if (value > 0) {
                    Box(Modifier.weight(value.toFloat()).fillMaxHeight().background(color))
                }
            }
        }
    }
}
