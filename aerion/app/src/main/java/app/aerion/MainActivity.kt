package app.aerion

import android.Manifest
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsBike
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Person
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.lifecycleScope
import app.aerion.ble.WatchConnectionState
import app.aerion.ble.XiaomiBleClient
import app.aerion.data.ActiveRideSnapshot
import app.aerion.data.ActiveRideStore
import app.aerion.data.AerionBackup
import app.aerion.data.AerionDatabase
import app.aerion.data.BikeTelemetryEstimator
import app.aerion.data.CyclingSession
import app.aerion.data.FitCodec
import app.aerion.data.GpxParser
import app.aerion.data.HealthCoach
import app.aerion.data.HealthConnectSync
import app.aerion.data.HealthDashboardState
import app.aerion.data.HealthInsights
import app.aerion.data.HealthSample
import app.aerion.data.HrSample
import app.aerion.data.JourneyLibrary
import app.aerion.data.ParsedHealthFile
import app.aerion.data.ParsedWorkoutFile
import app.aerion.data.RideAnalytics
import app.aerion.data.SavedJourney
import app.aerion.data.VirtualJourney
import app.aerion.data.WatchWorkout
import app.aerion.data.ZoneAlertController
import app.aerion.ui.health.HealthScreen
import app.aerion.ui.history.HistoryScreen
import app.aerion.ui.ride.FullScreenJourneyRide
import app.aerion.ui.ride.RideScreen
import app.aerion.ui.ride.RideUiState
import app.aerion.ui.health.HealthMetric
import app.aerion.ui.redesign.AerionCoachSheet
import app.aerion.ui.redesign.AerionHealthScreen
import app.aerion.ui.redesign.AerionHistoryScreen
import app.aerion.ui.redesign.HealthDetailRequest
import app.aerion.ui.redesign.AerionHomeScreen
import app.aerion.ui.redesign.AerionRideExperience
import app.aerion.ui.redesign.AerionSecondaryTopBar
import app.aerion.ui.redesign.AerionSettingsScreen
import app.aerion.ui.redesign.AerionTrendsScreen
import app.aerion.ui.settings.AerionSettings
import app.aerion.ui.settings.SettingsScreen
import app.aerion.ui.theme.AerionColors
import app.aerion.ui.theme.AerionTheme
import app.aerion.ui.trends.TrendsScreen
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

private enum class AerionTab(val label: String, val icon: ImageVector) {
    HOME("Home", Icons.Outlined.Home),
    HEALTH("Health", Icons.Outlined.FavoriteBorder),
    RIDE("Ride", Icons.AutoMirrored.Outlined.DirectionsBike),
    TRENDS("Trends", Icons.AutoMirrored.Outlined.ShowChart),
    HISTORY("Rides", Icons.Outlined.History),
    SETTINGS("Settings", Icons.Outlined.Settings);

    companion object {
        val primaryTabs: List<AerionTab> = listOf(HOME, HEALTH, RIDE, TRENDS)
    }
}

@Composable
private fun AerionNavRail(
    activeTab: AerionTab,
    onSelect: (AerionTab) -> Unit,
    onOpenProfile: () -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .width(84.dp)
            .background(Color(0xFF0C131A))
            .padding(vertical = 16.dp),
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Spacer(Modifier.height(4.dp))
        AerionTab.primaryTabs.forEach { tab ->
            AerionRailItem(
                icon = tab.icon,
                label = tab.label,
                selected = activeTab == tab,
                onClick = { onSelect(tab) }
            )
            Spacer(Modifier.height(6.dp))
        }
        Spacer(Modifier.weight(1f))
        AerionRailItem(
            icon = Icons.Outlined.Person,
            label = "Profile",
            selected = activeTab == AerionTab.SETTINGS,
            onClick = onOpenProfile
        )
    }
}

@Composable
private fun AerionRailItem(
    icon: ImageVector,
    label: String,
    selected: Boolean,
    onClick: () -> Unit
) {
    val shape = RoundedCornerShape(14.dp)
    Column(
        modifier = Modifier
            .width(66.dp)
            .clip(shape)
            .background(if (selected) AerionColors.Brand.copy(alpha = 0.13f) else Color.Transparent)
            .clickable { onClick() }
            .padding(vertical = 9.dp),
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = androidx.compose.foundation.layout.Arrangement.spacedBy(4.dp)
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = if (selected) AerionColors.Brand else AerionColors.TextMuted,
            modifier = Modifier.size(23.dp)
        )
        Text(
            text = label,
            color = if (selected) AerionColors.Brand else AerionColors.TextMuted,
            fontSize = 11.sp,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1
        )
    }
}

class MainActivity : ComponentActivity() {

    private lateinit var bleClient: XiaomiBleClient
    private lateinit var db: AerionDatabase
    private lateinit var alertController: ZoneAlertController
    private lateinit var journeyLibrary: JourneyLibrary
    private lateinit var activeRideStore: ActiveRideStore
    private val prefs by lazy { getSharedPreferences("aerion_prefs", Context.MODE_PRIVATE) }

    private var onGpxLoaded: ((SavedJourney) -> Unit)? = null
    private var onHealthDataChanged: ((String?) -> Unit)? = null
    private var permissionDeniedHandler: (() -> Unit)? = null
    private var permissionGrantedHandler: (() -> Unit)? = null

