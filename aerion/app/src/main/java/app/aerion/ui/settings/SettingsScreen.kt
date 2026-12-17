package app.aerion.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.ble.ScannedBleDevice
import app.aerion.data.SavedJourney
import app.aerion.ui.components.AerionScrollPage
import app.aerion.ui.theme.AerionColors

data class AerionSettings(
    val watchMac: String,
    val authKey: String,
    val targetLow: Int,
    val targetHigh: Int,
    val soundAlerts: Boolean,
    val hapticAlerts: Boolean,
    val weeklyGoalMinutes: Int,
    val keepSleepOnWatch: Boolean = false
)

@Composable
fun SettingsScreen(
    settings: AerionSettings,
    isConnected: Boolean,
    statusMessage: String,
    routes: List<SavedJourney>,
    activeRouteId: String,
    totalSamplesCaptured: Int,
    lastSampleAgeSec: Int?,
    onSaveSettings: (AerionSettings) -> Unit,
    onSaveAndConnect: (AerionSettings) -> Unit,
    onDisconnect: () -> Unit,
    scanResults: List<ScannedBleDevice> = emptyList(),
    isScanning: Boolean = false,
    onScanWatch: () -> Unit = {},
    watchBatteryPercent: Int? = null,
    watchCharging: Boolean? = null,
    watchWorn: Boolean? = null,
    watchSleeping: Boolean? = null,
    watchSpo2AllDayCapable: Boolean? = null,
    watchSpo2Mode: Int? = null,
    onSetSpo2AllDay: (Boolean) -> Unit = {},
    onImportGpx: () -> Unit,
    onSelectRoute: (String) -> Unit,
    onDeleteRoute: (String) -> Unit,
    onExportBackup: () -> Unit = {},
    onRestoreBackup: () -> Unit = {},
    onExportHealthCsv: () -> Unit = {},
    onExportCoachSnapshot: () -> Unit = {},
    onImportFit: () -> Unit = {},
    onSyncHealthConnect: () -> Unit = {},
    onClearRawWatchFiles: () -> Unit = {},
    onPushWatchAlerts: (Int, Int) -> Unit
) {
    var mac by remember(settings.watchMac) { mutableStateOf(settings.watchMac) }
    var auth by remember(settings.authKey) { mutableStateOf(settings.authKey) }
    var showAuth by remember { mutableStateOf(false) }
    var lowText by remember(settings.targetLow) { mutableStateOf(settings.targetLow.toString()) }
    var highText by remember(settings.targetHigh) { mutableStateOf(settings.targetHigh.toString()) }
    var goalText by remember(settings.weeklyGoalMinutes) { mutableStateOf(settings.weeklyGoalMinutes.toString()) }
    var sound by remember(settings.soundAlerts) { mutableStateOf(settings.soundAlerts) }
    var haptic by remember(settings.hapticAlerts) { mutableStateOf(settings.hapticAlerts) }
    var keepSleep by remember(settings.keepSleepOnWatch) { mutableStateOf(settings.keepSleepOnWatch) }
    var routePendingDelete by remember { mutableStateOf<SavedJourney?>(null) }
    val context = LocalContext.current
    var rawFilesRefresh by remember { mutableStateOf(0) }
    val rawWatchFiles = remember(rawFilesRefresh) {
        java.io.File(context.filesDir, "watch_raw").listFiles()?.size ?: 0
    }
    val sleepArchiveFiles = remember(rawFilesRefresh) {
        app.aerion.data.SleepArchive.rawFileCount(context)
    }
    val sleepArchiveBytes = remember(rawFilesRefresh) {
        app.aerion.data.SleepArchive.rawBytes(context)
    }
    val dbSizeBytes = remember(rawFilesRefresh) {
        runCatching { context.getDatabasePath("aerion.db").length() }.getOrDefault(0L)
    }

    val parsedLow = lowText.toIntOrNull()
    val parsedHigh = highText.toIntOrNull()
    val parsedGoal = goalText.toIntOrNull()
    val zoneError = when {
        parsedLow == null || parsedHigh == null -> "Enter both low and high BPM"
        parsedLow !in 60..200 || parsedHigh !in 60..220 -> "Use 60–200 low and 60–220 high"
        parsedLow >= parsedHigh -> "Low BPM must be lower than high BPM"
        else -> null
    }
    val goalError = when {
        parsedGoal == null -> "Enter a weekly goal"
        parsedGoal !in 30..1000 -> "Use 30–1000 minutes per week"
        else -> null
    }
    val canSave = zoneError == null && goalError == null
    val canConnect = canSave && auth.isNotBlank()

    fun buildSettings(): AerionSettings = AerionSettings(
        watchMac = mac.trim(),
        authKey = auth.trim(),
        targetLow = parsedLow ?: settings.targetLow,
        targetHigh = parsedHigh ?: settings.targetHigh,
        soundAlerts = sound,
        hapticAlerts = haptic,
        weeklyGoalMinutes = parsedGoal ?: settings.weeklyGoalMinutes,
        keepSleepOnWatch = keepSleep
    )

    AerionScrollPage {
        Text("Settings", color = AerionColors.TextPrimary, fontSize = 32.sp, fontWeight = FontWeight.Bold)

        // Watch connection card
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("WATCH CONNECTION", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                val statusExtra = buildList {
                    watchBatteryPercent?.let { add("Battery $it%" + if (watchCharging == true) " ⚡" else "") }
                    watchWorn?.let { add(if (it) "On wrist" else "Off wrist") }
                    watchSleeping?.let { if (it) add("Sleeping") }
                }.joinToString(" · ")
                Text(
                    text = "Status: $statusMessage" + if (statusExtra.isNotEmpty()) " · $statusExtra" else "",
                    color = if (isConnected) AerionColors.TargetGreen else AerionColors.TextMuted,
                    fontSize = 13.sp
                )
                OutlinedTextField(value = mac, onValueChange = { mac = it }, label = { Text("Watch MAC") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(
                    value = auth,
                    onValueChange = { auth = it },
                    label = { Text("Auth Key (0x...)") },
                    singleLine = true,
                    visualTransformation = if (showAuth) {
                        VisualTransformation.None
                    } else {
                        PasswordVisualTransformation()
                    },
                    trailingIcon = {
                        TextButton(onClick = { showAuth = !showAuth }) {
                            Text(if (showAuth) "Hide" else "Show", fontSize = 11.sp)
                        }
                    },
                    modifier = Modifier.fillMaxWidth(),
                    supportingText = if (auth.isBlank()) {
                        { Text("Required for the encrypted Xiaomi BLE handshake", fontSize = 11.sp) }
                    } else null
                )
                if (!isConnected) {
                    OutlinedButton(
                        onClick = onScanWatch,
                        enabled = !isScanning,
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(20.dp)
                    ) {
                        Text(
                            if (isScanning) "Scanning nearby Bluetooth…" else "Scan for Nearby Watch",
                            color = if (isScanning) AerionColors.TextMuted else AerionColors.TargetGreen,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                    if (scanResults.isNotEmpty()) {
                        Text(
                            "Tap your watch to fill the MAC field, then Save & Connect:",
                            color = AerionColors.TextMuted,
                            fontSize = 11.sp
                        )
                        Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                            scanResults.take(8).forEach { device ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .background(AerionColors.SurfaceElevated, RoundedCornerShape(12.dp))
                                        .clickable { mac = device.address }
                                        .padding(horizontal = 12.dp, vertical = 8.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(Modifier.weight(1f)) {
                                        Text(
                                            text = device.name + if (device.advertisesXiaomiService) " · Xiaomi BLE" else "",
                                            color = if (device.advertisesXiaomiService) AerionColors.TargetGreen else AerionColors.TextPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.SemiBold
                                        )
                                        Text(device.address, color = AerionColors.TextMuted, fontSize = 11.sp)
                                    }
                                    Text("${device.rssi} dBm", color = AerionColors.TextMuted, fontSize = 11.sp)
                                }
                            }
                        }
                    }
                }
                if (LocalConfiguration.current.screenWidthDp < 520) {
                    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = { onSaveAndConnect(buildSettings()) },
                            enabled = canConnect,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(24.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AerionColors.TargetGreen, contentColor = AerionColors.Background)
                        ) {
                            Text(if (isConnected) "Save & Reconnect" else "Save & Connect", fontWeight = FontWeight.Bold)
                        }
                        if (isConnected) {
                            OutlinedButton(
                                onClick = onDisconnect,
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(24.dp)
                            ) {
                                Text("Disconnect", color = AerionColors.AboveCoral, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                } else {
                    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { onSaveAndConnect(buildSettings()) },
                            enabled = canConnect,
                            modifier = Modifier.weight(1f),
                            shape = RoundedCornerShape(24.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = AerionColors.TargetGreen, contentColor = AerionColors.Background)
                        ) {
                            Text(if (isConnected) "Save & Reconnect" else "Save & Connect", fontWeight = FontWeight.Bold)
                        }
                        if (isConnected) {
                            OutlinedButton(
                                onClick = onDisconnect,
                                modifier = Modifier.weight(1f),
                                shape = RoundedCornerShape(24.dp)
                            ) {
                                Text("Disconnect", color = AerionColors.AboveCoral, fontWeight = FontWeight.SemiBold)
                            }
                        }
                    }
                }
                if (!canSave) {
                    Text(
                        "Fix the highlighted target/goal fields below before saving.",
                        color = AerionColors.AboveCoral,
                        fontSize = 11.sp
                    )
                }
            }
        }

        // Zones & Alerts card
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("TARGET HR RANGE & ALERTS", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        value = lowText,
                        onValueChange = { lowText = it.filter(Char::isDigit).take(3) },
                        label = { Text("Low BPM") },
                        singleLine = true,
                        isError = zoneError != null,
                        modifier = Modifier.weight(1f)
                    )
                    OutlinedTextField(
                        value = highText,
                        onValueChange = { highText = it.filter(Char::isDigit).take(3) },
                        label = { Text("High BPM") },
                        singleLine = true,
                        isError = zoneError != null,
                        modifier = Modifier.weight(1f)
                    )
                }
                if (zoneError != null) {
                    Text(zoneError, color = AerionColors.AboveCoral, fontSize = 11.sp)
                }
                OutlinedTextField(
                    value = goalText,
                    onValueChange = { goalText = it.filter(Char::isDigit).take(4) },
                    label = { Text("Weekly target (min)") },
                    singleLine = true,
                    isError = goalError != null,
                    supportingText = if (goalError != null) {
                        { Text(goalError, fontSize = 11.sp) }
                    } else {
                        { Text("Counts all ride minutes this week", fontSize = 11.sp) }
                    },
                    modifier = Modifier.fillMaxWidth()
                )
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Sound alert on zone exit", color = AerionColors.TextPrimary, fontSize = 14.sp)
                    Switch(checked = sound, onCheckedChange = { sound = it })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Phone vibration on zone exit", color = AerionColors.TextPrimary, fontSize = 14.sp)
                    Switch(checked = haptic, onCheckedChange = { haptic = it })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = { onSaveSettings(buildSettings()) },
                        enabled = canSave,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(24.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AerionColors.TargetGreen, contentColor = AerionColors.Background)
                    ) {
                        Text("Save Changes", fontWeight = FontWeight.Bold)
                    }
                    OutlinedButton(
                        onClick = {
                            val lo = parsedLow
                            val hi = parsedHigh
                            if (lo != null && hi != null) onPushWatchAlerts(lo, hi)
                        },
                        enabled = isConnected && zoneError == null,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(24.dp)
                    ) {
                        Text("Test Buzz", color = AerionColors.TextPrimary)
                    }
                }
            }
        }

        // Virtual Journey / Multi-GPX Route Library card
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("ROUTE LIBRARY (${routes.size} GPX)", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                routes.forEach { saved ->
                    val isActive = saved.id == activeRouteId
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .background(
                                if (isActive) AerionColors.TargetGreen.copy(alpha = 0.12f) else AerionColors.SurfaceElevated,
                                RoundedCornerShape(14.dp)
                            )
                            .clickable { onSelectRoute(saved.id) }
                            .padding(horizontal = 14.dp, vertical = 10.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(Modifier.weight(1f)) {
                            Text(
                                text = saved.journey.name,
                                color = if (isActive) AerionColors.TargetGreen else AerionColors.TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Text(
                                text = "%.1f / %.1f km".format(saved.journey.completedKm, saved.journey.totalKm),
                                color = AerionColors.TextMuted,
                                fontSize = 11.sp
                            )
                        }
                        if (isActive) {
                            Text(
                                text = "ACTIVE",
                                color = AerionColors.TargetGreen,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.padding(start = 12.dp)
                            )
                        }
                        if (!saved.isBuiltIn) {
                            Text(
                                text = "Remove",
                                color = AerionColors.AboveCoral,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier
                                    .clickable { routePendingDelete = saved }
                                    .padding(start = 12.dp)
                            )
                        }
                    }
                }
                OutlinedButton(
                    onClick = onImportGpx,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Text("Import GPX Route", color = AerionColors.TargetGreen, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Watch monitoring config (all-day stress is sent on connect, SpO2 is reported by watch)
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("WATCH MONITORING", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("All-day SpO2 monitoring", color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = when {
                                watchSpo2AllDayCapable == false -> "Watch reports all-day SpO2 is not supported on this firmware"
                                watchSpo2Mode == null -> "Waiting for watch SpO2 config…"
                                watchSpo2Mode == 2 -> "Enabled on watch (all-day mode)"
                                watchSpo2Mode == 1 -> "Sleep-only mode on watch"
                                else -> "Off on watch"
                            },
                            color = if (watchSpo2Mode == 2) AerionColors.TargetGreen else AerionColors.TextMuted,
                            fontSize = 11.sp
                        )
                    }
                    Switch(
                        checked = watchSpo2Mode == 2,
                        enabled = isConnected && watchSpo2AllDayCapable != false,
                        onCheckedChange = { onSetSpo2AllDay(it) }
                    )
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Column(Modifier.weight(1f)) {
                        Text("Leave sleep file on watch", color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
                        Text(
                            "Don't acknowledge the sleep file so Mi Fitness can also fetch it. Once finalized, Aerion skips fetching it again on later syncs.",
                            color = AerionColors.TextMuted,
                            fontSize = 11.sp
                        )
                    }
                    Switch(checked = keepSleep, onCheckedChange = { keepSleep = it })
                }
                Text(
                    "All-day stress tracking is enabled automatically on connect. SpO2 depends on watch firmware support and battery.",
                    color = AerionColors.TextMuted,
                    fontSize = 11.sp
                )
            }
        }

        // Health Connect sync
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text("HEALTH CONNECT", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                Text(
                    "Write measured steps, background heart rate, sleep sessions/stages, manual SpO2 spot checks and cycling sessions to Android Health Connect. One-way export; Aerion stays local.",
                    color = AerionColors.TextMuted,
                    fontSize = 12.sp
                )
                OutlinedButton(
                    onClick = onSyncHealthConnect,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Text("Sync to Health Connect", color = AerionColors.BelowSky, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        // Data Quality & Privacy card
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("DATA QUALITY & PRIVACY", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                Text("• Live samples in buffer: $totalSamplesCaptured", color = AerionColors.TextPrimary, fontSize = 13.sp)
                Text("• Raw watch files saved: $rawWatchFiles (workouts/unparsed files)", color = AerionColors.TextPrimary, fontSize = 13.sp)
                Text(
                    text = "• Sleep archive: $sleepArchiveFiles file(s), ${if (sleepArchiveBytes >= 1024 * 1024) "%.1f MB".format(sleepArchiveBytes / 1048576.0) else "${sleepArchiveBytes / 1024} KB"} (raw + stage labels for training)",
                    color = AerionColors.TextPrimary,
                    fontSize = 13.sp
                )
                Text(
                    text = "• Database size: ${if (dbSizeBytes >= 1024 * 1024) "%.1f MB".format(dbSizeBytes / 1048576.0) else "${dbSizeBytes / 1024} KB"}",
                    color = AerionColors.TextPrimary,
                    fontSize = 13.sp
                )
                Text(
                    text = "• Last reading age: ${lastSampleAgeSec?.let { "${it}s ago" } ?: "none yet"}",
                    color = if (lastSampleAgeSec != null && lastSampleAgeSec <= 3) AerionColors.TargetGreen else AerionColors.TextMuted,
                    fontSize = 13.sp
                )
                Text("• Measured: Live 1s HR & steps from Redmi Watch 2 Lite; synced daily activity, sleep, stress, SpO2 and manual spot checks.", color = AerionColors.TextPrimary, fontSize = 13.sp)
                Text("• Estimated: TRIMP load, cardiac drift, kcal*, watts*, speed*, route distance*.", color = AerionColors.TextPrimary, fontSize = 13.sp)
                Text("• Storage: 100% local on-device SQLite (aerion.db).", color = AerionColors.TextMuted, fontSize = 13.sp)
                Text("• License: AGPL-3.0 (Xiaomi BLE ported from Gadgetbridge).", color = AerionColors.TextMuted, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                OutlinedButton(
                    onClick = onExportBackup,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Text("Export Full Backup (JSON)", color = AerionColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = onRestoreBackup,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Text("Restore Backup (JSON)", color = AerionColors.TargetGreen, fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = onExportHealthCsv,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Text("Export Health CSV", color = AerionColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                }
                OutlinedButton(
                    onClick = onExportCoachSnapshot,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Text("Export Coach Snapshot (JSON)", color = AerionColors.BelowSky, fontWeight = FontWeight.SemiBold)
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = onImportFit,
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(24.dp)
                    ) {
                        Text("Import FIT Ride", color = AerionColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                    OutlinedButton(
                        onClick = {
                            onClearRawWatchFiles()
                            rawFilesRefresh++
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(24.dp)
                    ) {
                        Text("Clear Raw Files", color = AerionColors.AboveCoral, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    }
                }
            }
        }

        Spacer(Modifier.height(4.dp))
    }

    routePendingDelete?.let { pending ->
        AlertDialog(
            onDismissRequest = { routePendingDelete = null },
            title = { Text("Remove route?") },
            text = { Text("Remove “${pending.journey.name}” and its saved progress?") },
            confirmButton = {
                TextButton(onClick = {
                    onDeleteRoute(pending.id)
                    routePendingDelete = null
                }) {
                    Text("Remove", color = AerionColors.AboveCoral)
                }
            },
            dismissButton = {
                TextButton(onClick = { routePendingDelete = null }) { Text("Cancel") }
            }
        )
    }
}
