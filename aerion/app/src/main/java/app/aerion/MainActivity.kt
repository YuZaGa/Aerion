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
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectVerticalDragGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.Alignment
import androidx.compose.ui.draw.clip
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.unit.dp
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.DirectionsBike
import androidx.compose.material.icons.automirrored.outlined.ShowChart
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material.icons.outlined.Today
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.core.content.ContextCompat
import app.aerion.ble.WatchConnectionState
import app.aerion.ble.XiaomiBleClient
import app.aerion.data.AerionDatabase
import app.aerion.data.BikeTelemetryEstimator
import app.aerion.data.CyclingSession
import app.aerion.data.GpxParser
import app.aerion.data.HrSample
import app.aerion.data.JourneyLibrary
import app.aerion.data.RideAnalytics
import app.aerion.data.SavedJourney
import app.aerion.data.VirtualJourney
import app.aerion.data.ZoneAlertController
import app.aerion.ui.history.HistoryScreen
import app.aerion.ui.ride.FullScreenJourneyRide
import app.aerion.ui.ride.RideScreen
import app.aerion.ui.ride.RideUiState
import app.aerion.ui.settings.AerionSettings
import app.aerion.ui.settings.SettingsScreen
import app.aerion.ui.theme.AerionColors
import app.aerion.ui.theme.AerionTheme
import app.aerion.ui.today.TodayScreen
import app.aerion.ui.trends.TrendsScreen
import kotlinx.coroutines.delay
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

private enum class AerionTab(val label: String, val icon: ImageVector) {
    RIDE("Ride", Icons.AutoMirrored.Outlined.DirectionsBike),
    TODAY("Today", Icons.Outlined.Today),
    TRENDS("Trends", Icons.AutoMirrored.Outlined.ShowChart),
    HISTORY("History", Icons.Outlined.History),
    SETTINGS("Settings", Icons.Outlined.Settings)
}

class MainActivity : ComponentActivity() {

    private lateinit var bleClient: XiaomiBleClient
    private lateinit var db: AerionDatabase
    private lateinit var alertController: ZoneAlertController
    private lateinit var journeyLibrary: JourneyLibrary
    private val prefs by lazy { getSharedPreferences("aerion_prefs", Context.MODE_PRIVATE) }

    private var onGpxLoaded: ((SavedJourney) -> Unit)? = null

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

