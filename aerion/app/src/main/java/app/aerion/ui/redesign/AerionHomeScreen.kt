package app.aerion.ui.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsBike
import androidx.compose.material.icons.outlined.Bedtime
import androidx.compose.material.icons.outlined.DirectionsWalk
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.ShowChart
import androidx.compose.material3.Icon
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.data.CyclingSession
import app.aerion.data.DailyCheckIn
import app.aerion.data.HealthDashboardState
import app.aerion.data.HealthFormat
import app.aerion.data.RideAnalytics
import app.aerion.data.WatchWorkout
import app.aerion.ui.components.AerionScrollPage
import app.aerion.ui.health.HealthMetric
import app.aerion.ui.theme.AerionColors
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private data class HomeActivityItem(
    val title: String,
    val meta: String,
    val timeMs: Long,
    val isRide: Boolean,
    val source: String,
    val sessionId: Long? = null,
    val belowSec: Int = 0,
    val targetSec: Int = 0,
    val aboveSec: Int = 0
)

@Composable
fun AerionHomeScreen(
    sessions: List<CyclingSession>,
    weeklyGoalMinutes: Int,
    targetLow: Int,
    targetHigh: Int,
    health: HealthDashboardState?,
    watchWorkouts: List<WatchWorkout>,
    isConnected: Boolean,
    watchBatteryPercent: Int?,
    isTablet: Boolean,
    onOpenHealth: () -> Unit,
    onOpenRide: () -> Unit,
    onOpenRideHistory: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHealthMetric: (HealthMetric) -> Unit = { onOpenHealth() },
    onOpenReadiness: () -> Unit = onOpenHealth,
    onOpenRideSession: (Long) -> Unit = { onOpenRideHistory() },
    todayCheckIn: DailyCheckIn? = null,
    coachEnabled: Boolean = false,
    onOpenCoach: () -> Unit = {}
) {
    val now = System.currentTimeMillis()
    val hour = remember { Calendar.getInstance().get(Calendar.HOUR_OF_DAY) }
    val greeting = when (hour) {
        in 5..11 -> "Good morning"
        in 12..17 -> "Good afternoon"
        else -> "Good evening"
    }
    val dateLabel = remember {
        SimpleDateFormat("EEEE, MMM d", Locale.getDefault()).format(Date())
    }
    val todayIso = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }
    val dayKeyFmt = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US) }
    val weekStart = remember { RideAnalytics.startOfWeekMs(now) }
    val readiness = remember(health, sessions, todayCheckIn) {
        computeReadiness(health ?: HealthDashboardState(), sessions, todayCheckIn, now)
    }
    val weeklySessions = remember(sessions, weekStart) { sessions.filter { it.startedAtMs >= weekStart } }
    val weeklyMinutes = weeklySessions.sumOf { it.durationSeconds } / 60
    val weeklyInTarget = weeklySessions.sumOf { it.timeInTargetSeconds } / 60
    val safeGoal = weeklyGoalMinutes.coerceAtLeast(1)
    val latestSession = sessions.maxByOrNull { it.startedAtMs }

    val today = health?.today
    val sleep = health?.lastSleep
    val sleepDuration = HealthFormat.formatMinutes(sleep?.totalMinutes)
    val sleepContext = if (sleep != null) {
        readiness.sleepScore?.let { "Sleep score $it" } ?: "Measured by watch"
    } else {
        "Sync after waking"
    }
    val distanceToday = today?.distanceMeters
    val caloriesToday = today?.totalCalories ?: today?.activeCalories ?: today?.liveCalories
    val restingHr = today?.restingHr
    val baselineHr = remember(health?.recentDays, todayIso) {
        health?.recentDays
            ?.filter { it.dateIso != todayIso }
            ?.sortedByDescending { it.dateIso }
            ?.take(7)
            ?.mapNotNull { it.restingHr }
            ?.takeIf { it.isNotEmpty() }
            ?.average()
            ?.let { Math.round(it).toInt() }
    }
    val steps = today?.steps

    val recent = remember(sessions, watchWorkouts) {
        val rideItems = sessions.take(4).map { s ->
            HomeActivityItem(
                title = "Indoor Cycling",
                meta = "${RideAnalytics.formatDuration(s.durationSeconds)} · Avg HR ${s.avgHr}",
                timeMs = s.startedAtMs,
                isRide = true,
                source = "Aerion",
                sessionId = s.id,
                belowSec = s.timeBelowSeconds,
                targetSec = s.timeInTargetSeconds,
                aboveSec = s.timeAboveSeconds
            )
        }
        val workoutItems = watchWorkouts.take(4).map { w ->
            HomeActivityItem(
                title = w.activityName.ifBlank { "Workout" },
                meta = buildString {
                    val dur = w.activeSeconds ?: ((w.endMs - w.startMs) / 1000L).toInt().coerceAtLeast(0)
                    append(RideAnalytics.formatDuration(dur))
                    w.avgHr?.let { append(" · Avg HR $it") }
                },
                timeMs = w.startMs,
                isRide = w.activityName.contains("cycl", ignoreCase = true),
                source = "From watch"
            )
        }
        (rideItems + workoutItems).sortedByDescending { it.timeMs }.take(3)
    }

    AerionScrollPage(maxWidth = 1080.dp) {
        // Header
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.Top,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = greeting,
                    color = AerionColors.TextPrimary,
                    fontSize = 28.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.5).sp
                )
                Text(
                    text = dateLabel,
                    color = AerionColors.TextMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(top = 3.dp)
                )
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                if (coachEnabled) {
                    AerionPill(
                        text = "Coach",
                        color = AerionColors.Brand,
                        background = AerionColors.Brand.copy(alpha = 0.13f),
                        modifier = Modifier.clickable { onOpenCoach() }
                    )
                }
                if (!isTablet) {
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color(0xFF1F3A34))
                            .clickable { onOpenSettings() },
                        contentAlignment = Alignment.Center
                    ) {
                        Icon(
                            imageVector = Icons.Outlined.Settings,
                            contentDescription = "Profile and settings",
                            tint = AerionColors.Brand,
                            modifier = Modifier.size(20.dp)
                        )
                    }
                }
            }
        }
        Row(verticalAlignment = Alignment.CenterVertically) {
            val syncText = buildString {
                append(if (isConnected) "Synced" else "Watch disconnected")
                if (isConnected && watchBatteryPercent != null) append(" · Watch $watchBatteryPercent%")
            }
            AerionPill(
                text = syncText,
                color = AerionColors.TextPrimary,
                background = AerionColors.SurfaceRaised,
                dotColor = if (isConnected) AerionColors.Brand else AerionColors.TextMuted
            )
        }

        if (isTablet) {
            Row(horizontalArrangement = Arrangement.spacedBy(20.dp)) {
                Column(Modifier.weight(1.42f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    HomeDailySummaryCard(
                        sleepDuration = sleepDuration,
                        sleepContext = sleepContext,
                        restingHr = restingHr,
                        baselineHr = baselineHr,
                        steps = steps,
                        distanceMeters = distanceToday,
                        calories = caloriesToday,
                        onOpenMetric = onOpenHealthMetric
                    )
                    HomeCompactRow(
                        weeklyRides = weeklySessions.size,
                        weeklyMinutes = weeklyMinutes,
                        weeklyInTarget = weeklyInTarget,
                        weeklyGoal = safeGoal,
                        latestSession = latestSession,
                        onOpenRide = onOpenRide,
                        onOpenRideHistory = onOpenRideHistory,
                        onOpenRideSession = onOpenRideSession
                    )
                    AerionSectionHeader(
                        title = "Recent activity",
                        actionLabel = "See all",
                        onAction = onOpenRideHistory
                    )
                    HomeRecentActivity(recent, onOpenRideHistory, onOpenRideSession)
                    if (coachEnabled) {
                        HomeCoachRecap(
                            weeklyRides = weeklySessions.size,
                            weeklyMinutes = weeklyMinutes,
                            weeklyInMinutes = weeklyInTarget,
                            weeklyGoal = safeGoal,
                            restingHr = restingHr,
                            baselineHr = baselineHr,
                            onOpenCoach = onOpenCoach
                        )
                    }
                }
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                    if (coachEnabled) {
                        HomeCoachRecap(
                            weeklyRides = weeklySessions.size,
                            weeklyMinutes = weeklyMinutes,
                            weeklyInMinutes = weeklyInTarget,
                            weeklyGoal = safeGoal,
                            restingHr = restingHr,
                            baselineHr = baselineHr,
                            onOpenCoach = onOpenCoach
                        )
                    }
                    AerionReadinessCard(
                        result = readiness,
                        compact = true,
                        onClick = onOpenReadiness
                    )
                }
            }
        } else {
            Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                HomeDailySummaryCard(
                    sleepDuration = sleepDuration,
                    sleepContext = sleepContext,
                    restingHr = restingHr,
                    baselineHr = baselineHr,
                    steps = steps,
                    distanceMeters = distanceToday,
                    calories = caloriesToday,
                    onOpenMetric = onOpenHealthMetric
                )
                HomeCompactRow(
                    weeklyRides = weeklySessions.size,
                    weeklyMinutes = weeklyMinutes,
                    weeklyInTarget = weeklyInTarget,
                    weeklyGoal = safeGoal,
                    latestSession = latestSession,
                    onOpenRide = onOpenRide,
                    onOpenRideHistory = onOpenRideHistory,
                    onOpenRideSession = onOpenRideSession
                )
                AerionReadinessCard(
                    result = readiness,
                    compact = true,
                    onClick = onOpenReadiness
                )
                AerionSectionHeader(
                    title = "Recent activity",
                    actionLabel = "See all",
                    onAction = onOpenRideHistory
                )
                HomeRecentActivity(recent, onOpenRideHistory, onOpenRideSession)
                if (coachEnabled) {
                    HomeCoachRecap(
                        weeklyRides = weeklySessions.size,
                        weeklyMinutes = weeklyMinutes,
                        weeklyInMinutes = weeklyInTarget,
                        weeklyGoal = safeGoal,
                        restingHr = restingHr,
                        baselineHr = baselineHr,
                        onOpenCoach = onOpenCoach
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeCoachRecap(
    weeklyRides: Int,
    weeklyMinutes: Int,
    weeklyInMinutes: Int,
    weeklyGoal: Int,
    restingHr: Int?,
    baselineHr: Int?,
    onOpenCoach: () -> Unit
) {
    val summary = buildString {
        append("You rode $weeklyRides ${if (weeklyRides == 1) "time" else "times"} for ${formatMinutesTotal(weeklyMinutes)}")
        if (weeklyMinutes < weeklyGoal) append(" — ${weeklyGoal - weeklyMinutes} min from your $weeklyGoal-min goal.") else append(" — weekly goal covered.")
        if (restingHr != null && baselineHr != null) {
            val diff = restingHr - baselineHr
            when {
                diff <= -1 -> append(" Resting HR is ${-diff} bpm below your baseline.")
                diff >= 1 -> append(" Resting HR is $diff bpm above your baseline.")
                else -> append(" Resting HR is at your baseline.")
            }
        }
    }
    AerionCard(
        onClick = onOpenCoach,
        borderColor = AerionColors.Brand.copy(alpha = 0.22f),
        containerColor = AerionColors.Surface
    ) {
        Text("Coach · This week", color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
        Text("On-device · no cloud", color = AerionColors.TextMuted, fontSize = 11.sp)
        Text(summary, color = AerionColors.TextPrimary, fontSize = 13.sp, lineHeight = 19.sp, modifier = Modifier.padding(top = 8.dp))
        Text("Open Coach →", color = AerionColors.Brand, fontSize = 13.sp, fontWeight = FontWeight.SemiBold, modifier = Modifier.padding(top = 8.dp))
    }
}

@Composable
private fun HomeDailySummaryCard(
    sleepDuration: String,
    sleepContext: String,
    restingHr: Int?,
    baselineHr: Int?,
    steps: Int?,
    distanceMeters: Int?,
    calories: Int?,
    onOpenMetric: (HealthMetric) -> Unit
) {
    AerionCard(padding = PaddingValues(horizontal = 4.dp, vertical = 14.dp)) {
        Row(Modifier.fillMaxWidth()) {
            HomeSummaryTile(
                icon = Icons.Outlined.Bedtime,
                tint = AerionColors.Sleep,
                label = "Sleep",
                value = if (sleepDuration == "--") "--" else sleepDuration,
                unit = "",
                context = sleepContext,
                modifier = Modifier.weight(1f).clickable { onOpenMetric(HealthMetric.SLEEP) }
            )
            Box(Modifier.width(1.dp).height(72.dp).background(AerionColors.Border))
            HomeSummaryTile(
                icon = Icons.Outlined.FavoriteBorder,
                tint = AerionColors.Heart,
                label = "Resting HR",
                value = restingHr?.toString() ?: "--",
                unit = if (restingHr != null) "bpm" else "",
                context = when {
                    restingHr == null -> "No reading yet"
                    baselineHr != null -> {
                        val diff = restingHr - baselineHr
                        when {
                            diff <= -1 -> "${-diff} below baseline"
                            diff >= 1 -> "$diff above baseline"
                            else -> "At baseline"
                        }
                    }
                    else -> "Today"
                },
                modifier = Modifier.weight(1f).clickable { onOpenMetric(HealthMetric.HEART_RATE) }
            )
            Box(Modifier.width(1.dp).height(72.dp).background(AerionColors.Border))
            HomeSummaryTile(
                icon = Icons.Outlined.DirectionsWalk,
                tint = AerionColors.Brand,
                label = "Steps",
                value = steps?.let { "%,d".format(it) } ?: "--",
                unit = "",
                context = steps?.let { "${(it * 100 / 8000).coerceAtMost(100)}% of 8,000 goal" } ?: "No activity yet",
                modifier = Modifier.weight(1f).clickable { onOpenMetric(HealthMetric.ACTIVITY) }
            )
        }
        Box(
            Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 10.dp)
                .height(1.dp)
                .background(AerionColors.Border)
        )
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 10.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            DailyFooterStat(
                label = "Distance",
                value = distanceMeters?.takeIf { it > 0 }?.let { HealthFormat.formatDistance(it) } ?: "--",
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onOpenMetric(HealthMetric.ACTIVITY) }
                    .padding(horizontal = 4.dp, vertical = 4.dp)
            )
            DailyFooterStat(
                label = "Calories",
                value = calories?.takeIf { it > 0 }?.let { "%,d kcal".format(it) } ?: "--",
                modifier = Modifier
                    .weight(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .clickable { onOpenMetric(HealthMetric.ACTIVITY) }
                    .padding(horizontal = 4.dp, vertical = 4.dp)
            )
        }
    }
}

@Composable
private fun DailyFooterStat(
    label: String,
    value: String,
    modifier: Modifier = Modifier
) {
    Column(modifier = modifier, verticalArrangement = Arrangement.spacedBy(1.dp)) {
        Text(label, color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
        Text(value, color = AerionColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, style = AerionTabular)
    }
}

@Composable
private fun HomeSummaryTile(
    icon: ImageVector,
    tint: Color,
    label: String,
    value: String,
    unit: String,
    context: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier.padding(horizontal = 10.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        AerionIconChip(icon, tint, size = 28.dp)
        Text(label, color = AerionColors.TextMuted, fontSize = 12.sp, fontWeight = FontWeight.Medium)
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value,
                color = AerionColors.TextPrimary,
                fontSize = 22.sp,
                fontWeight = FontWeight.Bold,
                letterSpacing = (-0.4).sp,
                style = AerionTabular,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis
            )
            if (unit.isNotEmpty()) {
                Text(
                    text = " $unit",
                    color = AerionColors.TextMuted,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(bottom = 3.dp)
                )
            }
        }
        Text(context, color = AerionColors.TextMuted, fontSize = 11.sp, lineHeight = 14.sp, maxLines = 2)
    }
}

@Composable
private fun HomeCompactRow(
    weeklyRides: Int,
    weeklyMinutes: Int,
    weeklyInTarget: Int,
    weeklyGoal: Int,
    latestSession: CyclingSession?,
    onOpenRide: () -> Unit,
    onOpenRideHistory: () -> Unit,
    onOpenRideSession: (Long) -> Unit
) {
    AerionCard(padding = PaddingValues(0.dp)) {
        Row(Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable { onOpenRide() }
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text("Cycling this week", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = "$weeklyRides ${if (weeklyRides == 1) "ride" else "rides"} · ${formatMinutesTotal(weeklyMinutes)}",
                    color = AerionColors.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.2).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text("$weeklyInTarget of $weeklyGoal min in target", color = AerionColors.TextMuted, fontSize = 11.sp)
                AerionProgressBar(
                    fraction = weeklyMinutes.toFloat() / weeklyGoal.coerceAtLeast(1).toFloat(),
                    modifier = Modifier.padding(top = 5.dp)
                )
                latestSession?.let {
                    Text(
                        text = "Latest · ${RideAnalytics.formatDuration(it.durationSeconds)}",
                        color = AerionColors.TextSubtle,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 3.dp)
                    )
                }
            }
            Box(Modifier.width(1.dp).height(108.dp).background(AerionColors.Border))
            Column(
                modifier = Modifier
                    .weight(1f)
                    .clickable {
                        latestSession?.let { onOpenRideSession(it.id) } ?: onOpenRideHistory()
                    }
                    .padding(horizontal = 16.dp, vertical = 16.dp),
                verticalArrangement = Arrangement.spacedBy(3.dp)
            ) {
                Text("Last workout", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold)
                Text(
                    text = latestSession?.let { "Indoor Cycling" } ?: "No rides yet",
                    color = AerionColors.TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = (-0.2).sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = latestSession?.let { "${RideAnalytics.formatDuration(it.durationSeconds)} · Aerion" } ?: "Start one from Ride",
                    color = AerionColors.TextMuted,
                    fontSize = 11.sp
                )
                latestSession?.let {
                    Text(
                        text = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(it.startedAtMs)) +
                            " · Avg HR ${it.avgHr}",
                        color = AerionColors.TextSubtle,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier.padding(top = 5.dp)
                    )
                }
            }
        }
    }
}