    private val gpxPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri ?: return@registerForActivityResult
        try {
            val xml = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return@registerForActivityResult
            val saved = journeyLibrary.importGpx(xml)
            if (saved != null) {
                onGpxLoaded?.invoke(saved)
                Toast.makeText(this, "Added ${saved.journey.name} (%.1f km)".format(saved.journey.totalKm), Toast.LENGTH_SHORT).show()
            } else {
                Toast.makeText(this, "Could not parse GPX file", Toast.LENGTH_SHORT).show()
            }
        } catch (e: Exception) {
            Toast.makeText(this, "GPX import failed: ${e.message}", Toast.LENGTH_SHORT).show()
        }
    }

    private var onRestoreFinished: (() -> Unit)? = null

    private val backupPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri ?: return@registerForActivityResult
        Thread {
            try {
                val text = contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() } ?: return@Thread
                val summary = AerionBackup.import(db, text)
                runOnUiThread {
                    onRestoreFinished?.invoke()
                    Toast.makeText(this, summary, Toast.LENGTH_LONG).show()
                }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this, "Restore failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private val fitPickerLauncher = registerForActivityResult(
        ActivityResultContracts.OpenDocument()
    ) { uri ->
        uri ?: return@registerForActivityResult
        Thread {
            try {
                val bytes = contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: return@Thread
                val session = FitCodec.importSession(
                    bytes = bytes,
                    targetLow = prefs.getInt(KEY_TARGET_LOW, 120),
                    targetHigh = prefs.getInt(KEY_TARGET_HIGH, 140)
                )
                if (session != null) {
                    db.saveSession(session)
                    runOnUiThread {
                        onRestoreFinished?.invoke()
                        Toast.makeText(this, "Imported FIT ride (${session.durationSeconds / 60} min)", Toast.LENGTH_LONG).show()
                    }
                } else {
                    runOnUiThread { Toast.makeText(this, "Could not parse FIT file", Toast.LENGTH_LONG).show() }
                }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this, "FIT import failed: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private val healthConnectPermissionLauncher = registerForActivityResult(
        HealthConnectSync.permissionRequestContract()
    ) { granted ->
        if (granted.containsAll(HealthConnectSync.PERMISSIONS)) {
            syncHealthConnectNow()
        } else {
            Toast.makeText(this, "Health Connect permissions not granted", Toast.LENGTH_LONG).show()
        }
    }

    private fun requestHealthConnectSync() {
        HealthConnectSync.availabilityMessage(this)?.let {
            Toast.makeText(this, it, Toast.LENGTH_LONG).show()
            return
        }
        healthConnectPermissionLauncher.launch(HealthConnectSync.PERMISSIONS)
    }

    private fun syncHealthConnectNow() {
        lifecycleScope.launch {
            val message = withContext(Dispatchers.IO) {
                runCatching { HealthConnectSync.sync(this@MainActivity, db) }
                    .getOrElse { "Health Connect sync failed: ${it.message}" }
            }
            Toast.makeText(this@MainActivity, message, Toast.LENGTH_LONG).show()
        }
    }

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) {
            permissionDeniedHandler = null
            val action = permissionGrantedHandler
            permissionGrantedHandler = null
            if (action != null) action() else connectSavedWatch()
        } else {
            permissionGrantedHandler = null
            val aborted = permissionDeniedHandler
            permissionDeniedHandler = null
            aborted?.invoke()
            Toast.makeText(
                this,
                "Bluetooth permission is required to read heart rate",
                Toast.LENGTH_LONG
            ).show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()

        bleClient = XiaomiBleClient(this)
        db = AerionDatabase(this)
        runCatching { db.backfillLegacyZoneTimes() }
        // Re-parse retained raw workout summaries so workouts stored by older builds
        // (e.g. the corrupt Redmi Watch 2 Lite v4 walking values from #7422) are fixed.
        runCatching {
            val plan = app.aerion.data.WatchWorkoutRepair.planSummaryRepair(
                java.io.File(filesDir, "watch_raw"),
                db.getWatchWorkouts(10000)
            )
            plan.deletes.forEach { db.deleteWatchWorkout(it) }
            plan.upserts.forEach { db.upsertWatchWorkout(it) }
        }
        alertController = ZoneAlertController(this)
        journeyLibrary = JourneyLibrary(this)
        activeRideStore = ActiveRideStore(this)
        bleClient.activityFileListener = { parsed ->
            val changedDate = runCatching { applyParsedHealthFile(parsed) }.getOrNull()
            runOnUiThread { onHealthDataChanged?.invoke(changedDate) }
        }
        bleClient.workoutFileListener = { parsed, rawPath ->
            runCatching { applyParsedWorkoutFile(parsed, rawPath) }
            runOnUiThread { onHealthDataChanged?.invoke(null) }
        }

        setContent {
            AerionTheme {
                val connState by bleClient.connectionState.collectAsState()
                val isLiveStreaming by bleClient.isRealtimeStreaming.collectAsState()
                val statusMessage by bleClient.statusMessage.collectAsState()
                val liveStats by bleClient.liveStats.collectAsState()
                val healthSyncState by bleClient.healthSyncState.collectAsState()
                val scanResults by bleClient.scanResults.collectAsState()
                val isScanningWatch by bleClient.isScanning.collectAsState()
                val watchBatteryPercent by bleClient.watchBatteryPercent.collectAsState()
                val watchCharging by bleClient.watchCharging.collectAsState()
                val watchWorn by bleClient.watchWorn.collectAsState()
                val watchSleeping by bleClient.watchSleeping.collectAsState()
                val watchSpo2AllDayCapable by bleClient.watchSpo2AllDayCapable.collectAsState()
                val watchSpo2Mode by bleClient.watchSpo2Mode.collectAsState()

                var activeTab by remember { mutableStateOf(AerionTab.HOME) }
                var secondaryReturnTab by remember { mutableStateOf(AerionTab.HOME) }
                // Cadence RPM is reserved for the incoming cadence sensor; null keeps
                // telemetry on the manual-resistance estimate until the sensor is paired.
                var cadenceRpm by remember { mutableStateOf<Int?>(null) }
                val isTablet = LocalConfiguration.current.screenWidthDp >= 600
                var rideMapMode by remember { mutableStateOf(false) }
                var liveStreamWanted by remember { mutableStateOf(true) }
                var settings by remember { mutableStateOf(loadSettings()) }
                var coachEnabled by remember { mutableStateOf(prefs.getBoolean("coach_enabled", false)) }
                var coachSheetOpen by remember { mutableStateOf(false) }
                var healthDetailRequest by remember { mutableStateOf<HealthDetailRequest?>(null) }
                var focusReadinessRequest by remember { mutableStateOf(false) }
                var historyRequestSessionId by remember { mutableStateOf<Long?>(null) }
                var sessions by remember { mutableStateOf(db.getAllSessions()) }
                var healthVersion by remember { mutableIntStateOf(0) }
                var lastLiveStatsSaveMs by remember { mutableLongStateOf(0L) }
                val todayIso = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }
                var todayCheckIn by remember { mutableStateOf(db.getCheckIn(todayIso)) }
                onHealthDataChanged = { healthVersion++ }
                val healthState = remember(healthVersion, todayIso) {
                    runCatching { loadHealthDashboard(todayIso) }
                        .getOrElse { HealthDashboardState() }
                }
                val watchWorkouts = remember(healthVersion, todayIso) {
                    runCatching { db.getWatchWorkouts() }.getOrElse { emptyList() }
                }
                val coachInsights = remember(healthState, sessions) {
                    runCatching {
                        HealthCoach.build(
                            nowMs = System.currentTimeMillis(),
                            days = healthState.recentDays,
                            sleeps = HealthInsights.dailySleepSummaries(healthState.recentSleep),
                            rides = sessions
                        ).insights
                    }.getOrElse { emptyList() }
                }
                onRestoreFinished = {
                    sessions = db.getAllSessions()
                    todayCheckIn = db.getCheckIn(todayIso)
                    healthVersion++
                }

                // Live Ride session state
                var isRunning by remember { mutableStateOf(false) }
                var sessionStartedAtMs by remember { mutableLongStateOf(0L) }
                var sessionStartJourneyKm by remember { mutableDoubleStateOf(0.0) }
                var sessionTargetLow by remember { mutableIntStateOf(120) }
                var sessionTargetHigh by remember { mutableIntStateOf(140) }
                var elapsedSeconds by remember { mutableIntStateOf(0) }
                var timeBelowSeconds by remember { mutableIntStateOf(0) }
                var timeInTargetSeconds by remember { mutableIntStateOf(0) }
                var timeAboveSeconds by remember { mutableIntStateOf(0) }
                val liveSamples = remember { mutableStateListOf<HrSample>() }
                val previewHrHistory = remember { mutableStateListOf<Int>() }
                val lapIndices = remember { mutableStateListOf<Int>() }
                var watchBuzzEnabled by remember { mutableStateOf(false) }
                var lastWatchBuzzMs by remember { mutableLongStateOf(0L) }
                var allRoutes by remember { mutableStateOf(journeyLibrary.loadAll()) }
                var activeRouteId by remember { mutableStateOf(journeyLibrary.getActiveRouteId()) }
                val activeSaved = allRoutes.find { it.id == activeRouteId } ?: allRoutes.first()
                var baseJourney by remember(activeSaved.id) { mutableStateOf(activeSaved.journey) }
                var journeyCompletedKm by remember(activeSaved.id) { mutableDoubleStateOf(activeSaved.journey.completedKm) }
                var resistanceLevel by remember { mutableIntStateOf(prefs.getInt(KEY_RESISTANCE_LV, 3)) }
                var navBarPeeked by remember { mutableStateOf(false) }
                var startWhenConnected by remember { mutableStateOf(false) }
                var resumeWhenConnected by remember { mutableStateOf(false) }
                var clockTickMs by remember { mutableLongStateOf(System.currentTimeMillis()) }
                var sessionRunningSinceMs by remember { mutableLongStateOf(0L) }
                var sessionAccumulatedMs by remember { mutableLongStateOf(0L) }
                var runSegmentId by remember { mutableIntStateOf(0) }
                var reconnectAttempts by remember { mutableIntStateOf(0) }
                var suppressAutoReconnect by remember { mutableStateOf(false) }
                var pendingRestore by remember { mutableStateOf(activeRideStore.load()) }

                onGpxLoaded = { imported ->
                    val sessionOpen = sessionStartedAtMs > 0L
                    if (!sessionOpen) {
                        journeyLibrary.setProgressKm(activeRouteId, journeyCompletedKm)
                    }
                    allRoutes = journeyLibrary.loadAll()
                    if (sessionOpen) {
                        Toast.makeText(
                            this@MainActivity,
                            "Route added — finish the current ride to switch to it",
                            Toast.LENGTH_LONG
                        ).show()
                    } else {
                        activeRouteId = imported.id
                        journeyLibrary.setActiveRouteId(imported.id)
                        baseJourney = imported.journey
                        journeyCompletedKm = 0.0
                    }
                }
                val estimatedSpeedKmh = BikeTelemetryEstimator.estimateSpeedKmh(resistanceLevel, cadenceRpm = cadenceRpm)
                val estimatedWatts = BikeTelemetryEstimator.estimateWatts(resistanceLevel, cadenceRpm = cadenceRpm)
                val estimatedKcal = BikeTelemetryEstimator.estimateKcal(estimatedWatts, elapsedSeconds)

                // 60s HR Recovery tracking after finish (persisted into aerion.db when complete!)
                var hrrCountdown by remember { mutableStateOf<Int?>(null) }
                var hrrStartBpm by remember { mutableIntStateOf(0) }
                var hrrDropBpm by remember { mutableIntStateOf(0) }
                var lastSavedSessionId by remember { mutableLongStateOf(-1L) }

                // clockTickMs can lag a fresh packet by a few ms; only cap the upper age so
                // the label doesn't flicker between "no HR signal" and "waiting" each tick.
                val freshStats = liveStats?.takeIf { clockTickMs - it.timestampMs <= 5_000L }
                val currentHr = freshStats?.takeIf { isLiveStreaming }?.heartRate?.takeIf { it > 0 }
                val hrSignalMissing = connState == WatchConnectionState.CONNECTED &&
                    isLiveStreaming &&
                    freshStats != null &&
                    freshStats.heartRate <= 0
                val sessionActive = sessionStartedAtMs > 0L
                val openSecondary: (AerionTab) -> Unit = { target ->
                    if (activeTab != AerionTab.HISTORY && activeTab != AerionTab.SETTINGS) {
                        secondaryReturnTab = activeTab
                    }
                    activeTab = target
                }
                val isSecondaryTab = activeTab == AerionTab.HISTORY || activeTab == AerionTab.SETTINGS
                val showNavBar = !isSecondaryTab && !(activeTab == AerionTab.RIDE && sessionActive)
                BackHandler(enabled = isSecondaryTab) { activeTab = secondaryReturnTab }
                // A ride keeps the target range it started with, even if settings are
                // edited from another tab mid-session.
                val effectiveTargetLow = if (sessionActive) sessionTargetLow else settings.targetLow
                val effectiveTargetHigh = if (sessionActive) sessionTargetHigh else settings.targetHigh
                val sessionBpms = if (sessionActive) liveSamples.map { it.bpm } else emptyList()
                val chartBpms = if (sessionActive) sessionBpms else previewHrHistory.toList()
                val smoothedHr = when {
                    hrSignalMissing -> null
                    sessionActive -> RideAnalytics.smoothedBpm(sessionBpms, window = 5) ?: currentHr
                    currentHr == null -> null
                    else -> RideAnalytics.smoothedBpm(previewHrHistory, window = 5) ?: currentHr
                }

                // Latest values for long-lived coroutines (LaunchedEffect closures would otherwise freeze).
                val latestHr by rememberUpdatedState(currentHr)
                val latestSpeedKmh by rememberUpdatedState(estimatedSpeedKmh)
                val latestJourney by rememberUpdatedState(baseJourney)
                val latestRouteId by rememberUpdatedState(activeRouteId)

                val advanceSessionTo: (Int, Int?, Double, Double) -> Unit = { newElapsed, hr, speedKmh, totalKm ->
                    val delta = newElapsed - elapsedSeconds
                    if (delta > 0) {
                        elapsedSeconds = newElapsed
                        if (speedKmh.isFinite() && speedKmh > 0.0 && totalKm > 0.0) {
                            journeyCompletedKm = (journeyCompletedKm + speedKmh * delta / 3600.0)
                                .coerceIn(0.0, totalKm)
                        }
                        if (hr != null) {
                            when {
                                hr < effectiveTargetLow -> timeBelowSeconds += delta
                                hr <= effectiveTargetHigh -> timeInTargetSeconds += delta
                                else -> timeAboveSeconds += delta
                            }
                        }
                    }
                }

                val makeRideSnapshot: (Long, Int) -> ActiveRideSnapshot = { accumulatedMs, elapsed ->
                    ActiveRideSnapshot(
                        startedAtMs = sessionStartedAtMs,
                        accumulatedMs = accumulatedMs,
                        elapsedSeconds = elapsed,
                        timeBelowSeconds = timeBelowSeconds,
                        timeInTargetSeconds = timeInTargetSeconds,
                        timeAboveSeconds = timeAboveSeconds,
                        targetLow = sessionTargetLow,
                        targetHigh = sessionTargetHigh,
                        resistanceLevel = resistanceLevel,
                        routeId = activeRouteId,
                        completedKm = journeyCompletedKm,
                        startJourneyKm = sessionStartJourneyKm,
                        samples = liveSamples.toList()
                    )
                }

                val persistCompletedHrr: () -> Unit = {
                    if (hrrCountdown == 0 && lastSavedSessionId > 0L) {
                        db.updateSessionHrr(lastSavedSessionId, hrrDropBpm)
                        sessions = db.getAllSessions()
                    }
                    lastSavedSessionId = -1L
                }

                val startNewSession: () -> Unit = {
                    if (hrrCountdown != null) {
                        persistCompletedHrr()
                        hrrCountdown = null
                    }
                    val now = System.currentTimeMillis()
                    startWhenConnected = false
                    resumeWhenConnected = false
                    suppressAutoReconnect = false
                    reconnectAttempts = 0
                    liveStreamWanted = true
                    sessionStartedAtMs = now
                    sessionRunningSinceMs = now
                    sessionAccumulatedMs = 0L
                    runSegmentId++
                    sessionStartJourneyKm = journeyCompletedKm
                    sessionTargetLow = settings.targetLow
                    sessionTargetHigh = settings.targetHigh
                    elapsedSeconds = 0
                    timeBelowSeconds = 0
                    timeInTargetSeconds = 0
                    timeAboveSeconds = 0
                    liveSamples.clear()
                    lapIndices.clear()
                    hrrStartBpm = 0
                    hrrDropBpm = 0
                    lastWatchBuzzMs = 0L
                    alertController.reset()
                    activeRideStore.clear()
                    isRunning = true
                }

                val restoreRideSnapshot: (ActiveRideSnapshot) -> Unit = { snap ->
                    val hasRoute = snap.routeId.isNotBlank() && allRoutes.any { it.id == snap.routeId }
                    val targetRouteId = if (hasRoute) snap.routeId else activeRouteId
                    journeyLibrary.setProgressKm(targetRouteId, snap.completedKm)
                    val freshRoutes = journeyLibrary.loadAll()
                    allRoutes = freshRoutes
                    if (hasRoute) {
                        activeRouteId = snap.routeId
                        journeyLibrary.setActiveRouteId(snap.routeId)
                    }
                    freshRoutes.find { it.id == targetRouteId }?.let { saved ->
                        val maxKm = saved.journey.totalKm
                        journeyCompletedKm = snap.completedKm.coerceIn(0.0, maxKm)
                    }
                    sessionStartedAtMs = snap.startedAtMs
                    sessionAccumulatedMs = snap.accumulatedMs.coerceAtLeast(snap.elapsedSeconds * 1000L)
                    sessionRunningSinceMs = 0L
                    elapsedSeconds = snap.elapsedSeconds
                    timeBelowSeconds = snap.timeBelowSeconds
                    timeInTargetSeconds = snap.timeInTargetSeconds
                    timeAboveSeconds = snap.timeAboveSeconds
                    sessionTargetLow = snap.targetLow
                    sessionTargetHigh = snap.targetHigh
                    sessionStartJourneyKm = snap.startJourneyKm
                    liveSamples.clear()
                    liveSamples.addAll(snap.samples)
                    lapIndices.clear()
                    resistanceLevel = snap.resistanceLevel.coerceIn(1, 8)
                    prefs.edit().putInt(KEY_RESISTANCE_LV, resistanceLevel).apply()
                    hrrCountdown = null
                    hrrStartBpm = 0
                    hrrDropBpm = 0
                    lastSavedSessionId = -1L
                    startWhenConnected = false
                    resumeWhenConnected = false
                    suppressAutoReconnect = false
                    reconnectAttempts = 0
                    liveStreamWanted = true
                    alertController.reset()
                    isRunning = false
                }

                val discardRideSnapshot: (ActiveRideSnapshot) -> Unit = { snap ->
                    val targetRouteId = if (snap.routeId.isNotBlank() && allRoutes.any { it.id == snap.routeId }) {
                        snap.routeId
                    } else {
                        activeRouteId
                    }
                    journeyLibrary.setProgressKm(targetRouteId, snap.startJourneyKm)
                    val freshRoutes = journeyLibrary.loadAll()
                    allRoutes = freshRoutes
                    if (targetRouteId == activeRouteId) {
                        val maxKm = freshRoutes.find { it.id == activeRouteId }?.journey?.totalKm ?: baseJourney.totalKm
                        journeyCompletedKm = snap.startJourneyKm.coerceIn(0.0, maxKm)
                    }
                    activeRideStore.clear()
                }

                // Auto-connect once on app open if an auth key is already saved.
                LaunchedEffect(Unit) {
                    if (settings.authKey.isBlank()) return@LaunchedEffect
                    val state = bleClient.connectionState.value
                    if (state == WatchConnectionState.CONNECTED ||
                        state == WatchConnectionState.CONNECTING ||
                        state == WatchConnectionState.AUTHENTICATING
                    ) {
                        return@LaunchedEffect
                    }
                    requestBlePermissionsAndConnect()
                }

                // A ride requested while the watch was still connecting starts automatically.
                LaunchedEffect(connState) {
                    when (connState) {
                        WatchConnectionState.CONNECTED -> when {
                            startWhenConnected -> startNewSession()
                            resumeWhenConnected -> {
                                resumeWhenConnected = false
                                liveStreamWanted = true
                                sessionRunningSinceMs = System.currentTimeMillis()
                                runSegmentId++
                                isRunning = true
                            }
                            else -> Unit
                        }
                        WatchConnectionState.ERROR -> {
                            if (startWhenConnected || resumeWhenConnected) {
                                Toast.makeText(
                                    this@MainActivity,
                                    "Could not connect to the watch",
                                    Toast.LENGTH_SHORT
                                ).show()
                            }
                            startWhenConnected = false
                            resumeWhenConnected = false
                        }
                        else -> Unit
                    }
                }

                // Pull daily activity / sleep / manual health history shortly after connect.
                LaunchedEffect(connState) {
                    if (connState == WatchConnectionState.CONNECTED) {
                        delay(1500L)
                        bleClient.syncHealthData()
                    }
                }

                // Persist the extra realtime fields (calories / standing hours) at a
                // low rate so they survive app restarts without hammering SQLite.
                LaunchedEffect(liveStats?.timestampMs, connState) {
                    val stats = liveStats ?: return@LaunchedEffect
                    if (connState != WatchConnectionState.CONNECTED) return@LaunchedEffect
                    val nowMs = System.currentTimeMillis()
                    if (nowMs - lastLiveStatsSaveMs < 30_000L) return@LaunchedEffect
                    val calories = stats.calories.takeIf { it > 0 }
                    val standing = stats.standingHours.takeIf { it > 0 }
                    if (calories == null && standing == null) return@LaunchedEffect
                    lastLiveStatsSaveMs = nowMs
                    runCatching {
                        db.updateLiveWatchStats(todayIso, stats.timestampMs, calories, standing)
                    }
                    healthVersion++
                }

                // Auto-reconnect with a small retry budget after drops/timeouts
                // (including transient startup failures like GATT status 62).
                LaunchedEffect(connState, isRunning, sessionActive, suppressAutoReconnect) {
                    if (connState == WatchConnectionState.CONNECTED) {
                        reconnectAttempts = 0
                        return@LaunchedEffect
                    }
                    if (connState == WatchConnectionState.DISCONNECTED || connState == WatchConnectionState.ERROR) {
                        if (!suppressAutoReconnect &&
                            settings.authKey.isNotBlank() &&
                            reconnectAttempts < 3
                        ) {
                            reconnectAttempts++
                            delay(2500L)
                            val current = bleClient.connectionState.value
                            if (current == WatchConnectionState.DISCONNECTED || current == WatchConnectionState.ERROR) {
                                if (isRunning && sessionActive) {
                                    Toast.makeText(
                                        this@MainActivity,
                                        "Watch disconnected — reconnecting…",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                requestBlePermissionsAndConnect()
                            }
                        }
                    }
                }

                // Auto-start 1s live HR on Ride tab (or active ride / HR recovery); stop elsewhere to save watch battery.
                val hrrActive = hrrCountdown != null

                LaunchedEffect(connState, activeTab, isRunning, liveStreamWanted, hrrActive) {
                    if (connState != WatchConnectionState.CONNECTED) return@LaunchedEffect
                    val shouldStream = hrrActive ||
                        (liveStreamWanted && (activeTab == AerionTab.RIDE || isRunning))
                    if (shouldStream) {
                        bleClient.startRealtimeStats()
                    } else {
                        bleClient.stopRealtimeStats()
                    }
                }

                // Keep a rolling live preview trace, record session samples, and track HR recovery.
                LaunchedEffect(liveStats?.timestampMs) {
                    val stats = liveStats ?: return@LaunchedEffect
                    if (stats.heartRate <= 0) return@LaunchedEffect

                    previewHrHistory.add(stats.heartRate)
                    if (previewHrHistory.size > 28800) previewHrHistory.removeAt(0)

                    val countdown = hrrCountdown
                    if (countdown != null && countdown > 0 && hrrStartBpm > 0) {
                        hrrDropBpm = (hrrStartBpm - stats.heartRate).coerceAtLeast(0)
                    }

                    if (isRunning) {
                        liveSamples.add(HrSample(stats.timestampMs, stats.heartRate, stats.steps))
                        alertController.onHeartRate(
                            bpm = stats.heartRate,
                            targetLow = effectiveTargetLow,
                            targetHigh = effectiveTargetHigh,
                            soundEnabled = settings.soundAlerts,
                            hapticEnabled = settings.hapticAlerts
                        )
                        if (watchBuzzEnabled && connState == WatchConnectionState.CONNECTED) {
                            val now = System.currentTimeMillis()
                            val outOfZone = stats.heartRate < effectiveTargetLow || stats.heartRate > effectiveTargetHigh
                            if (outOfZone && now - lastWatchBuzzMs >= 30_000L) {
                                lastWatchBuzzMs = now
                                if (stats.heartRate > effectiveTargetHigh) {
                                    bleClient.sendWatchNotification("Above Target", "${stats.heartRate} BPM — Ease off")
                                } else {
                                    bleClient.sendWatchNotification("Below Target", "${stats.heartRate} BPM — Pick it up")
                                }
                            }
                        }
                    }
                }

                // Wall-clock session timer. The effect captures the current running
                // segment once and exits immediately if the session was paused/finished,
                // so a pending tick can never read reset state (0 timestamps) and
                // corrupt elapsed time / kcal.
                LaunchedEffect(isRunning, runSegmentId) {
                    if (!isRunning) return@LaunchedEffect
                    val effectSegment = runSegmentId
                    val segmentStartMs = sessionRunningSinceMs.takeIf { it > 0L } ?: System.currentTimeMillis()
                    val accumulatedAtStartMs = sessionAccumulatedMs
                    var lastProgressBucket = elapsedSeconds / 10
                    var lastSnapshotBucket = elapsedSeconds / 5
                    while (true) {
                        delay(200L)
                        if (!isRunning || runSegmentId != effectSegment || sessionStartedAtMs <= 0L) break
                        val now = System.currentTimeMillis()
                        val totalMs = accumulatedAtStartMs + (now - segmentStartMs).coerceAtLeast(0L)
                        val newElapsed = (totalMs / 1000L).toInt()
                        if (newElapsed > elapsedSeconds) {
                            val speedKmh = latestSpeedKmh.takeIf { it.isFinite() && it > 0.0 } ?: 0.0
                            advanceSessionTo(newElapsed, latestHr, speedKmh, latestJourney.totalKm)

                            val progressBucket = newElapsed / 10
                            if (progressBucket > lastProgressBucket) {
                                lastProgressBucket = progressBucket
                                journeyLibrary.setProgressKm(latestRouteId, journeyCompletedKm)
                            }

                            val snapshotBucket = newElapsed / 5
                            if (snapshotBucket > lastSnapshotBucket && sessionStartedAtMs > 0L) {
                                lastSnapshotBucket = snapshotBucket
                                runCatching {
                                    activeRideStore.save(makeRideSnapshot(totalMs, newElapsed))
                                }
                            }
                        }
                    }
                }

                // 60s HR Recovery countdown after finish; persisted into aerion.db when complete.
                LaunchedEffect(hrrCountdown) {
                    val count = hrrCountdown ?: return@LaunchedEffect
                    if (count > 0) {
                        delay(1000L)
                        hrrCountdown = count - 1
                    } else if (lastSavedSessionId > 0L) {
                        db.updateSessionHrr(lastSavedSessionId, hrrDropBpm)
                        sessions = db.getAllSessions()
                        lastSavedSessionId = -1L
                        Toast.makeText(
                            this@MainActivity,
                            "HRR 60s saved: −$hrrDropBpm bpm",
                            Toast.LENGTH_SHORT
                        ).show()
                    }
                }

                // One global 1s clock keeps relative ages/freshness labels honest even
                // when the watch stops sending packets or live streaming is turned off.
                LaunchedEffect(Unit) {
                    while (true) {
                        delay(1000L)
                        clockTickMs = System.currentTimeMillis()
                    }
                }

                Scaffold(
                    containerColor = AerionColors.Background,
                    bottomBar = {
                        if (!isTablet && showNavBar) {
                            NavigationBar(containerColor = AerionColors.Surface) {
                                AerionTab.primaryTabs.forEach { tab ->
                                    NavigationBarItem(
                                        selected = activeTab == tab,
                                        onClick = {
                                            activeTab = tab
                                            secondaryReturnTab = tab
                                        },
                                        icon = { Icon(tab.icon, contentDescription = tab.label) },
                                        label = { Text(tab.label, fontSize = 10.sp, maxLines = 1) },
                                        colors = NavigationBarItemDefaults.colors(
                                            selectedIconColor = AerionColors.Brand,
                                            selectedTextColor = AerionColors.Brand,
                                            unselectedIconColor = AerionColors.TextMuted,
                                            unselectedTextColor = AerionColors.TextMuted,
                                            indicatorColor = AerionColors.Brand.copy(alpha = 0.14f)
                                        )
                                    )
                                }
                            }
                        }
                    }
                ) { paddingValues ->
                    Row(modifier = Modifier.fillMaxSize().padding(paddingValues)) {
                        if (isTablet && showNavBar) {
                            AerionNavRail(
                                activeTab = activeTab,
                                onSelect = { tab ->
                                    activeTab = tab
                                    secondaryReturnTab = tab
                                },
                                onOpenProfile = { openSecondary(AerionTab.SETTINGS) }
                            )
                        }
                        Box(modifier = Modifier.weight(1f).fillMaxSize()) {
                        when (activeTab) {
                            AerionTab.RIDE -> {
                                val avgHr = if (sessionActive && sessionBpms.isNotEmpty()) sessionBpms.average().toInt() else null
                                val minHr = if (sessionActive) sessionBpms.minOrNull() else null
                                val maxHr = if (sessionActive) sessionBpms.maxOrNull() else null
                                val liveDrift = if (sessionActive) RideAnalytics.computeCardiacDriftPercent(sessionBpms) else null
                                val currentGrade = baseJourney.pointAt(journeyCompletedKm)?.gradePercent ?: 0.0
                                val recommendedLevel = BikeTelemetryEstimator.recommendResistance(
                                    currentLevel = resistanceLevel,
                                    gradePercent = currentGrade,
                                    heartRate = smoothedHr,
                                    targetLow = effectiveTargetLow,
                                    targetHigh = effectiveTargetHigh
                                )
                                val rideState = RideUiState(
                                    heartRate = currentHr,
                                    smoothedHr = smoothedHr,
                                    targetLow = effectiveTargetLow,
                                    targetHigh = effectiveTargetHigh,
                                    elapsedSeconds = elapsedSeconds,
                                    timeBelowSeconds = timeBelowSeconds,
                                    timeInTargetSeconds = timeInTargetSeconds,
                                    timeAboveSeconds = timeAboveSeconds,
                                    avgHeartRate = avgHr,
                                    minHeartRate = minHr,
                                    maxHeartRate = maxHr,
                                    cardiacDriftPercent = liveDrift,
                                    isConnected = connState == WatchConnectionState.CONNECTED,
                                    isLiveStreaming = isLiveStreaming,
                                    isHrSignalMissing = hrSignalMissing,
                                    watchBuzzEnabled = watchBuzzEnabled,
                                    statusText = statusMessage.uppercase(),
                                    isRunning = isRunning,
                                    hasActiveSession = sessionActive,
                                    isStartPending = startWhenConnected || resumeWhenConnected,
                                    hrrCountdownSeconds = hrrCountdown,
                                    hrrDropBpm = hrrDropBpm,
                                    hrHistory = chartBpms,
                                    lapIndices = lapIndices.toList(),
                                    journey = baseJourney.copy(completedKm = journeyCompletedKm),
                                    resistanceLevel = resistanceLevel,
                                    recommendedLevel = recommendedLevel,
                                    estimatedWatts = estimatedWatts,
                                    estimatedSpeedKmh = estimatedSpeedKmh,
                                    estimatedKcal = estimatedKcal,
                                    cadenceRpm = cadenceRpm
                                )
                                val onTogglePauseAction: () -> Unit = {
                                    when {
                                        isRunning -> {
                                            val now = System.currentTimeMillis()
                                            val elapsedSinceMs = if (sessionRunningSinceMs > 0L) {
                                                (now - sessionRunningSinceMs).coerceAtLeast(0L)
                                            } else {
                                                0L
                                            }
                                            val totalMs = sessionAccumulatedMs + elapsedSinceMs
                                            val newElapsed = (totalMs / 1000L).toInt()
                                            advanceSessionTo(newElapsed, currentHr, estimatedSpeedKmh, baseJourney.totalKm)
                                            isRunning = false
                                            sessionAccumulatedMs = totalMs
                                            sessionRunningSinceMs = 0L
                                            journeyLibrary.setProgressKm(activeRouteId, journeyCompletedKm)
                                            runCatching {
                                                activeRideStore.save(makeRideSnapshot(totalMs, elapsedSeconds))
                                            }
                                        }
                                        sessionActive -> {
                                            suppressAutoReconnect = false
                                            if (connState == WatchConnectionState.CONNECTED) {
                                                liveStreamWanted = true
                                                sessionRunningSinceMs = System.currentTimeMillis()
                                                runSegmentId++
                                                isRunning = true
                                            } else if (settings.authKey.isBlank()) {
                                                openSecondary(AerionTab.SETTINGS)
                                                Toast.makeText(
                                                    this@MainActivity,
                                                    "Add your watch auth key in Settings first",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            } else {
                                                resumeWhenConnected = true
                                                requestBlePermissionsAndConnect {
                                                    resumeWhenConnected = false
                                                }
                                            }
                                        }
                                        else -> {
                                            suppressAutoReconnect = false
                                            if (connState == WatchConnectionState.CONNECTED) {
                                                startNewSession()
                                            } else if (settings.authKey.isBlank()) {
                                                openSecondary(AerionTab.SETTINGS)
                                                Toast.makeText(
                                                    this@MainActivity,
                                                    "Add your watch auth key in Settings first",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            } else {
                                                startWhenConnected = true
                                                liveStreamWanted = true
                                                requestBlePermissionsAndConnect {
                                                    startWhenConnected = false
                                                }
                                            }
                                        }
                                    }
                                }
                                val onFinishAction: () -> Unit = {
                                    var savedSession = false
                                    if (sessionActive) {
                                        val now = System.currentTimeMillis()
                                        val finalTotalMs = sessionAccumulatedMs + if (isRunning && sessionRunningSinceMs > 0L) {
                                            (now - sessionRunningSinceMs).coerceAtLeast(0L)
                                        } else {
                                            0L
                                        }
                                        val finalElapsed = (finalTotalMs / 1000L).toInt()
                                        advanceSessionTo(finalElapsed, currentHr, estimatedSpeedKmh, baseJourney.totalKm)
                                        val bpms = liveSamples.map { it.bpm }
                                        when {
                                            finalElapsed < 5 -> Toast.makeText(
                                                this@MainActivity,
                                                "Ride too short to save",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                            bpms.isEmpty() -> Toast.makeText(
                                                this@MainActivity,
                                                "No heart-rate samples captured — ride not saved",
                                                Toast.LENGTH_LONG
                                            ).show()
                                            else -> {
                                                val finished = CyclingSession(
                                                    startedAtMs = if (sessionStartedAtMs > 0L) sessionStartedAtMs else System.currentTimeMillis(),
                                                    endedAtMs = System.currentTimeMillis(),
                                                    durationSeconds = finalElapsed,
                                                    targetLow = effectiveTargetLow,
                                                    targetHigh = effectiveTargetHigh,
                                                    timeBelowSeconds = timeBelowSeconds,
                                                    timeInTargetSeconds = timeInTargetSeconds,
                                                    timeAboveSeconds = timeAboveSeconds,
                                                    avgHr = bpms.average().toInt(),
                                                    minHr = bpms.minOrNull() ?: 0,
                                                    maxHr = bpms.maxOrNull() ?: 0,
                                                    cardiacDriftPercent = RideAnalytics.computeCardiacDriftPercent(bpms),
                                                    trimp = RideAnalytics.computeEstimatedTrimp(
                                                        timeBelowSeconds, timeInTargetSeconds, timeAboveSeconds
                                                    ),
                                                    resistanceLabel = "LV $resistanceLevel",
                                                    samples = liveSamples.toList()
                                                )
                                                val savedId = db.saveSession(finished)
                                                lastSavedSessionId = savedId
                                                savedSession = true
                                                journeyLibrary.setProgressKm(activeRouteId, journeyCompletedKm)
                                                allRoutes = journeyLibrary.loadAll()
                                                sessions = db.getAllSessions()
                                                hrrStartBpm = currentHr ?: bpms.last()
                                                hrrDropBpm = 0
                                                hrrCountdown = 60
                                                Toast.makeText(
                                                    this@MainActivity,
                                                    "Ride saved locally · 60s HR recovery started",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                            }
                                        }
                                        if (!savedSession) {
                                            // A discarded ride should not silently move route progress.
                                            journeyCompletedKm = sessionStartJourneyKm
                                            journeyLibrary.setProgressKm(activeRouteId, sessionStartJourneyKm)
                                            allRoutes = journeyLibrary.loadAll()
                                        }
                                        activeRideStore.clear()
                                    }
                                    isRunning = false
                                    sessionStartedAtMs = 0L
                                    sessionRunningSinceMs = 0L
                                    sessionAccumulatedMs = 0L
                                    elapsedSeconds = 0
                                    timeBelowSeconds = 0
                                    timeInTargetSeconds = 0
                                    timeAboveSeconds = 0
                                    liveSamples.clear()
                                    lapIndices.clear()
                                    alertController.reset()
                                }
                                val onDismissHrrAction: () -> Unit = {
                                    persistCompletedHrr()
                                    hrrCountdown = null
                                }
                                val onToggleBuzzAction: () -> Unit = {
                                    watchBuzzEnabled = !watchBuzzEnabled
                                    if (watchBuzzEnabled) {
                                        bleClient.sendWatchNotification(
                                            "Aerion",
                                            "Zone $effectiveTargetLow–$effectiveTargetHigh alerts ON"
                                        )
                                    }
                                    Toast.makeText(
                                        this@MainActivity,
                                        if (watchBuzzEnabled) "Watch buzz ON ($effectiveTargetLow–$effectiveTargetHigh)" else "Watch buzz OFF",
                                        Toast.LENGTH_SHORT
                                    ).show()
                                }
                                val onAddLapAction: () -> Unit = {
                                    if (liveSamples.isNotEmpty()) {
                                        lapIndices.add(liveSamples.lastIndex)
                                        Toast.makeText(this@MainActivity, "Lap ${lapIndices.size} marked", Toast.LENGTH_SHORT).show()
                                    }
                                }
                                val onResistanceAction: (Int) -> Unit = { newLv ->
                                    resistanceLevel = newLv
                                    prefs.edit().putInt(KEY_RESISTANCE_LV, newLv).apply()
                                }

                                val switchRoute: (Int) -> Unit = { delta ->
                                    if (sessionStartedAtMs > 0L) {
                                        Toast.makeText(
                                            this@MainActivity,
                                            "Finish the current ride before switching routes",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    } else if (allRoutes.size > 1) {
                                        journeyLibrary.setProgressKm(activeRouteId, journeyCompletedKm)
                                        val fresh = journeyLibrary.loadAll()
                                        allRoutes = fresh
                                        val idx = fresh.indexOfFirst { it.id == activeRouteId }.coerceAtLeast(0)
                                        val next = fresh[(idx + delta + fresh.size) % fresh.size]
                                        activeRouteId = next.id
                                        journeyLibrary.setActiveRouteId(next.id)
                                    }
                                }

                                val onConnectionAction: () -> Unit = {
                                    when (connState) {
                                        WatchConnectionState.CONNECTED,
                                        WatchConnectionState.CONNECTING,
                                        WatchConnectionState.AUTHENTICATING -> openSecondary(AerionTab.SETTINGS)
                                        else -> {
                                            if (settings.authKey.isBlank()) {
                                                openSecondary(AerionTab.SETTINGS)
                                            } else {
                                                suppressAutoReconnect = false
                                                reconnectAttempts = 0
                                                Toast.makeText(
                                                    this@MainActivity,
                                                    "Reconnecting to watch…",
                                                    Toast.LENGTH_SHORT
                                                ).show()
                                                requestBlePermissionsAndConnect()
                                            }
                                        }
                                    }
                                }

                                AerionRideExperience(
                                    sessionActive = sessionActive,
                                    rideState = rideState,
                                    routes = allRoutes,
                                    activeRouteId = activeRouteId,
                                    sessions = sessions,
                                    isTablet = isTablet,
                                    isConnected = connState == WatchConnectionState.CONNECTED,
                                    watchBatteryPercent = watchBatteryPercent,
                                    statusMessage = statusMessage,
                                    startPending = startWhenConnected || resumeWhenConnected,
                                    targetLow = effectiveTargetLow,
                                    targetHigh = effectiveTargetHigh,
                                    onStartOrToggle = onTogglePauseAction,
                                    onFinish = onFinishAction,
                                    onAddLap = onAddLapAction,
                                    onResistanceChange = onResistanceAction,
                                    onPrevRoute = { switchRoute(-1) },
                                    onNextRoute = { switchRoute(1) },
                                    onImportGpx = { gpxPickerLauncher.launch(arrayOf("*/*")) },
                                    onOpenHistory = { openSecondary(AerionTab.HISTORY) },
                                    onOpenSettings = { openSecondary(AerionTab.SETTINGS) },
                                    onDismissHrr = onDismissHrrAction
                                )
                            }

                            AerionTab.HOME -> AerionHomeScreen(
                                sessions = sessions,
                                weeklyGoalMinutes = settings.weeklyGoalMinutes,
                                targetLow = settings.targetLow,
                                targetHigh = settings.targetHigh,
                                health = healthState,
                                watchWorkouts = watchWorkouts,
                                isConnected = connState == WatchConnectionState.CONNECTED,
                                watchBatteryPercent = watchBatteryPercent,
                                isTablet = isTablet,
                                onOpenHealth = { activeTab = AerionTab.HEALTH },
                                onOpenRide = { activeTab = AerionTab.RIDE },
                                onOpenRideHistory = { openSecondary(AerionTab.HISTORY) },
                                onOpenSettings = { openSecondary(AerionTab.SETTINGS) },
                                onOpenHealthMetric = { metric ->
                                    healthDetailRequest = HealthDetailRequest(metric, todayIso)
                                    activeTab = AerionTab.HEALTH
                                },
                                onOpenReadiness = {
                                    focusReadinessRequest = true
                                    activeTab = AerionTab.HEALTH
                                },
                                onOpenRideSession = { sessionId ->
                                    historyRequestSessionId = sessionId
                                    openSecondary(AerionTab.HISTORY)
                                },
                                todayCheckIn = todayCheckIn,
                                coachEnabled = coachEnabled,
                                onOpenCoach = { coachSheetOpen = true }
                            )

                            AerionTab.HEALTH -> AerionHealthScreen(
                                health = healthState,
                                syncState = healthSyncState,
                                isConnected = connState == WatchConnectionState.CONNECTED,
                                connectionStatus = statusMessage,
                                batteryPercent = watchBatteryPercent,
                                watchCharging = watchCharging,
                                watchWorn = watchWorn,
                                watchSleeping = watchSleeping,
                                liveStats = liveStats,
                                onSync = {
                                    when {
                                        connState == WatchConnectionState.CONNECTED -> bleClient.syncHealthData()
                                        settings.authKey.isBlank() -> openSecondary(AerionTab.SETTINGS)
                                        else -> {
                                            suppressAutoReconnect = false
                                            reconnectAttempts = 0
                                            requestBlePermissionsAndConnect()
                                        }
                                    }
                                },
                                loadDaySamples = { dateIso -> loadDaySamples(dateIso) },
                                loadRangeSamples = { fromMs, toMs -> db.getHealthSamples(fromMs, toMs) },
                                loadSleepStages = { startMs -> db.getSleepStages(startMs) },
                                sessions = sessions,
                                todayCheckIn = todayCheckIn,
                                onSaveCheckIn = { checkIn ->
                                    db.saveCheckIn(checkIn)
                                    todayCheckIn = checkIn
                                },
                                openDetailRequest = healthDetailRequest,
                                onOpenDetailConsumed = { healthDetailRequest = null },
                                focusReadiness = focusReadinessRequest,
                                onFocusReadinessConsumed = { focusReadinessRequest = false },
                                insights = if (coachEnabled) coachInsights else emptyList(),
                                coachEnabled = coachEnabled,
                                onOpenCoach = { coachSheetOpen = true }
                            )

                            AerionTab.TRENDS -> AerionTrendsScreen(
                                sessions = sessions,
                                health = healthState,
                                coachEnabled = coachEnabled,
                                insights = if (coachEnabled) coachInsights else emptyList(),
                                onOpenCoach = { coachSheetOpen = true }
                            )

                            AerionTab.HISTORY -> Column(Modifier.fillMaxSize().background(AerionColors.Background)) {
                                AerionSecondaryTopBar(title = "Ride history") { activeTab = secondaryReturnTab }
                                Box(Modifier.weight(1f)) {
                                    AerionHistoryScreen(
                                        sessions = sessions,
                                        watchWorkouts = watchWorkouts,
                                        loadSamples = { db.getSamplesForSession(it) },
                                        onExportCsv = { shareCsv(it) },
                                        onExportFit = { session, samples -> shareFit(session, samples) },
                                        onUpdateNotes = { id, rpe, talk, notes ->
                                            db.updateSessionNotes(id, rpe, talk, notes)
                                            sessions = db.getAllSessions()
                                        },
                                        onDeleteSession = { id ->
                                            db.deleteSession(id)
                                            sessions = db.getAllSessions()
                                        },
                                        initialSessionId = historyRequestSessionId,
                                        onInitialSessionConsumed = { historyRequestSessionId = null }
                                    )
                                }
                            }

                            AerionTab.SETTINGS -> Column(Modifier.fillMaxSize().background(AerionColors.Background)) {
                                AerionSecondaryTopBar(title = "Profile & settings") { activeTab = secondaryReturnTab }
                                Box(Modifier.weight(1f)) {
                                val lastAgeSec = liveStats?.timestampMs
                                    ?.let { ((clockTickMs - it) / 1000L).toInt().coerceAtLeast(0) }
                                AerionSettingsScreen(
                                    settings = settings,
                                    isConnected = connState == WatchConnectionState.CONNECTED,
                                    statusMessage = statusMessage,
                                    routes = allRoutes,
                                    activeRouteId = activeRouteId,
                                    totalSamplesCaptured = previewHrHistory.size,
                                    lastSampleAgeSec = lastAgeSec,
                                    onSaveSettings = { updated ->
                                        saveSettings(updated)
                                        settings = updated
                                        Toast.makeText(this@MainActivity, "Settings saved", Toast.LENGTH_SHORT).show()
                                    },
                                    onSaveAndConnect = { updated ->
                                        saveSettings(updated)
                                        settings = updated
                                        suppressAutoReconnect = false
                                        Toast.makeText(this@MainActivity, "Connecting to watch…", Toast.LENGTH_SHORT).show()
                                        requestBlePermissionsAndConnect()
                                    },
                                    onDisconnect = {
                                        suppressAutoReconnect = true
                                        bleClient.stopRealtimeStats()
                                        bleClient.disconnect()
                                    },
                                    scanResults = scanResults,
                                    isScanning = isScanningWatch,
                                    onScanWatch = { startWatchScan() },
                                    watchBatteryPercent = watchBatteryPercent,
                                    watchCharging = watchCharging,
                                    watchWorn = watchWorn,
                                    watchSleeping = watchSleeping,
                                    watchSpo2AllDayCapable = watchSpo2AllDayCapable,
                                    watchSpo2Mode = watchSpo2Mode,
                                    onSetSpo2AllDay = { enabled -> bleClient.setSpo2AllDay(enabled) },
                                    onImportGpx = { gpxPickerLauncher.launch(arrayOf("*/*")) },
                                    onSelectRoute = { id ->
                                        if (sessionStartedAtMs > 0L) {
                                            Toast.makeText(
                                                this@MainActivity,
                                                "Finish the current ride before switching routes",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        } else {
                                            journeyLibrary.setProgressKm(activeRouteId, journeyCompletedKm)
                                            activeRouteId = id
                                            journeyLibrary.setActiveRouteId(id)
                                            allRoutes = journeyLibrary.loadAll()
                                        }
                                    },
                                    onDeleteRoute = { id ->
                                        if (sessionStartedAtMs > 0L) {
                                            Toast.makeText(
                                                this@MainActivity,
                                                "Finish the current ride before removing routes",
                                                Toast.LENGTH_SHORT
                                            ).show()
                                        } else {
                                            journeyLibrary.setProgressKm(activeRouteId, journeyCompletedKm)
                                            journeyLibrary.deleteRoute(id)
                                            allRoutes = journeyLibrary.loadAll()
                                            activeRouteId = journeyLibrary.getActiveRouteId()
                                        }
                                    },
                                    onExportBackup = { shareBackupJson(sessions) },
                                    onRestoreBackup = { backupPickerLauncher.launch(arrayOf("application/json", "*/*")) },
                                    onExportHealthCsv = { shareHealthCsv() },
                                    onExportCoachSnapshot = { shareCoachSnapshot() },
                                    onImportFit = { fitPickerLauncher.launch(arrayOf("*/*")) },
                                    onSyncHealthConnect = { requestHealthConnectSync() },
                                    onClearRawWatchFiles = {
                                        val dir = File(filesDir, "watch_raw")
                                        val count = dir.listFiles()?.size ?: 0
                                        dir.listFiles()?.forEach { it.delete() }
                                        Toast.makeText(this@MainActivity, "Cleared $count raw watch files", Toast.LENGTH_SHORT).show()
                                    },
                                    onPushWatchAlerts = { low, high ->
                                        bleClient.sendWatchNotification("Aerion Test", "Zone $low–$high bpm ready")
                                        Toast.makeText(this@MainActivity, "Sent test buzz to watch", Toast.LENGTH_SHORT).show()
                                    },
                                    coachEnabled = coachEnabled,
                                    onCoachEnabledChange = { enabled ->
                                        coachEnabled = enabled
                                        prefs.edit().putBoolean("coach_enabled", enabled).apply()
                                        if (!enabled) coachSheetOpen = false
                                    }
                                )
                                }
                            }
                        }
                        }
                    }
                }
                pendingRestore?.let { snap ->
                    AlertDialog(
                        onDismissRequest = { /* require an explicit Restore/Discard choice */ },
                        title = { Text("Unfinished ride found") },
                        text = {
                            Text(
                                "Restore the ride from ${
                                    SimpleDateFormat("MMM d, HH:mm", Locale.getDefault()).format(Date(snap.startedAtMs))
                                }? ${RideAnalytics.formatDuration(snap.elapsedSeconds)} · ${snap.samples.size} HR samples"
                            )
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                restoreRideSnapshot(snap)
                                pendingRestore = null
                            }) { Text("Restore") }
                        },
                        dismissButton = {
                            TextButton(onClick = {
                                discardRideSnapshot(snap)
                                pendingRestore = null
                            }) { Text("Discard") }
                        }
                    )
                }
                if (coachSheetOpen && coachEnabled) {
                    AerionCoachSheet(
                        sessions = sessions,
                        health = healthState,
                        weeklyGoalMinutes = settings.weeklyGoalMinutes,
                        insights = coachInsights,
                        onDismiss = { coachSheetOpen = false },
                        onOpenRide = {
                            coachSheetOpen = false
                            secondaryReturnTab = AerionTab.RIDE
                            activeTab = AerionTab.RIDE
                        },
                        onOpenHealth = {
                            coachSheetOpen = false
                            secondaryReturnTab = AerionTab.HEALTH
                            activeTab = AerionTab.HEALTH
                        },
                        onOpenTrends = {
                            coachSheetOpen = false
                            secondaryReturnTab = AerionTab.TRENDS
                            activeTab = AerionTab.TRENDS
                        }
                    )
                }
            }
        }
    }

    private fun applyParsedHealthFile(parsed: ParsedHealthFile): String? {
        return when (parsed) {
            is ParsedHealthFile.DailyDetails -> {
                db.upsertHealthSamples(parsed.samples)
                val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
                val dates = parsed.samples.map { fmt.format(Date(it.timestampMs)) }.toSet()
                for (date in dates) {
                    val (start, end) = dayRangeForIso(date)
                    db.refreshDailyHealthFromSamples(date, start, end)
                }
                dates.firstOrNull()
            }
            is ParsedHealthFile.DailySummary -> {
                db.upsertDailyHealth(parsed.daily)
                parsed.daily.dateIso
            }
            is ParsedHealthFile.ManualSamples -> {
                db.upsertManualSamples(parsed.samples)
                null
            }
            is ParsedHealthFile.Sleep -> {
                db.upsertSleepSession(parsed.session)
                db.upsertSleepStages(parsed.session.startMs, parsed.stages)
                parsed.session.dateIso
            }
        }
    }

    private fun applyParsedWorkoutFile(parsed: ParsedWorkoutFile, rawPath: String?) {
        when (parsed) {
            is ParsedWorkoutFile.Summary -> {
                val summary = parsed.workout.copy(rawFile = rawPath ?: parsed.workout.rawFile)
                // A details/GPS file may have arrived before its summary and created a
                // placeholder row keyed by the file timestamp. Merge it into the summary.
                val stray = db.getWatchWorkouts(100)
                    .filter {
                        it.startMs != summary.startMs &&
                            kotlin.math.abs(it.startMs - summary.startMs) <= 5L * 60L * 1000L &&
                            (it.activityName == "Workout" || it.activityName.isBlank()) &&
                            (it.detailSamples.isNotEmpty() || it.gpsPoints.isNotEmpty())
                    }
                    .maxByOrNull { it.detailSamples.size + it.gpsPoints.size }
                if (stray != null) {
                    db.upsertWatchWorkout(
                        summary.copy(
                            detailSamples = summary.detailSamples.ifEmpty { stray.detailSamples },
                            gpsPoints = summary.gpsPoints.ifEmpty { stray.gpsPoints },
                            rawFile = summary.rawFile ?: stray.rawFile
                        )
                    )
                    db.deleteWatchWorkout(stray.startMs)
                } else {
                    db.upsertWatchWorkout(summary)
                }
            }
            is ParsedWorkoutFile.Details -> {
                val match = db.getWatchWorkouts(100)
                    .minByOrNull { kotlin.math.abs(it.startMs - parsed.startKeyMs) }
                    ?.takeIf { kotlin.math.abs(it.startMs - parsed.startKeyMs) <= 5L * 60L * 1000L }
                if (match != null) {
                    db.upsertWatchWorkout(match.copy(detailSamples = parsed.samples))
                } else {
                    db.upsertWatchWorkout(
                        WatchWorkout(
                            startMs = parsed.startKeyMs,
                            endMs = parsed.samples.lastOrNull()?.timestampMs ?: parsed.startKeyMs,
                            detailSamples = parsed.samples,
                            rawFile = rawPath
                        )
                    )
                }
            }
            is ParsedWorkoutFile.Gps -> {
                val gpsWorkout = parsed.workout
                val existing = db.getWatchWorkouts(100)
                    .filter { kotlin.math.abs(it.startMs - gpsWorkout.startMs) <= 5L * 60L * 1000L }
                    .minByOrNull { kotlin.math.abs(it.startMs - gpsWorkout.startMs) }
                if (existing != null) {
                    db.upsertWatchWorkout(
                        existing.copy(
                            gpsPoints = gpsWorkout.gpsPoints,
                            rawFile = existing.rawFile ?: rawPath
                        )
                    )
                } else {
                    db.upsertWatchWorkout(gpsWorkout.copy(rawFile = rawPath))
                }
            }
        }
    }

    private fun dayRangeForIso(dateIso: String): Pair<Long, Long> {
        val fmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val parsedDate = runCatching { fmt.parse(dateIso) }.getOrNull() ?: Date()
        val cal = Calendar.getInstance().apply {
            time = parsedDate
            set(Calendar.HOUR_OF_DAY, 0)
            set(Calendar.MINUTE, 0)
            set(Calendar.SECOND, 0)
            set(Calendar.MILLISECOND, 0)
        }
        val start = cal.timeInMillis
        cal.add(Calendar.DAY_OF_YEAR, 1)
        return start to (cal.timeInMillis - 1)
    }

    private fun loadDaySamples(dateIso: String): List<HealthSample> {
        val (start, end) = dayRangeForIso(dateIso)
        return db.getHealthSamples(start, end)
    }

    private fun loadHealthDashboard(todayIso: String): HealthDashboardState {
        val (start, end) = dayRangeForIso(todayIso)
        val recentSleep = db.getRecentSleepSessions(30)
        // Combine all sessions on the latest sleep date (night sleep + naps) for the daily card.
        val sessionsByDate = HealthInsights.sleepSessionsByDate(recentSleep)
        val latestSleepDate = sessionsByDate.keys.maxOrNull()
        val latestSessions = latestSleepDate?.let { sessionsByDate[it] }.orEmpty()
        val lastSleep = latestSleepDate?.let { HealthInsights.combineSleepSessions(it, latestSessions) }
        val stageSession = latestSessions.maxByOrNull { it.totalMinutes }
        return HealthDashboardState(
            today = db.getDailyHealth(todayIso),
            lastSleep = lastSleep,
            latestSleepStages = stageSession?.let { db.getSleepStages(it.startMs) }.orEmpty(),
            recentDays = db.getRecentDailyHealth(30),
            todaySamples = db.getHealthSamples(start, end),
            recentSleep = recentSleep,
            recentManualSamples = db.getRecentManualSamples(50)
        )
    }

    private fun shareBackupJson(sessions: List<CyclingSession>) {
        Thread {
            try {
                val exportDir = File(cacheDir, "exports").apply { mkdirs() }
                exportDir.listFiles()?.forEach { it.delete() }
                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                val file = File(exportDir, "aerion-backup-$stamp.json")
                file.writeText(AerionBackup.export(db, sessions))
                runOnUiThread { shareExportedFile(file, "application/json", "Aerion Backup JSON", "Export Aerion Backup") }
            } catch (e: Exception) {
                runOnUiThread {
                    Toast.makeText(this@MainActivity, "Backup export failed: ${e.message}", Toast.LENGTH_LONG).show()
                }
            }
        }.start()
    }

    private fun shareHealthCsv() {
        Thread {
            try {
                val exportDir = File(cacheDir, "exports").apply { mkdirs() }
                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                val file = File(exportDir, "aerion-health-$stamp.csv")
                file.writeText(AerionBackup.exportHealthCsv(db))
                runOnUiThread { shareExportedFile(file, "text/csv", "Aerion Health CSV", "Export Health CSV") }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this@MainActivity, "Health CSV export failed: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun shareCoachSnapshot() {
        Thread {
            try {
                val exportDir = File(cacheDir, "exports").apply { mkdirs() }
                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date())
                val file = File(exportDir, "aerion-coach-$stamp.json")
                val recentDays = db.getRecentDailyHealth(30)
                val sleeps = HealthInsights.dailySleepSummaries(db.getRecentSleepSessionsAll())
                val rides = db.getAllSessions()
                val snapshot = HealthCoach.build(
                    nowMs = System.currentTimeMillis(),
                    days = recentDays,
                    sleeps = sleeps,
                    rides = rides
                )
                file.writeText(HealthCoach.toJson(snapshot).toString(2))
                runOnUiThread { shareExportedFile(file, "application/json", "Aerion Coach Snapshot", "Export Coach Snapshot") }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this@MainActivity, "Coach snapshot export failed: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun shareFit(session: CyclingSession, samples: List<HrSample>) {
        Thread {
            try {
                val exportDir = File(cacheDir, "exports").apply { mkdirs() }
                val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.US).format(Date(session.startedAtMs))
                val file = File(exportDir, "aerion-ride-$stamp.fit")
                file.writeBytes(FitCodec.exportSession(session, samples))
                runOnUiThread { shareExportedFile(file, "application/octet-stream", "Aerion Ride FIT", "Export Ride FIT") }
            } catch (e: Exception) {
                runOnUiThread { Toast.makeText(this@MainActivity, "FIT export failed: ${e.message}", Toast.LENGTH_LONG).show() }
            }
        }.start()
    }

    private fun shareExportedFile(file: File, mime: String, subject: String, title: String) {
        val uri = FileProvider.getUriForFile(this@MainActivity, "$packageName.fileprovider", file)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = mime
            putExtra(Intent.EXTRA_SUBJECT, subject)
            putExtra(Intent.EXTRA_STREAM, uri)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        startActivity(Intent.createChooser(intent, title))
    }

    private fun shareCsv(session: CyclingSession) {
        val csv = RideAnalytics.sessionToCsv(session)
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "text/csv"
            putExtra(Intent.EXTRA_SUBJECT, "Aerion Ride CSV")
            putExtra(Intent.EXTRA_TEXT, csv)
        }
        startActivity(Intent.createChooser(intent, "Export Ride CSV"))
    }

    private fun loadSettings(): AerionSettings = AerionSettings(
        watchMac = prefs.getString(KEY_MAC, DEFAULT_MAC) ?: DEFAULT_MAC,
        authKey = prefs.getString(KEY_AUTH, "") ?: "",
        targetLow = prefs.getInt(KEY_TARGET_LOW, 120),
        targetHigh = prefs.getInt(KEY_TARGET_HIGH, 140),
        soundAlerts = prefs.getBoolean(KEY_SOUND, false),
        hapticAlerts = prefs.getBoolean(KEY_HAPTIC, true),
        weeklyGoalMinutes = prefs.getInt(KEY_WEEKLY_GOAL, 150),
        keepSleepOnWatch = prefs.getBoolean(KEY_KEEP_SLEEP_ON_WATCH, false)
    )

    private fun saveSettings(s: AerionSettings) {
        prefs.edit()
            .putString(KEY_MAC, s.watchMac)
            .putString(KEY_AUTH, s.authKey)
            .putInt(KEY_TARGET_LOW, s.targetLow)
            .putInt(KEY_TARGET_HIGH, s.targetHigh)
            .putBoolean(KEY_SOUND, s.soundAlerts)
            .putBoolean(KEY_HAPTIC, s.hapticAlerts)
            .putInt(KEY_WEEKLY_GOAL, s.weeklyGoalMinutes)
            .putBoolean(KEY_KEEP_SLEEP_ON_WATCH, s.keepSleepOnWatch)
            .apply()
    }

    private fun requestBlePermissionsAndConnect(onDenied: (() -> Unit)? = null) {
        requestBlePermissions(onGranted = { connectSavedWatch() }, onDenied = onDenied)
    }

    private fun startWatchScan() {
        requestBlePermissions(onGranted = { bleClient.startScan() })
    }

    private fun requestBlePermissions(
        onGranted: (() -> Unit)?,
        onDenied: (() -> Unit)? = null
    ) {
        val needed = mutableListOf<String>()
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_CONNECT) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_CONNECT)
            }
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.BLUETOOTH_SCAN) != PackageManager.PERMISSION_GRANTED) {
                needed.add(Manifest.permission.BLUETOOTH_SCAN)
            }
        }
        if (needed.isNotEmpty()) {
            permissionGrantedHandler = onGranted
            permissionDeniedHandler = onDenied
            permissionLauncher.launch(needed.toTypedArray())
        } else {
            permissionGrantedHandler = null
            permissionDeniedHandler = null
            if (onGranted != null) onGranted() else connectSavedWatch()
        }
    }

    private fun connectSavedWatch() {
        val mac = prefs.getString(KEY_MAC, DEFAULT_MAC) ?: DEFAULT_MAC
        val auth = prefs.getString(KEY_AUTH, "") ?: ""
        if (auth.isNotBlank()) {
            bleClient.connect(mac, auth)
        }
    }

    override fun onDestroy() {
        alertController.release()
        bleClient.stopScan()
        bleClient.disconnect()
        super.onDestroy()
    }

    companion object {
        private const val KEY_MAC = "watch_mac"
        private const val KEY_AUTH = "watch_auth_key"
        private const val KEY_TARGET_LOW = "target_low"
        private const val KEY_TARGET_HIGH = "target_high"
        private const val KEY_SOUND = "sound_alerts"
        private const val KEY_HAPTIC = "haptic_alerts"
        private const val KEY_WEEKLY_GOAL = "weekly_goal_min"
        private const val KEY_KEEP_SLEEP_ON_WATCH = "keep_sleep_on_watch"
        private const val KEY_JOURNEY_KM = "journey_completed_km"
        private const val KEY_RESISTANCE_LV = "resistance_level"
        private const val DEFAULT_MAC = ""
    }
}
