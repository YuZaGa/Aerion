package app.aerion

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import app.aerion.ble.WatchConnectionState
import app.aerion.ble.XiaomiBleClient
import app.aerion.ui.ride.RideScreen
import app.aerion.ui.ride.RideUiState
import app.aerion.ui.theme.AerionTheme
import kotlinx.coroutines.delay

class MainActivity : ComponentActivity() {

    private lateinit var bleClient: XiaomiBleClient
    private val prefs by lazy { getSharedPreferences("aerion_prefs", Context.MODE_PRIVATE) }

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

        setContent {
            AerionTheme {
                val connState by bleClient.connectionState.collectAsState()
                val statusMessage by bleClient.statusMessage.collectAsState()
                val liveStats by bleClient.liveStats.collectAsState()

                var showConfigDialog by remember { mutableStateOf(false) }
                var macInput by remember { mutableStateOf(prefs.getString(KEY_MAC, DEFAULT_MAC) ?: DEFAULT_MAC) }
                var authKeyInput by remember { mutableStateOf(prefs.getString(KEY_AUTH, "") ?: "") }

                var isRunning by remember { mutableStateOf(false) }
                var elapsedSeconds by remember { mutableIntStateOf(0) }
                var timeInTargetSeconds by remember { mutableIntStateOf(0) }
                val hrHistory = remember { mutableStateListOf<Int>() }
                val targetLow = 120
                val targetHigh = 140

                val currentHr = liveStats?.heartRate?.takeIf { it > 0 }

                // Track live HR points as they arrive
                LaunchedEffect(liveStats?.timestampMs) {
                    val hr = liveStats?.heartRate ?: return@LaunchedEffect
                    if (hr > 0) {
                        hrHistory.add(hr)
                        if (hrHistory.size > 120) hrHistory.removeAt(0)
                    }
                }

                // 1-second workout timer
                LaunchedEffect(isRunning, currentHr) {
                    if (!isRunning) return@LaunchedEffect
                    while (true) {
                        delay(1000L)
                        elapsedSeconds++
                        val hr = currentHr
                        if (hr != null && hr in targetLow..targetHigh) {
                            timeInTargetSeconds++
                        }
                    }
                }

                val avgHr = if (hrHistory.isNotEmpty()) hrHistory.average().toInt() else null

                RideScreen(
                    state = RideUiState(
                        heartRate = currentHr,
                        targetLow = targetLow,
                        targetHigh = targetHigh,
                        elapsedSeconds = elapsedSeconds,
                        timeInTargetSeconds = timeInTargetSeconds,
                        avgHeartRate = avgHr,
                        isConnected = connState == WatchConnectionState.CONNECTED,
                        statusText = statusMessage.uppercase(),
                        isRunning = isRunning,
                        hrHistory = hrHistory.toList()
                    ),
                    onTogglePause = {
                        if (connState != WatchConnectionState.CONNECTED && !isRunning) {
                            if (authKeyInput.isBlank()) {
                                showConfigDialog = true
                            } else {
                                requestBlePermissionsAndConnect()
                            }
                        }
                        isRunning = !isRunning
                    },
                    onFinish = {
                        isRunning = false
                        elapsedSeconds = 0
                        timeInTargetSeconds = 0
                        hrHistory.clear()
                    },
                    onConnectionClick = { showConfigDialog = true }
                )

                if (showConfigDialog) {
                    AlertDialog(
                        onDismissRequest = { showConfigDialog = false },
                        title = { Text("Watch Connection") },
                        text = {
                            Column {
                                OutlinedTextField(
                                    value = macInput,
                                    onValueChange = { macInput = it },
                                    label = { Text("Watch MAC") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(modifier = Modifier.height(8.dp))
                                OutlinedTextField(
                                    value = authKeyInput,
                                    onValueChange = { authKeyInput = it },
                                    label = { Text("Auth Key (0x...)") },
                                    singleLine = true,
                                    modifier = Modifier.fillMaxWidth()
                                )
                            }
                        },
                        confirmButton = {
                            TextButton(onClick = {
                                prefs.edit()
                                    .putString(KEY_MAC, macInput.trim())
                                    .putString(KEY_AUTH, authKeyInput.trim())
                                    .apply()
                                showConfigDialog = false
                                requestBlePermissionsAndConnect()
                            }) {
                                Text("Connect")
                            }
                        },
                        dismissButton = {
                            TextButton(onClick = { showConfigDialog = false }) {
                                Text("Cancel")
                            }
                        }
                    )
                }
            }
        }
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
        private const val DEFAULT_MAC = ""
    }
}
