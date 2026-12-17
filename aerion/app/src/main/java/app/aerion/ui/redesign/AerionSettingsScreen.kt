package app.aerion.ui.redesign

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.FavoriteBorder
import androidx.compose.material.icons.outlined.History
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.ble.ScannedBleDevice
import app.aerion.data.SavedJourney
import app.aerion.data.SleepArchive
import app.aerion.ui.components.AerionScrollPage
import app.aerion.ui.redesign.AerionCard
import app.aerion.ui.redesign.AerionDivider
import app.aerion.ui.redesign.AerionIconChip
import app.aerion.ui.redesign.AerionPill
import app.aerion.ui.redesign.AerionPrimaryButton
import app.aerion.ui.redesign.AerionSectionHeader
import app.aerion.ui.redesign.AerionTabular
import app.aerion.ui.settings.AerionSettings
import app.aerion.ui.theme.AerionColors
import java.io.File

@Composable
fun AerionSettingsScreen(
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
    onPushWatchAlerts: (Int, Int) -> Unit,
    coachEnabled: Boolean = false,
    onCoachEnabledChange: (Boolean) -> Unit = {}
) {
    val context = LocalContext.current
    var mac by remember(settings.watchMac) { mutableStateOf(settings.watchMac) }
    var auth by remember(settings.authKey) { mutableStateOf(settings.authKey) }
    var showAuth by remember { mutableStateOf(false) }
    var lowText by remember(settings.targetLow) { mutableStateOf(settings.targetLow.toString()) }
    var highText by remember(settings.targetHigh) { mutableStateOf(settings.targetHigh.toString()) }
    var goalText by remember(settings.weeklyGoalMinutes) { mutableStateOf(settings.weeklyGoalMinutes.toString()) }
    var sound by remember(settings.soundAlerts) { mutableStateOf(settings.soundAlerts) }
    var haptic by remember(settings.hapticAlerts) { mutableStateOf(settings.hapticAlerts) }
    var keepSleep by remember(settings.keepSleepOnWatch) { mutableStateOf(settings.keepSleepOnWatch) }
    var showAdvanced by remember { mutableStateOf(false) }

    val parsedLow = lowText.toIntOrNull()
    val parsedHigh = highText.toIntOrNull()
    val parsedGoal = goalText.toIntOrNull()
    val formValid = parsedLow != null && parsedHigh != null && parsedLow in 60..220 &&
        parsedHigh in 60..230 && parsedHigh > parsedLow && parsedGoal != null && parsedGoal in 10..2000
    val updated = AerionSettings(
        watchMac = mac.trim(),
        authKey = auth.trim(),
        targetLow = parsedLow ?: settings.targetLow,
        targetHigh = parsedHigh ?: settings.targetHigh,
        soundAlerts = sound,
        hapticAlerts = haptic,
        weeklyGoalMinutes = parsedGoal ?: settings.weeklyGoalMinutes,
        keepSleepOnWatch = keepSleep
    )

    val rawWatchFiles = remember { File(context.filesDir, "watch_raw").listFiles()?.size ?: 0 }
    val sleepArchiveFiles = remember { runCatching { SleepArchive.rawFileCount(context) }.getOrDefault(0) }
    val sleepArchiveBytes = remember { runCatching { SleepArchive.rawBytes(context) }.getOrDefault(0L) }
    val dbSizeBytes = remember { runCatching { context.getDatabasePath("aerion.db").length() }.getOrDefault(0L) }

    AerionScrollPage(maxWidth = 1080.dp) {
        Text(
            text = "Local profile · no account · data stays on this device",
            color = AerionColors.TextMuted,
            fontSize = 13.sp,
            modifier = Modifier.padding(horizontal = 2.dp)
        )

        AerionSectionHeader(title = "Devices")
        AerionCard {
            Row(verticalAlignment = Alignment.CenterVertically) {
                AerionIconChip(Icons.Outlined.FavoriteBorder, AerionColors.Heart, size = 36.dp)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Redmi Watch 2 Lite", color = AerionColors.TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = buildString {
                            append(if (isConnected) "Connected" else statusMessage.ifBlank { "Disconnected" })
                            watchBatteryPercent?.let { append(" · $it%") }
                            if (watchCharging == true) append(" charging")
                        },
                        color = if (isConnected) AerionColors.Brand else AerionColors.TextMuted,
                        fontSize = 12.sp
                    )
                }
                AerionPill(
                    text = if (isConnected) "Connected" else "Offline",
                    color = if (isConnected) AerionColors.Brand else AerionColors.TextMuted,
                    background = if (isConnected) AerionColors.Brand.copy(alpha = 0.13f) else AerionColors.SurfaceRaised,
                    dotColor = if (isConnected) AerionColors.Brand else AerionColors.TextMuted
                )
            }
            if (isConnected) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ActionChip("Disconnect", onClick = onDisconnect)
                    ActionChip("Send test buzz", onClick = { onPushWatchAlerts(settings.targetLow, settings.targetHigh) })
                    ActionChip(if (isScanning) "Scanning…" else "Scan watch", onClick = onScanWatch)
                }
            } else {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    ActionChip(if (isScanning) "Scanning…" else "Scan watch", onClick = onScanWatch)
                }
            }
            if (scanResults.isNotEmpty()) {
                AerionDivider(modifier = Modifier.padding(vertical = 10.dp))
                scanResults.forEach { device ->
                    Text(
                        text = "${device.name.ifBlank { "Unknown device" }} · ${device.address} · ${device.rssi} dBm",
                        color = AerionColors.TextPrimary,
                        fontSize = 12.sp,
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(8.dp))
                            .clickable {
                                mac = device.address
                            }
                            .padding(vertical = 6.dp)
                    )
                }
            }
            AerionDivider(modifier = Modifier.padding(vertical = 10.dp))
            OutlinedTextField(
                value = mac,
                onValueChange = { mac = it },
                label = { Text("Watch MAC address") },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
                colors = aerionFieldColors()
            )
            OutlinedTextField(
                value = auth,
                onValueChange = { auth = it },
                label = { Text("Auth key") },
                singleLine = true,
                visualTransformation = if (showAuth) androidx.compose.ui.text.input.VisualTransformation.None else PasswordVisualTransformation(),
                trailingIcon = {
                    Text(
                        text = if (showAuth) "Hide" else "Show",
                        color = AerionColors.Brand,
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { showAuth = !showAuth }.padding(8.dp)
                    )
                },
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                colors = aerionFieldColors()
            )
            Row(
                modifier = Modifier.fillMaxWidth().padding(top = 10.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                AerionPrimaryButton(
                    text = if (isConnected) "Save & reconnect" else "Save & connect",
                    onClick = { onSaveAndConnect(updated) },
                    enabled = formValid,
                    modifier = Modifier.weight(1f),
                    height = 46.dp
                )
            }
            Text(
                text = "Data quality · raw watch files $rawWatchFiles · samples buffered $totalSamplesCaptured" +
                    (lastSampleAgeSec?.let { " · last live sample ${it}s ago" } ?: ""),
                color = AerionColors.TextMuted,
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 8.dp)
            )
        }

        AerionSectionHeader(title = "Training")
        AerionCard {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    value = lowText,
                    onValueChange = { lowText = it.filter(Char::isDigit).take(3) },
                    label = { Text("Target low") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                    colors = aerionFieldColors()
                )
                OutlinedTextField(
                    value = highText,
                    onValueChange = { highText = it.filter(Char::isDigit).take(3) },
                    label = { Text("Target high") },
                    singleLine = true,
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    modifier = Modifier.weight(1f),
                    colors = aerionFieldColors()
                )
            }
            OutlinedTextField(
                value = goalText,
                onValueChange = { goalText = it.filter(Char::isDigit).take(4) },
                label = { Text("Weekly goal (minutes)") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth().padding(top = 8.dp),
                colors = aerionFieldColors()
            )
            Text(
                text = "Target range is user-configured; it is not a medical prescription.",
                color = AerionColors.TextMuted,
                fontSize = 11.sp,
                modifier = Modifier.padding(top = 6.dp)
            )
            ToggleRow("Sound alerts", "Phone alert when outside target zone", sound) { sound = it }
            ToggleRow("Haptic alerts", "Vibrate on zone transitions", haptic) { haptic = it }
            ToggleRow("Keep sleep on watch", "Leave finalized sleep file unacknowledged for Mi Fitness", keepSleep) { keepSleep = it }
            AllDaySpo2Row(
                capable = watchSpo2AllDayCapable,
                mode = watchSpo2Mode,
                onSet = onSetSpo2AllDay
            )
            AerionPrimaryButton(
                text = "Save settings",
                onClick = { onSaveSettings(updated) },
                enabled = formValid,
                modifier = Modifier.padding(top = 10.dp),
                height = 46.dp
            )
        }

        AerionSectionHeader(title = "Coach")
        AerionCard {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Enable Aerion Coach", color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text(
                        text = "On-device summaries and guidance. No cloud AI.",
                        color = AerionColors.TextMuted,
                        fontSize = 12.sp,
                        modifier = Modifier.padding(top = 2.dp)
                    )
                }
                Spacer(Modifier.width(10.dp))
                Switch(
                    checked = coachEnabled,
                    onCheckedChange = onCoachEnabledChange,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = AerionColors.OnBrand,
                        checkedTrackColor = AerionColors.Brand,
                        uncheckedThumbColor = AerionColors.TextMuted,
                        uncheckedTrackColor = AerionColors.SurfaceRaised
                    )
                )
            }
        }

        AerionSectionHeader(title = "Routes", actionLabel = "Import GPX", onAction = onImportGpx)
        AerionCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
            if (routes.isEmpty()) {
                Text(
                    text = "No routes yet — import a GPX file to ride a virtual route.",
                    color = AerionColors.TextMuted,
                    fontSize = 13.sp,
                    modifier = Modifier.padding(vertical = 12.dp)
                )
            }
            routes.forEachIndexed { index, route ->
                if (index > 0) AerionDivider()
                Row(
                    modifier = Modifier.fillMaxWidth().padding(vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .clickable { onSelectRoute(route.id) }
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                            Text(
                                text = route.journey.name,
                                color = AerionColors.TextPrimary,
                                fontSize = 14.sp,
                                fontWeight = FontWeight.SemiBold,
                                maxLines = 1
                            )
                            if (route.id == activeRouteId) {
                                AerionPill(text = "Active", color = AerionColors.Brand, background = AerionColors.Brand.copy(alpha = 0.13f))
                            }
                        }
                        Text(
                            text = "%.1f km".format(route.journey.totalKm) + if (route.isBuiltIn) " · Built-in" else " · Imported",
                            color = AerionColors.TextMuted,
                            fontSize = 12.sp
                        )
                    }
                    Text(
                        text = "Remove",
                        color = Color(0xFFFF8A95),
                        fontSize = 12.sp,
                        fontWeight = FontWeight.SemiBold,
                        modifier = Modifier.clickable { onDeleteRoute(route.id) }.padding(6.dp)
                    )
                }
            }
        }

        AerionSectionHeader(title = "Data")
        AerionCard(padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp)) {
            DataActionRow("Backup to JSON file", onExportBackup)
            AerionDivider()
            DataActionRow("Restore from backup", onRestoreBackup)
            AerionDivider()
            DataActionRow("Export health CSV", onExportHealthCsv)
            AerionDivider()
            DataActionRow("Export Coach snapshot", onExportCoachSnapshot)
            AerionDivider()
            DataActionRow("Import FIT ride", onImportFit)
            AerionDivider()
            DataActionRow("Sync to Health Connect", onSyncHealthConnect)
            AerionDivider()
            DataActionRow("Clear raw watch files ($rawWatchFiles)", onClearRawWatchFiles)
        }

        AerionCard(
            padding = PaddingValues(horizontal = 16.dp, vertical = 4.dp),
            onClick = { showAdvanced = !showAdvanced }
        ) {
            Row(
                modifier = Modifier.fillMaxWidth().padding(vertical = 12.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                AerionIconChip(Icons.Outlined.Settings, AerionColors.TextMuted)
                Spacer(Modifier.width(12.dp))
                Column(Modifier.weight(1f)) {
                    Text("Advanced", color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.SemiBold)
                    Text("Diagnostics, raw logs, sync details", color = AerionColors.TextMuted, fontSize = 12.sp)
                }
                Text(if (showAdvanced) "Hide" else "Show", color = AerionColors.Brand, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
            }
            if (showAdvanced) {
                Column(Modifier.padding(bottom = 10.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    DiagnosticLine("Database size", if (dbSizeBytes >= 1024 * 1024) "%.1f MB".format(dbSizeBytes / 1048576.0) else "${dbSizeBytes / 1024} KB")
                    DiagnosticLine("Raw watch files", rawWatchFiles.toString())
                    DiagnosticLine(
                        "Sleep archive",
                        "$sleepArchiveFiles file(s), ${if (sleepArchiveBytes >= 1024 * 1024) "%.1f MB".format(sleepArchiveBytes / 1048576.0) else "${sleepArchiveBytes / 1024} KB"}"
                    )
                    DiagnosticLine("Live samples buffered", totalSamplesCaptured.toString())
                    DiagnosticLine("Last live sample", lastSampleAgeSec?.let { "${it}s ago" } ?: "—")
                    DiagnosticLine("Watch state", buildString {
                        watchWorn?.let { append(if (it) "On wrist" else "Off wrist") }
                        watchSleeping?.let { if (it) append(if (isNotEmpty()) " · Sleeping" else "Sleeping") }
                        if (isEmpty()) append("Not reported by firmware")
                    })
                }
            }
        }
    }
}

@Composable
private fun aerionFieldColors() = OutlinedTextFieldDefaults.colors(
    focusedBorderColor = AerionColors.Brand,
    unfocusedBorderColor = AerionColors.Border,
    focusedLabelColor = AerionColors.Brand,
    unfocusedLabelColor = AerionColors.TextMuted,
    focusedTextColor = AerionColors.TextPrimary,
    unfocusedTextColor = AerionColors.TextPrimary,
    cursorColor = AerionColors.Brand,
    focusedContainerColor = AerionColors.SurfaceRaised,
    unfocusedContainerColor = AerionColors.SurfaceRaised
)

@Composable
private fun ToggleRow(
    title: String,
    subtitle: String,
    checked: Boolean,
    onChange: (Boolean) -> Unit
) {
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text(title, color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(subtitle, color = AerionColors.TextMuted, fontSize = 12.sp)
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            onCheckedChange = onChange,
            colors = SwitchDefaults.colors(
                checkedThumbColor = AerionColors.OnBrand,
                checkedTrackColor = AerionColors.Brand,
                uncheckedThumbColor = AerionColors.TextMuted,
                uncheckedTrackColor = AerionColors.SurfaceRaised
            )
        )
    }
}