    private val permissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        if (results.values.all { it }) {
            connectSavedWatch()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()

        bleClient = XiaomiBleClient(this)
        db = AerionDatabase(this)
        alertController = ZoneAlertController(this)
        journeyLibrary = JourneyLibrary(this)

        setContent {
            AerionTheme {
                val connState by bleClient.connectionState.collectAsState()
                val isLiveStreaming by bleClient.isRealtimeStreaming.collectAsState()
                val statusMessage by bleClient.statusMessage.collectAsState()
                val liveStats by bleClient.liveStats.collectAsState()

                var activeTab by remember { mutableStateOf(AerionTab.RIDE) }
                var rideMapMode by remember { mutableStateOf(true) }
                var liveStreamWanted by remember { mutableStateOf(true) }
                var settings by remember { mutableStateOf(loadSettings()) }
                var sessions by remember { mutableStateOf(db.getAllSessions()) }
                val todayIso = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }
                var todayCheckIn by remember { mutableStateOf(db.getCheckIn(todayIso)) }

                // Live Ride session state
                var isRunning by remember { mutableStateOf(false) }
                var sessionStartedAtMs by remember { mutableLongStateOf(0L) }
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

                onGpxLoaded = { imported ->
                    allRoutes = journeyLibrary.loadAll()
                    activeRouteId = imported.id
                    baseJourney = imported.journey
                    journeyCompletedKm = 0.0
                }
                val estimatedSpeedKmh = BikeTelemetryEstimator.estimateSpeedKmh(resistanceLevel, cadenceRpm = null)
                val estimatedWatts = BikeTelemetryEstimator.estimateWatts(resistanceLevel, cadenceRpm = null)
                val estimatedKcal = BikeTelemetryEstimator.estimateKcal(estimatedWatts, elapsedSeconds)
                val showNavBar = !(activeTab == AerionTab.RIDE && isRunning) || navBarPeeked

                // 60s HR Recovery tracking after finish (persisted into aerion.db when complete!)
                var hrrCountdown by remember { mutableStateOf<Int?>(null) }
                var hrrStartBpm by remember { mutableIntStateOf(0) }
                var hrrDropBpm by remember { mutableIntStateOf(0) }
                var lastSavedSessionId by remember { mutableLongStateOf(-1L) }

                val currentHr = liveStats?.heartRate?.takeIf { it > 0 }
                val recentBpms = if (isRunning) liveSamples.map { it.bpm } else previewHrHistory.toList()
                val smoothedHr = RideAnalytics.smoothedBpm(previewHrHistory, window = 5) ?: currentHr

                // Auto-connect on app open (up to 3 attempts) if auth key is saved
                LaunchedEffect(Unit) {
                    if (settings.authKey.isBlank()) return@LaunchedEffect
                    for (attempt in 1..3) {
                        if (connState == WatchConnectionState.CONNECTED ||
                            connState == WatchConnectionState.CONNECTING ||
                            connState == WatchConnectionState.AUTHENTICATING
                        ) {
                            break
                        }
                        requestBlePermissionsAndConnect()
                        delay(4000L)
                    }
                }

                // Auto-start 1s live HR on Ride tab (or active ride); auto-stop elsewhere to save watch battery
                LaunchedEffect(connState, activeTab, isRunning, liveStreamWanted) {
                    if (connState != WatchConnectionState.CONNECTED) return@LaunchedEffect
                    val shouldStream = liveStreamWanted && (activeTab == AerionTab.RIDE || isRunning)
                    if (shouldStream) {
                        bleClient.startRealtimeStats()
                    } else {
                        bleClient.stopRealtimeStats()
                    }
                }

                // Always keep a rolling live preview trace + record samples when running
                LaunchedEffect(liveStats?.timestampMs) {
                    val stats = liveStats ?: return@LaunchedEffect
                    if (stats.heartRate <= 0) return@LaunchedEffect
                    previewHrHistory.add(stats.heartRate)
                    if (previewHrHistory.size > 3600) previewHrHistory.removeAt(0)
                    if (isRunning) {
                        liveSamples.add(HrSample(stats.timestampMs, stats.heartRate, stats.steps))
                        alertController.onHeartRate(
                            bpm = stats.heartRate,
                            targetLow = settings.targetLow,
                            targetHigh = settings.targetHigh,
                            soundEnabled = settings.soundAlerts,
                            hapticEnabled = settings.hapticAlerts
                        )
                        if (watchBuzzEnabled && connState == WatchConnectionState.CONNECTED) {
                            val now = System.currentTimeMillis()
                            val outOfZone = stats.heartRate < settings.targetLow || stats.heartRate > settings.targetHigh
                            if (outOfZone && now - lastWatchBuzzMs >= 30_000L) {
                                lastWatchBuzzMs = now
                                if (stats.heartRate > settings.targetHigh) {
                                    bleClient.sendWatchNotification("Above Target", "${stats.heartRate} BPM — Ease off")
                                } else {
                                    bleClient.sendWatchNotification("Below Target", "${stats.heartRate} BPM — Pick it up")
                                }
                            }
                        }
                    }
                }

                // 1-second session timer
                LaunchedEffect(isRunning) {
                    if (!isRunning) return@LaunchedEffect
                    while (true) {
                        delay(1000L)
                        elapsedSeconds++
                        journeyCompletedKm = (journeyCompletedKm + (estimatedSpeedKmh / 3600.0))
                            .coerceAtMost(baseJourney.totalKm)
                        val hr = currentHr
                        if (hr != null) {
                            when {
                                hr < settings.targetLow -> timeBelowSeconds++
                                hr <= settings.targetHigh -> timeInTargetSeconds++
                                else -> timeAboveSeconds++
                            }
                        }
                    }
                }

                // 60s HR Recovery countdown after finish
                LaunchedEffect(hrrCountdown) {
                    val count = hrrCountdown ?: return@LaunchedEffect
                    if (count > 0) {
                        delay(1000L)
                        val hr = currentHr
                        if (hr != null && hrrStartBpm > 0) {
                            hrrDropBpm = (hrrStartBpm - hr).coerceAtLeast(0)
                        }
                        hrrCountdown = count - 1
                    } else if (lastSavedSessionId > 0L) {
                        db.updateSessionHrr(lastSavedSessionId, hrrDropBpm)
                        sessions = db.getAllSessions()
                        lastSavedSessionId = -1L
                    }
                }

                Scaffold(
                    containerColor = AerionColors.Background,
                    bottomBar = {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .background(AerionColors.Background)
                                .pointerInput(activeTab, isRunning) {
                                    detectVerticalDragGestures { _, dragAmount ->
                                        if (activeTab == AerionTab.RIDE && isRunning) {
                                            if (dragAmount < -12f) navBarPeeked = true
                                            if (dragAmount > 12f) navBarPeeked = false
                                        }
                                    }
                                },
                            horizontalAlignment = Alignment.CenterHorizontally
                        ) {
                            if (activeTab == AerionTab.RIDE && isRunning) {
                                Box(
                                    modifier = Modifier
                                        .clickable { navBarPeeked = !navBarPeeked }
                                        .padding(vertical = 8.dp)
                                        .width(48.dp)
                                        .height(4.dp)
                                        .clip(RoundedCornerShape(2.dp))
                                        .background(AerionColors.TextMuted.copy(alpha = 0.45f))
                                )
                            }
                            AnimatedVisibility(visible = showNavBar) {
                                NavigationBar(containerColor = AerionColors.Surface) {
                                    AerionTab.entries.forEach { tab ->
                                        NavigationBarItem(
                                            selected = activeTab == tab,
                                            onClick = {
                                                activeTab = tab
                                                if (tab != AerionTab.RIDE) navBarPeeked = false
                                            },
                                            icon = { Icon(tab.icon, contentDescription = tab.label) },
                                            label = { Text(tab.label) },
                                            colors = NavigationBarItemDefaults.colors(
                                                selectedIconColor = AerionColors.TargetGreen,
                                                selectedTextColor = AerionColors.TargetGreen,
                                                unselectedIconColor = AerionColors.TextMuted,
                                                unselectedTextColor = AerionColors.TextMuted,
                                                indicatorColor = AerionColors.TargetGreen.copy(alpha = 0.14f)
                                            )
                                        )
                                    }
                                }
                            }
                        }
                    }
                ) { paddingValues ->
                    Box(modifier = Modifier.padding(paddingValues)) {
                        when (activeTab) {
                            AerionTab.RIDE -> {
                                val avgHr = if (recentBpms.isNotEmpty()) recentBpms.average().toInt() else null
                                val minHr = recentBpms.minOrNull()
                                val maxHr = recentBpms.maxOrNull()
                                val liveDrift = if (isRunning) RideAnalytics.computeCardiacDriftPercent(recentBpms) else null
                                val currentGrade = baseJourney.pointAt(journeyCompletedKm)?.gradePercent ?: 0.0
                                val recommendedLevel = BikeTelemetryEstimator.recommendResistance(
                                    currentLevel = resistanceLevel,
                                    gradePercent = currentGrade,
                                    heartRate = smoothedHr,
                                    targetLow = settings.targetLow,
                                    targetHigh = settings.targetHigh
                                )
                                val rideState = RideUiState(
                                    heartRate = currentHr,
                                    smoothedHr = smoothedHr,
                                    targetLow = settings.targetLow,
                                    targetHigh = settings.targetHigh,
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
                                    watchBuzzEnabled = watchBuzzEnabled,
                                    statusText = statusMessage.uppercase(),
                                    isRunning = isRunning,
                                    hrrCountdownSeconds = hrrCountdown,
                                    hrrDropBpm = hrrDropBpm,
                                    hrHistory = recentBpms,
                                    lapIndices = lapIndices.toList(),
                                    journey = baseJourney.copy(completedKm = journeyCompletedKm),
                                    resistanceLevel = resistanceLevel,
                                    recommendedLevel = recommendedLevel,
                                    estimatedWatts = estimatedWatts,
                                    estimatedSpeedKmh = estimatedSpeedKmh,
                                    estimatedKcal = estimatedKcal
                                )
                                val onTogglePauseAction: () -> Unit = {
                                    if (connState != WatchConnectionState.CONNECTED && !isRunning) {
                                        if (settings.authKey.isBlank()) {
                                            activeTab = AerionTab.SETTINGS
                                        } else {
                                            requestBlePermissionsAndConnect()
                                        }
                                    }
                                    if (!isRunning && sessionStartedAtMs == 0L) {
                                        sessionStartedAtMs = System.currentTimeMillis()
                                        hrrCountdown = null
                                    }
                                    isRunning = !isRunning
                                }
                                val onFinishAction: () -> Unit = {
                                    if (elapsedSeconds >= 5 && liveSamples.isNotEmpty()) {
                                        val bpms = liveSamples.map { it.bpm }
                                        val finished = CyclingSession(
                                            startedAtMs = if (sessionStartedAtMs > 0L) sessionStartedAtMs else System.currentTimeMillis(),
                                            endedAtMs = System.currentTimeMillis(),
                                            durationSeconds = elapsedSeconds,
                                            targetLow = settings.targetLow,
                                            targetHigh = settings.targetHigh,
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
                                            samples = liveSamples.toList()
                                        )
                                        val savedId = db.saveSession(finished)
                                        lastSavedSessionId = savedId
                                        journeyLibrary.setProgressKm(activeRouteId, journeyCompletedKm)
                                        allRoutes = journeyLibrary.loadAll()
                                        sessions = db.getAllSessions()
                                        hrrStartBpm = currentHr ?: bpms.last()
                                        hrrDropBpm = 0
                                        hrrCountdown = 60
                                        Toast.makeText(this@MainActivity, "Ride saved locally", Toast.LENGTH_SHORT).show()
                                    }
                                    isRunning = false
                                    sessionStartedAtMs = 0L
                                    elapsedSeconds = 0
                                    timeBelowSeconds = 0
                                    timeInTargetSeconds = 0
                                    timeAboveSeconds = 0
                                    liveSamples.clear()
                                    lapIndices.clear()
                                    alertController.reset()
                                }
                                val onToggleBuzzAction: () -> Unit = {
                                    watchBuzzEnabled = !watchBuzzEnabled
                                    if (watchBuzzEnabled) {
                                        bleClient.sendWatchNotification(
                                            "Aerion",
                                            "Zone ${settings.targetLow}–${settings.targetHigh} alerts ON"
                                        )
                                    }
                                    Toast.makeText(
                                        this@MainActivity,
                                        if (watchBuzzEnabled) "Watch buzz ON (${settings.targetLow}–${settings.targetHigh})" else "Watch buzz OFF",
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

                                if (rideMapMode) {
                                    FullScreenJourneyRide(
                                        state = rideState,
                                        journey = baseJourney.copy(completedKm = journeyCompletedKm),
                                        routeCount = allRoutes.size,
                                        onPrevRoute = {
                                            if (allRoutes.size > 1) {
                                                journeyLibrary.setProgressKm(activeRouteId, journeyCompletedKm)
                                                val idx = allRoutes.indexOfFirst { it.id == activeRouteId }.coerceAtLeast(0)
                                                val next = allRoutes[(idx - 1 + allRoutes.size) % allRoutes.size]
                                                activeRouteId = next.id
                                                journeyLibrary.setActiveRouteId(next.id)
                                            }
                                        },
                                        onNextRoute = {
                                            if (allRoutes.size > 1) {
                                                journeyLibrary.setProgressKm(activeRouteId, journeyCompletedKm)
                                                val idx = allRoutes.indexOfFirst { it.id == activeRouteId }.coerceAtLeast(0)
                                                val next = allRoutes[(idx + 1) % allRoutes.size]
                                                activeRouteId = next.id
                                                journeyLibrary.setActiveRouteId(next.id)
                                            }
                                        },
                                        onTogglePause = onTogglePauseAction,
                                        onFinish = onFinishAction,
                                        onConnectionClick = { activeTab = AerionTab.SETTINGS },
                                        onToggleWatchBuzz = onToggleBuzzAction,
                                        onAddLap = onAddLapAction,
                                        onResistanceChange = onResistanceAction,
                                        onResetRoute = {
                                            journeyCompletedKm = 0.0
                                            journeyLibrary.setProgressKm(activeRouteId, 0.0)
                                            allRoutes = journeyLibrary.loadAll()
                                            Toast.makeText(this@MainActivity, "Route reset to start", Toast.LENGTH_SHORT).show()
                                        },
                                        onSwitchToCockpit = { rideMapMode = false }
                                    )
                                } else {
                                    RideScreen(
                                        state = rideState,
                                        onTogglePause = onTogglePauseAction,
                                        onFinish = onFinishAction,
                                        onConnectionClick = { activeTab = AerionTab.SETTINGS },
                                        onToggleLiveStream = { liveStreamWanted = !liveStreamWanted },
                                        onToggleWatchBuzz = onToggleBuzzAction,
                                        onAddLap = onAddLapAction,
                                        onResistanceChange = onResistanceAction,
                                        onImportGpx = { gpxPickerLauncher.launch(arrayOf("*/*")) },
                                        onSwitchToMap = { rideMapMode = true },
                                        onDismissHrr = { hrrCountdown = null }
                                    )
                                }
                            }

                            AerionTab.TODAY -> TodayScreen(
                                sessions = sessions,
                                weeklyGoalMinutes = settings.weeklyGoalMinutes,
                                todayCheckIn = todayCheckIn,
                                onSaveCheckIn = {
                                    db.saveCheckIn(it)
                                    todayCheckIn = it
                                },
                                onAddManualRide = { durationMin, avgHr, notes ->
                                    val now = System.currentTimeMillis()
                                    val durSec = durationMin * 60
                                    val inTarget = if (avgHr in settings.targetLow..settings.targetHigh) durSec else 0
                                    val below = if (avgHr < settings.targetLow) durSec else 0
                                    val above = if (avgHr > settings.targetHigh) durSec else 0
                                    val manual = CyclingSession(
                                        startedAtMs = now - durSec * 1000L,
                                        endedAtMs = now,
                                        durationSeconds = durSec,
                                        targetLow = settings.targetLow,
                                        targetHigh = settings.targetHigh,
                                        timeBelowSeconds = below,
                                        timeInTargetSeconds = inTarget,
                                        timeAboveSeconds = above,
                                        avgHr = avgHr,
                                        minHr = avgHr,
                                        maxHr = avgHr,
                                        trimp = RideAnalytics.computeEstimatedTrimp(below, inTarget, above),
                                        notes = if (notes.isBlank()) "Manual entry" else notes
                                    )
                                    db.saveSession(manual)
                                    sessions = db.getAllSessions()
                                    Toast.makeText(this@MainActivity, "Manual workout saved", Toast.LENGTH_SHORT).show()
                                },
                                onStartRide = { activeTab = AerionTab.RIDE }
                            )

                            AerionTab.TRENDS -> TrendsScreen(sessions = sessions)

                            AerionTab.HISTORY -> HistoryScreen(
                                sessions = sessions,
                                loadSamples = { db.getSamplesForSession(it) },
                                onExportCsv = { shareCsv(it) },
                                onUpdateNotes = { id, rpe, talk, notes ->
                                    db.updateSessionNotes(id, rpe, talk, notes)
                                    sessions = db.getAllSessions()
                                },
                                onDeleteSession = { id ->
                                    db.deleteSession(id)
                                    sessions = db.getAllSessions()
                                }
                            )

                            AerionTab.SETTINGS -> {
                                val lastAgeSec = liveStats?.timestampMs?.let { ((System.currentTimeMillis() - it) / 1000L).toInt().coerceAtLeast(0) }
                                SettingsScreen(
                                    settings = settings,
                                    isConnected = connState == WatchConnectionState.CONNECTED,
                                    statusMessage = statusMessage,
                                    routes = allRoutes,
                                    activeRouteId = activeRouteId,
                                    totalSamplesCaptured = previewHrHistory.size,
                                    lastSampleAgeSec = lastAgeSec,
                                    onSaveAndConnect = { updated ->
                                        saveSettings(updated)
                                        settings = updated
                                        requestBlePermissionsAndConnect()
                                    },
                                    onDisconnect = {
                                        bleClient.stopRealtimeStats()
                                        bleClient.disconnect()
                                    },
                                    onImportGpx = { gpxPickerLauncher.launch(arrayOf("*/*")) },
                                    onSelectRoute = { id ->
                                        journeyLibrary.setProgressKm(activeRouteId, journeyCompletedKm)
                                        activeRouteId = id
                                        journeyLibrary.setActiveRouteId(id)
                                    },
                                    onDeleteRoute = { id ->
                                        journeyLibrary.deleteRoute(id)
                                        allRoutes = journeyLibrary.loadAll()
                                        activeRouteId = journeyLibrary.getActiveRouteId()
                                    },
                                    onExportBackup = { shareBackupJson(sessions) },
                                    onPushWatchAlerts = { low, high ->
                                        bleClient.sendWatchNotification("Aerion Test", "Zone $low–$high bpm ready")
                                        Toast.makeText(this@MainActivity, "Sent test buzz to watch", Toast.LENGTH_SHORT).show()
                                    }
                                )
                            }
                        }
                    }
                }
            }
        }
    }

