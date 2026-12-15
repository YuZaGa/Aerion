package com.yuman.aerion

import android.os.Bundle
import android.view.WindowManager
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import com.yuman.aerion.ui.ride.RideScreen
import com.yuman.aerion.ui.ride.RideUiState
import com.yuman.aerion.ui.theme.AerionTheme

class MainActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        enableEdgeToEdge()
        setContent {
            AerionTheme {
                var state by remember { mutableStateOf(RideUiState()) }
                RideScreen(
                    state = state,
                    onTogglePause = { state = state.copy(isRunning = !state.isRunning) },
                    onFinish = { state = RideUiState() }
                )
            }
        }
    }
}
