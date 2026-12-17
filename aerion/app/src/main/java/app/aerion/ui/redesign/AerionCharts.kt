package app.aerion.ui.redesign

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.ui.theme.AerionColors
import kotlin.math.max
import kotlin.math.min

@Composable
fun AerionLineChart(
    values: List<Float?>,
    color: Color,
    modifier: Modifier = Modifier,
    height: Dp = 130.dp,
    targetLow: Float? = null,
    targetHigh: Float? = null,
    yAxisLabels: List<String>? = null
) {
    if (yAxisLabels == null) {
        Box(modifier = modifier.fillMaxWidth().height(height)) {
            LineChartCanvas(values, color, targetLow, targetHigh, Modifier.fillMaxSize())
        }
    } else {
        Row(
            modifier = modifier.fillMaxWidth().height(height),
            verticalAlignment = Alignment.Top
        ) {
            Column(
                modifier = Modifier.width(32.dp).fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceBetween,
                horizontalAlignment = Alignment.End
            ) {
                yAxisLabels.forEach { label ->
                    Text(
                        text = label,
                        color = AerionColors.TextSubtle,
                        fontSize = 9.sp,
                        lineHeight = 10.sp,
                        style = AerionTabular,
                        maxLines = 1
                    )
                }
            }
            Spacer(Modifier.width(5.dp))
            Box(Modifier.weight(1f).fillMaxHeight()) {
                LineChartCanvas(values, color, targetLow, targetHigh, Modifier.fillMaxSize())
            }
        }
    }
}

@Composable
private fun LineChartCanvas(
    values: List<Float?>,
    color: Color,
    targetLow: Float?,
    targetHigh: Float?,
    modifier: Modifier = Modifier
) {
    Canvas(modifier = modifier) {
        val w = size.width
        val h = size.height
        val top = 8f
        val bottom = h - 8f
        val valid = values.filterNotNull()
        var lo = valid.minOrNull() ?: 0f
        var hi = valid.maxOrNull() ?: 1f
        if (targetLow != null) { lo = min(lo, targetLow); hi = max(hi, targetHigh ?: targetLow) }
        if (targetHigh != null) { hi = max(hi, targetHigh); lo = min(lo, targetLow ?: targetHigh) }
        if (hi - lo < 0.001f) { hi += 1f; lo -= 1f }
        val pad = (hi - lo) * 0.12f
        lo -= pad; hi += pad
        fun yOf(v: Float): Float = bottom - ((v - lo) / (hi - lo)).coerceIn(0f, 1f) * (bottom - top)
        for (i in 0..2) {
            val y = top + (bottom - top) * i / 2f
            drawLine(Color(0xFF1B2833), Offset(0f, y), Offset(w, y), strokeWidth = 1f)
        }
        if (targetLow != null && targetHigh != null) {
            val y1 = yOf(targetHigh)
            val y2 = yOf(targetLow)
            drawRect(
                color = AerionColors.Brand.copy(alpha = 0.10f),
                topLeft = Offset(0f, min(y1, y2)),
                size = Size(w, max(1f, kotlin.math.abs(y2 - y1)))
            )
        }
        if (values.isNotEmpty()) {
            var current: Path? = null
            var lastPoint: Offset? = null
            values.forEachIndexed { idx, v ->
                if (v == null) {
                    current = null
                } else {
                    val x = if (values.size == 1) w else w * idx / (values.size - 1).toFloat()
                    val pt = Offset(x, yOf(v))
                    if (current == null) {
                        current = Path().apply { moveTo(pt.x, pt.y) }
                    } else {
                        current!!.lineTo(pt.x, pt.y)
                    }
                    lastPoint = pt
                    if (idx == values.lastIndex || values.getOrNull(idx + 1) == null) {
                        current?.let {
                            drawPath(
                                it,
                                color = color,
                                style = Stroke(width = 2.4f, cap = StrokeCap.Round, join = StrokeJoin.Round)
                            )
                        }
                        current = null
                    }
                }
            }
            lastPoint?.let { drawCircle(color, radius = 4.5f, center = it) }
        }
    }
}

/**
 * Bar chart with a value above each bar and a label below it. Up to 8 bars share
 * the available width; longer series (e.g. 30 days) scroll horizontally.
 */
