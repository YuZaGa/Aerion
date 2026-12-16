package app.aerion

import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Text
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import app.aerion.ui.theme.AerionColors
import app.aerion.ui.theme.AerionTheme

/**
 * Health Connect permission rationale screen.
 * Android's Health Connect permission activity requires apps to declare an activity
 * handling SHOW_PERMISSIONS_RATIONALE (and VIEW_PERMISSION_USAGE on newer releases);
 * without it the permission dialog immediately finishes and returns no grants.
 */
class HealthConnectRationaleActivity : ComponentActivity() {
    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        setContent {
            AerionTheme {
                Box(
                    modifier = Modifier
                        .fillMaxSize()
                        .background(AerionColors.Background)
                        .systemBarsPadding(),
                    contentAlignment = Alignment.TopCenter
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .verticalScroll(rememberScrollState())
                            .padding(24.dp),
                        verticalArrangement = Arrangement.spacedBy(14.dp)
                    ) {
                        Text(
                            "Health Connect permissions",
                            color = AerionColors.TextPrimary,
                            fontSize = 26.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            "Aerion can copy your locally measured watch and ride data into Android Health Connect so other health and fitness apps you use can read it.",
                            color = AerionColors.TextPrimary,
                            fontSize = 15.sp
                        )
                        Text(
                            "What Aerion writes (one-way export):",
                            color = AerionColors.TextMuted,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        listOf(
                            "Daily step counts from the watch",
                            "Background heart-rate samples",
                            "Sleep sessions and sleep stages",
                            "Manual SpO2 spot-check readings",
                            "Cycling sessions recorded in Aerion"
                        ).forEach { line ->
                            Text("•  $line", color = AerionColors.TextPrimary, fontSize = 14.sp)
                        }
                        Text(
                            "Aerion only writes to Health Connect after you tap Sync and grant the permissions above. It does not read data back from Health Connect, does not send health data to any server, and keeps its own database on this device. You can revoke permissions at any time in Health Connect or Android Settings.",
                            color = AerionColors.TextMuted,
                            fontSize = 13.sp
                        )
                        Spacer(Modifier.height(4.dp))
                        Button(
                            onClick = { finish() },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(24.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = AerionColors.TargetGreen,
                                contentColor = AerionColors.Background
                            )
                        ) {
                            Text("Close", fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }
}