    private fun shareBackupJson(sessions: List<CyclingSession>) {
        val json = buildString {
            appendLine("[")
            sessions.forEachIndexed { i, s ->
                val comma = if (i < sessions.lastIndex) "," else ""
                val safeNotes = s.notes.replace("\"", "'")
                appendLine("""  {"id":${s.id},"startedAtMs":${s.startedAtMs},"durationSec":${s.durationSeconds},"avgHr":${s.avgHr},"minHr":${s.minHr},"maxHr":${s.maxHr},"inTargetSec":${s.timeInTargetSeconds},"hrr60s":${s.hrr60s ?: "null"},"trimp":${s.trimp},"notes":"$safeNotes"}$comma""")
            }
            appendLine("]")
        }
        val intent = Intent(Intent.ACTION_SEND).apply {
            type = "application/json"
            putExtra(Intent.EXTRA_SUBJECT, "Aerion Backup JSON")
            putExtra(Intent.EXTRA_TEXT, json)
        }
        startActivity(Intent.createChooser(intent, "Export Aerion Backup"))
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
        weeklyGoalMinutes = prefs.getInt(KEY_WEEKLY_GOAL, 150)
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
            .apply()
    }

    private fun requestBlePermissionsAndConnect() {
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
            permissionLauncher.launch(needed.toTypedArray())
        } else {
            connectSavedWatch()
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
        private const val KEY_JOURNEY_KM = "journey_completed_km"
        private const val KEY_RESISTANCE_LV = "resistance_level"
        private const val DEFAULT_MAC = ""
    }
}
