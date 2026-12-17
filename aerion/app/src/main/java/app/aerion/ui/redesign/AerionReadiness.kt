package app.aerion.ui.redesign

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.data.CyclingSession
import app.aerion.data.DailyCheckIn
import app.aerion.data.HealthDashboardState
import app.aerion.data.HealthFormat
import app.aerion.data.RideAnalytics
import app.aerion.ui.theme.AerionColors
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale
import kotlin.math.roundToInt

data class ReadinessFactor(
    val label: String,
    val value: String,
    val detail: String,
    val score: Int
)

data class ReadinessResult(
    val score: Int?,
    val label: String,
    val summary: String,
    val color: Color,
    val factors: List<ReadinessFactor>,
    val sleepScore: Int?
)

/**
 * Local, transparent readiness estimate built only from data Aerion already has:
 * sleep duration/efficiency, resting HR vs personal baseline, training load balance
 * (estimated TRIMP from recorded rides) and the optional daily check-in.
 * It is intentionally labelled as an estimate, not a medical or clinical score.
 */
fun computeReadiness(
    health: HealthDashboardState,
    sessions: List<CyclingSession>,
    checkIn: DailyCheckIn?,
    nowMs: Long = System.currentTimeMillis()
): ReadinessResult {
    val todayIso = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(nowMs))
    val factors = ArrayList<ReadinessFactor>()

    val sleep = health.lastSleep
    var sleepScore: Int? = null
    if (sleep != null && sleep.totalMinutes > 0) {
        val durationScore = ((sleep.totalMinutes / 450f).coerceIn(0f, 1f) * 100f)
        val eff = sleep.efficiencyPercent
        val effScore = if (eff != null) ((eff - 70f) / 25f * 100f).coerceIn(0f, 100f) else durationScore
        val score = (durationScore * 0.65f + effScore * 0.35f).roundToInt().coerceIn(0, 100)
        sleepScore = score
        factors.add(
            ReadinessFactor(
                label = "Sleep",
                value = HealthFormat.formatMinutes(sleep.totalMinutes),
                detail = buildString {
                    if (sleep.totalMinutes < 450) append("Below 7.5h target")
                    if (eff != null) {
                        if (isNotEmpty()) append(" · ")
                        append("$eff% efficiency")
                    }
                }.ifBlank { "Measured by watch" },
                score = score
            )
        )
    }

    val restingHr = health.today?.restingHr
    val baseline = health.recentDays
        .filter { it.dateIso != todayIso }
        .sortedByDescending { it.dateIso }
        .take(7)
        .mapNotNull { it.restingHr }
        .takeIf { it.isNotEmpty() }
        ?.average()
        ?.roundToInt()
    if (restingHr != null) {
        val score = if (baseline != null) {
            val delta = restingHr - baseline
            if (delta <= 0) (80 + (-delta) * 5).coerceAtMost(100) else (80 - delta * 8).coerceAtLeast(15)
        } else 75
        factors.add(
            ReadinessFactor(
                label = "Resting HR",
                value = "$restingHr bpm",
                detail = if (baseline != null) {
                    val delta = restingHr - baseline
                    when {
                        delta <= -1 -> "${-delta} below baseline ($baseline bpm)"
                        delta >= 1 -> "$delta above baseline ($baseline bpm)"
                        else -> "At baseline ($baseline bpm)"
                    }
                } else "No baseline yet",
                score = score
            )
        )
    }

    // Training load balance from recorded rides (local estimated TRIMP; no watch load fields needed).
    fun effectiveTrimp(s: CyclingSession): Float =
        if (s.trimp > 0f) s.trimp else RideAnalytics.computeEstimatedTrimp(
            s.timeBelowSeconds, s.timeInTargetSeconds, s.timeAboveSeconds
        )

    val dayCal = Calendar.getInstance().apply {
        timeInMillis = nowMs
        set(Calendar.HOUR_OF_DAY, 0)
        set(Calendar.MINUTE, 0)
        set(Calendar.SECOND, 0)
        set(Calendar.MILLISECOND, 0)
    }
    val todayStartMs = dayCal.timeInMillis
    val yesterdayStartMs = (dayCal.clone() as Calendar).apply { add(Calendar.DAY_OF_YEAR, -1) }.timeInMillis
    val weekStart7 = todayStartMs - 6L * 24 * 3600 * 1000
    val start28 = todayStartMs - 27L * 24 * 3600 * 1000
    val acute = sessions.filter { it.startedAtMs >= weekStart7 }.sumOf { effectiveTrimp(it).toDouble() }.toFloat()
    val chronic = (sessions.filter { it.startedAtMs >= start28 }.sumOf { effectiveTrimp(it).toDouble() } / 4.0).toFloat()
    val yesterdayLoad = sessions.filter { it.startedAtMs in yesterdayStartMs until todayStartMs }
        .sumOf { effectiveTrimp(it).toDouble() }.toFloat()
    val baseLoadScore = when {
        acute <= 0f && chronic <= 0f -> 70
        chronic <= 0f -> 85
        else -> {
            val ratio = acute / chronic
            when {
                ratio < 0.4f -> 80
                ratio <= 1.3f -> 95
                ratio <= 1.6f -> 75
                ratio <= 2.0f -> 55
                else -> 35
            }
        }
    }
    // If yesterday was a hard day and sleep/resting HR look strained, reduce the load factor.
    val strained = (sleep == null || sleep.totalMinutes < 360) ||
        (restingHr != null && baseline != null && restingHr - baseline >= 3)
    val penalty = if (yesterdayLoad > chronic.coerceAtLeast(1f) * 0.8f && strained) 15 else 0
    val loadScore = (baseLoadScore - penalty).coerceIn(15, 100)
    factors.add(
        ReadinessFactor(
            label = "Training load",
            value = "%.0f".format(acute),
            detail = when {
                acute <= 0f && chronic <= 0f -> "Yesterday 0 · no recent rides"
                chronic <= 0f -> "Yesterday %.0f · 7-day %.0f TRIMP est.".format(yesterdayLoad, acute)
                else -> "Yesterday %.0f · 7d %.0f vs 4-week avg %.0f".format(yesterdayLoad, acute, chronic)
            },
            score = loadScore
        )
    )

    if (checkIn != null) {
        val avg = (checkIn.restedScore.coerceIn(1, 5) + checkIn.energyScore.coerceIn(1, 5)) / 2f
        factors.add(
            ReadinessFactor(
                label = "Check-in",
                value = "${"%.1f".format(avg)} / 5",
                detail = "Rested ${checkIn.restedScore}/5 · Energy ${checkIn.energyScore}/5",
                score = ((avg - 1f) / 4f * 100f).roundToInt().coerceIn(0, 100)
            )
        )
    }

    if (factors.isEmpty()) {
        return ReadinessResult(
            score = null,
            label = "No data yet",
            summary = "Sync your watch to see a local readiness estimate.",
            color = AerionColors.TextMuted,
            factors = emptyList(),
            sleepScore = null
        )
    }

    val weights = mapOf("Sleep" to 0.35f, "Resting HR" to 0.25f, "Training load" to 0.15f, "Check-in" to 0.10f)
    var weighted = 0f
    var totalWeight = 0f
    factors.forEach { f ->
        val w = weights[f.label] ?: 0.1f
        weighted += f.score * w
        totalWeight += w
    }
    val score = (weighted / totalWeight.coerceAtLeast(0.01f)).roundToInt().coerceIn(0, 100)
    val (label, color) = when {
        score >= 80 -> "Ready" to AerionColors.Brand
        score >= 60 -> "Steady" to AerionColors.Spo2
        score >= 40 -> "Take it easy" to AerionColors.Stress
        else -> "Rest" to AerionColors.Heart
    }
    val summary = when {
        score >= 80 -> "Sleep, resting HR and load look balanced today."
        score >= 60 -> "Reasonable baseline today — keep effort comfortable."
        score >= 40 -> "Some signals are low; an easier session may fit better."
        else -> "Recovery signals are strained today; prioritise rest."
    }
    return ReadinessResult(
        score = score,
        label = label,
        summary = summary,
        color = color,
        factors = factors,
        sleepScore = sleepScore
    )
}