@Composable
private fun HomeRecentActivity(
    items: List<HomeActivityItem>,
    onOpen: () -> Unit,
    onOpenSession: (Long) -> Unit
) {
    if (items.isEmpty()) {
        AerionCard(onClick = onOpen) {
            Text("No rides yet", color = AerionColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
            Text(
                text = "Start a ride from the Ride tab to record one.",
                color = AerionColors.TextMuted,
                fontSize = 13.sp,
                modifier = Modifier.padding(top = 4.dp)
            )
        }
        return
    }
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        items.forEach { item ->
            AerionCard(
                onClick = {
                    item.sessionId?.let { onOpenSession(it) } ?: onOpen()
                },
                padding = PaddingValues(12.dp),
                containerColor = AerionColors.Surface
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(12.dp))
                            .background(AerionColors.SurfaceRaised),
                        contentAlignment = Alignment.Center
                    ) {
                        AerionIconChip(
                            icon = if (item.isRide) Icons.AutoMirrored.Outlined.DirectionsBike else Icons.Outlined.DirectionsWalk,
                            tint = if (item.isRide) AerionColors.Brand else AerionColors.Spo2
                        )
                    }
                    Spacer(Modifier.width(12.dp))
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = item.title,
                                color = AerionColors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            AerionPill(text = item.source, color = AerionColors.TextMuted, background = AerionColors.SurfaceRaised)
                        }
                        Text(
                            text = SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(item.timeMs)) + " · " + item.meta,
                            color = AerionColors.TextMuted,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        if (item.isRide && (item.belowSec + item.targetSec + item.aboveSec) > 0) {
                            AerionZoneBar(
                                below = item.belowSec,
                                target = item.targetSec,
                                above = item.aboveSec,
                                modifier = Modifier.padding(top = 3.dp)
                            )
                        }
                    }
                }
            }
        }
    }
}

private fun formatMinutesTotal(minutes: Int): String {
    val h = minutes / 60
    val m = minutes % 60
    return if (h > 0) "${h}h ${m.toString().padStart(2, '0')}m" else "${m}m"
}
