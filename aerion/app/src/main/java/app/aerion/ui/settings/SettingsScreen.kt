package app.aerion.ui.settings

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.data.SavedJourney
import app.aerion.ui.theme.AerionColors

data class AerionSettings(
    val watchMac: String,
    val authKey: String,
    val targetLow: Int,
    val targetHigh: Int,
    val soundAlerts: Boolean,
    val hapticAlerts: Boolean,
    val weeklyGoalMinutes: Int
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
    onSaveAndConnect: (AerionSettings) -> Unit,
    onDisconnect: () -> Unit,
    onImportGpx: () -> Unit,
    onSelectRoute: (String) -> Unit,
    onDeleteRoute: (String) -> Unit,
    onExportBackup: () -> Unit = {},
    onPushWatchAlerts: (Int, Int) -> Unit
) {
    var mac by remember(settings.watchMac) { mutableStateOf(settings.watchMac) }
    var auth by remember(settings.authKey) { mutableStateOf(settings.authKey) }
    var lowText by remember(settings.targetLow) { mutableStateOf(settings.targetLow.toString()) }
    var highText by remember(settings.targetHigh) { mutableStateOf(settings.targetHigh.toString()) }
    var goalText by remember(settings.weeklyGoalMinutes) { mutableStateOf(settings.weeklyGoalMinutes.toString()) }
    var sound by remember(settings.soundAlerts) { mutableStateOf(settings.soundAlerts) }
    var haptic by remember(settings.hapticAlerts) { mutableStateOf(settings.hapticAlerts) }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(AerionColors.Background)
            .verticalScroll(rememberScrollState())
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        Text("Settings", color = AerionColors.TextPrimary, fontSize = 32.sp, fontWeight = FontWeight.Bold)

        // Watch connection card
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("WATCH CONNECTION", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                Text(
                    text = "Status: $statusMessage",
                    color = if (isConnected) AerionColors.TargetGreen else AerionColors.TextMuted,
                    fontSize = 13.sp
                )
                OutlinedTextField(value = mac, onValueChange = { mac = it }, label = { Text("Watch MAC") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(value = auth, onValueChange = { auth = it }, label = { Text("Auth Key (0x...)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    Button(
                        onClick = {
                            onSaveAndConnect(
                                AerionSettings(
                                    watchMac = mac.trim(),
                                    authKey = auth.trim(),
                                    targetLow = lowText.toIntOrNull()?.coerceIn(60, 200) ?: 120,
                                    targetHigh = highText.toIntOrNull()?.coerceIn(70, 220) ?: 140,
                                    soundAlerts = sound,
                                    hapticAlerts = haptic,
                                    weeklyGoalMinutes = goalText.toIntOrNull()?.coerceIn(30, 1000) ?: 150
                                )
                            )
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(24.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = AerionColors.TargetGreen, contentColor = AerionColors.Background)
                    ) {
                        Text(if (isConnected) "Reconnect" else "Connect", fontWeight = FontWeight.Bold)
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
        }

        // Zones & Alerts card
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Text("TARGET HR RANGE & ALERTS", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(value = lowText, onValueChange = { lowText = it.filter(Char::isDigit).take(3) }, label = { Text("Low BPM") }, singleLine = true, modifier = Modifier.weight(1f))
                    OutlinedTextField(value = highText, onValueChange = { highText = it.filter(Char::isDigit).take(3) }, label = { Text("High BPM") }, singleLine = true, modifier = Modifier.weight(1f))
                }
                OutlinedTextField(value = goalText, onValueChange = { goalText = it.filter(Char::isDigit).take(4) }, label = { Text("Weekly target (min)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Sound alert on zone exit", color = AerionColors.TextPrimary, fontSize = 14.sp)
                    Switch(checked = sound, onCheckedChange = { sound = it })
                }
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                    Text("Phone vibration on zone exit", color = AerionColors.TextPrimary, fontSize = 14.sp)
                    Switch(checked = haptic, onCheckedChange = { haptic = it })
                }
                OutlinedButton(
                    onClick = {
                        val lo = lowText.toIntOrNull() ?: 120
                        val hi = highText.toIntOrNull() ?: 140
                        onPushWatchAlerts(lo, hi)
                    },
                    enabled = isConnected,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Text("Send Test Buzz to Watch", color = AerionColors.TextPrimary)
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
                        if (!saved.isBuiltIn) {
                            Text(
                                text = "Remove",
                                color = AerionColors.AboveCoral,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.SemiBold,
                                modifier = Modifier.clickable { onDeleteRoute(saved.id) }.padding(start = 12.dp)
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

        // Data Quality & Privacy card
        Card(Modifier.fillMaxWidth(), shape = RoundedCornerShape(24.dp), colors = CardDefaults.cardColors(containerColor = AerionColors.Surface)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                Text("DATA QUALITY & PRIVACY", color = AerionColors.TextMuted, fontSize = 11.sp, fontWeight = FontWeight.SemiBold, letterSpacing = 0.8.sp)
                Text("• Live samples in buffer: $totalSamplesCaptured", color = AerionColors.TextPrimary, fontSize = 13.sp)
                Text(
                    text = "• Last reading age: ${lastSampleAgeSec?.let { "${it}s ago" } ?: "none yet"}",
                    color = if (lastSampleAgeSec != null && lastSampleAgeSec <= 3) AerionColors.TargetGreen else AerionColors.TextMuted,
                    fontSize = 13.sp
                )
                Text("• Measured: Live 1s HR & steps from Redmi Watch 2 Lite.", color = AerionColors.TextPrimary, fontSize = 13.sp)
                Text("• Estimated: TRIMP load, cardiac drift, kcal*, watts*.", color = AerionColors.TextPrimary, fontSize = 13.sp)
                Text("• Storage: 100% local on-device SQLite (aerion.db).", color = AerionColors.TextMuted, fontSize = 13.sp)
                Text("• License: AGPL-3.0 (Xiaomi BLE ported from Gadgetbridge).", color = AerionColors.TextMuted, fontSize = 12.sp)
                Spacer(Modifier.height(4.dp))
                OutlinedButton(
                    onClick = onExportBackup,
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(24.dp)
                ) {
                    Text("Export Sessions Backup (JSON)", color = AerionColors.TextPrimary, fontWeight = FontWeight.SemiBold)
                }
            }
        }

        Spacer(Modifier.height(8.dp))
    }
}