@Composable
fun AerionValueBarChart(
    values: List<Float?>,
    valueLabels: List<String>,
    xLabels: List<String>,
    color: Color,
    modifier: Modifier = Modifier,
    highlightLast: Boolean = true
) {
    if (values.isEmpty()) return
    val maxVal = values.filterNotNull().maxOrNull()?.takeIf { it > 0f } ?: 1f
    val count = values.size
    BoxWithConstraints(modifier = modifier.fillMaxWidth()) {
        val scrollable = count > 8
        val itemWidth = if (scrollable) 44.dp else maxWidth / count
        val scrollState = rememberScrollState()
        LaunchedEffect(scrollState.maxValue) {
            if (scrollable && scrollState.maxValue > 0) scrollState.scrollTo(scrollState.maxValue)
        }
        Row(
            modifier = if (scrollable) Modifier.fillMaxWidth().horizontalScroll(scrollState) else Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Bottom
        ) {
            values.forEachIndexed { idx, raw ->
                val v = raw
                val fraction = if (v != null && v > 0f) (v / maxVal).coerceIn(0f, 1f) else 0f
                val barW = if (scrollable) 22.dp else minOf(itemWidth * 0.55f, 34.dp)
                val isLast = highlightLast && idx == values.lastIndex
                Column(
                    modifier = Modifier.width(itemWidth),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Box(
                        modifier = Modifier.height(104.dp).fillMaxWidth(),
                        contentAlignment = Alignment.BottomCenter
                    ) {
                        Column(
                            horizontalAlignment = Alignment.CenterHorizontally,
                            verticalArrangement = Arrangement.Bottom
                        ) {
                            Text(
                                text = valueLabels.getOrElse(idx) { "" },
                                color = if (isLast) AerionColors.TextPrimary else AerionColors.TextMuted,
                                fontSize = 9.sp,
                                lineHeight = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                style = AerionTabular,
                                maxLines = 1,
                                overflow = TextOverflow.Clip,
                                textAlign = TextAlign.Center,
                                modifier = Modifier.width(itemWidth)
                            )
                            Spacer(Modifier.height(2.dp))
                            if (v == null || v <= 0f) {
                                Box(
                                    Modifier
                                        .width(barW)
                                        .height(3.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(AerionColors.Border)
                                )
                            } else {
                                Box(
                                    Modifier
                                        .width(barW)
                                        .height(maxOf(3.dp, 86.dp * fraction))
                                        .clip(RoundedCornerShape(topStart = 5.dp, topEnd = 5.dp, bottomStart = 2.dp, bottomEnd = 2.dp))
                                        .background(if (isLast) color else color.copy(alpha = 0.46f))
                                )
                            }
                        }
                    }
                    Spacer(Modifier.height(4.dp))
                    Text(
                        text = xLabels.getOrElse(idx) { "" },
                        color = if (isLast) AerionColors.TextMuted else AerionColors.TextSubtle,
                        fontSize = 9.sp,
                        lineHeight = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Clip,
                        textAlign = TextAlign.Center,
                        modifier = Modifier.width(itemWidth)
                    )
                }
            }
        }
    }
}

@Composable
fun AerionBarChart(
    values: List<Float?>,
    color: Color,
    modifier: Modifier = Modifier,
    height: Dp = 130.dp,
    highlightLast: Boolean = true,
    zeroMeansMissing: Boolean = true
) {
    Box(modifier = modifier.fillMaxWidth().height(height)) {
        Canvas(Modifier.fillMaxWidth().height(height)) {
            val w = size.width
            val h = size.height
            if (values.isEmpty()) return@Canvas
            val top = 8f
            val bottom = h - 6f
            val maxVal = values.filterNotNull().maxOrNull()?.coerceAtLeast(1f) ?: 1f
            val slot = w / values.size.toFloat()
            val barW = min(slot * 0.55f, 30f)
            for (i in 0..2) {
                val y = top + (bottom - top) * i / 2f
                drawLine(Color(0xFF1B2833), Offset(0f, y), Offset(w, y), strokeWidth = 1f)
            }
            values.forEachIndexed { idx, v ->
                val cx = slot * idx + slot / 2f
                if (v == null || (zeroMeansMissing && v <= 0f)) {
                    drawRoundRect(
                        color = Color(0xFF1B2833),
                        topLeft = Offset(cx - barW / 2f, bottom - 3f),
                        size = Size(barW, 3f),
                        cornerRadius = CornerRadius(2f, 2f)
                    )
                } else {
                    val bh = ((v / maxVal).coerceIn(0f, 1f)) * (bottom - top)
                    val isHighlight = highlightLast && idx == values.lastIndex
                    drawRoundRect(
                        color = if (isHighlight) color else color.copy(alpha = 0.48f),
                        topLeft = Offset(cx - barW / 2f, bottom - bh),
                        size = Size(barW, bh.coerceAtLeast(3f)),
                        cornerRadius = CornerRadius(6f, 6f)
                    )
                }
            }
        }
    }
}

@Composable
fun AerionDotGrid(
    values: List<Float>,
    modifier: Modifier = Modifier,
    columns: Int = 7,
    color: Color = AerionColors.Brand
) {
    val rows = (values.size + columns - 1) / columns
    val maxVal = values.maxOrNull()?.coerceAtLeast(1f) ?: 1f
    Box(modifier = modifier.fillMaxWidth().height((rows * 22).dp)) {
        Canvas(Modifier.fillMaxWidth().height((rows * 22).dp)) {
            val cellW = size.width / columns
            val cellH = size.height / rows
            val side = kotlin.math.min(cellW, cellH) * 0.78f
            values.forEachIndexed { idx, v ->
                val col = idx % columns
                val row = idx / columns
                val fraction = (v / maxVal).coerceIn(0f, 1f)
                val alpha = if (v <= 0f) 0f else (0.25f + fraction * 0.75f)
                val cx = col * cellW + cellW / 2f
                val cy = row * cellH + cellH / 2f
                drawRoundRect(
                    color = if (v <= 0f) Color(0xFF16222C) else color.copy(alpha = alpha),
                    topLeft = Offset(cx - side / 2f, cy - side / 2f),
                    size = Size(side, side),
                    cornerRadius = CornerRadius(side * 0.22f, side * 0.22f)
                )
            }
        }
    }
}