@Composable
private fun AllDaySpo2Row(capable: Boolean?, mode: Int?, onSet: (Boolean) -> Unit) {
    val supported = capable == true
    val checked = supported && (mode ?: 0) != 0
    Row(
        modifier = Modifier.fillMaxWidth().padding(top = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Column(Modifier.weight(1f)) {
            Text("All-day SpO₂", color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium)
            Text(
                text = when {
                    capable == null -> "Capability not reported yet"
                    !supported -> "Not supported on this firmware · watch-triggered spot checks only"
                    else -> if (checked) "On" else "Off"
                },
                color = AerionColors.TextMuted,
                fontSize = 12.sp
            )
        }
        Spacer(Modifier.width(10.dp))
        Switch(
            checked = checked,
            enabled = supported,
            onCheckedChange = onSet,
            colors = SwitchDefaults.colors(
                checkedThumbColor = AerionColors.OnBrand,
                checkedTrackColor = AerionColors.Brand,
                disabledCheckedTrackColor = AerionColors.SurfaceRaised,
                disabledUncheckedTrackColor = AerionColors.SurfaceRaised
            )
        )
    }
}

@Composable
private fun ActionChip(label: String, onClick: () -> Unit) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(AerionColors.SurfaceRaised)
            .clickable { onClick() }
            .padding(horizontal = 12.dp, vertical = 7.dp)
    ) {
        Text(label, color = AerionColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
    }
}

@Composable
private fun DataActionRow(label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable { onClick() }.padding(vertical = 13.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(label, color = AerionColors.TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Medium, modifier = Modifier.weight(1f))
        Text("›", color = AerionColors.TextSubtle, fontSize = 20.sp)
    }
}

@Composable
private fun DiagnosticLine(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
        Text(label, color = AerionColors.TextMuted, fontSize = 12.sp)
        Text(value, color = AerionColors.TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold, style = AerionTabular)
    }
}