@Composable
fun AerionReadinessCard(
    result: ReadinessResult,
    modifier: Modifier = Modifier,
    compact: Boolean = false,
    onClick: (() -> Unit)? = null
) {
    val score = result.score
    AerionCard(
        modifier = modifier,
        padding = PaddingValues(if (compact) 16.dp else 18.dp),
        borderColor = if (score != null && score >= 60) result.color.copy(alpha = 0.22f) else AerionColors.Border,
        onClick = onClick
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = "Readiness",
                color = if (compact) AerionColors.TextMuted else AerionColors.TextPrimary,
                fontSize = if (compact) 12.sp else 15.sp,
                fontWeight = FontWeight.SemiBold
            )
            AerionPill(
                text = "Local estimate",
                color = AerionColors.TextMuted,
                background = AerionColors.SurfaceRaised
            )
        }
        if (score == null) {
            Text(
                text = result.summary,
                color = AerionColors.TextMuted,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 6.dp)
            )
            return@AerionCard
        }
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.padding(top = 6.dp)
        ) {
            Text(
                text = score.toString(),
                color = result.color,
                fontSize = if (compact) 30.sp else 40.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-1).sp,
                style = AerionTabular
            )
            Spacer(Modifier.width(10.dp))
            Column {
                Text(result.label, color = AerionColors.TextPrimary, fontSize = if (compact) 15.sp else 17.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = result.summary,
                    color = AerionColors.TextMuted,
                    fontSize = 12.sp,
                    lineHeight = 16.sp
                )
            }
        }
        if (!compact) {
            Column(
                modifier = Modifier.padding(top = 12.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                result.factors.forEach { f ->
                    Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(f.label, color = AerionColors.TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text("${f.score}/100", color = AerionColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, style = AerionTabular)
                        }
                        AerionProgressBar(
                            fraction = f.score / 100f,
                            color = when {
                                f.score >= 75 -> AerionColors.Brand
                                f.score >= 50 -> AerionColors.Spo2
                                else -> AerionColors.Stress
                            }
                        )
                        Text(f.detail, color = AerionColors.TextMuted, fontSize = 11.sp)
                    }
                }
            }
            Text(
                text = "Based on sleep, resting HR, training load and check-in. Not a medical score.",
                color = AerionColors.TextSubtle,
                fontSize = 11.sp,
                lineHeight = 15.sp,
                modifier = Modifier.padding(top = 10.dp)
            )
        }
    }
}
