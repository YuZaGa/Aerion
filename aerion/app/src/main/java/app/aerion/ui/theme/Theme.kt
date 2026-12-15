package app.aerion.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

object AerionColors {
    val Background = Color(0xFF090C10)
    val Surface = Color(0xFF13171F)
    val SurfaceElevated = Color(0xFF1B212C)
    val CardBorder = Color(0xFF212836)
    val TextPrimary = Color(0xFFF3F6FA)
    val TextMuted = Color(0xFF8A94A6)

    val TargetGreen = Color(0xFF34D399)
    val BelowSky = Color(0xFF38BDF8)
    val AboveCoral = Color(0xFFFB7185)
    val SleepIndigo = Color(0xFF818CF8)
    val LoadAmber = Color(0xFFFBBF24)
}

private val AerionDarkColorScheme = darkColorScheme(
    primary = AerionColors.TargetGreen,
    secondary = AerionColors.SleepIndigo,
    tertiary = AerionColors.LoadAmber,
    background = AerionColors.Background,
    surface = AerionColors.Surface,
    surfaceVariant = AerionColors.SurfaceElevated,
    outline = AerionColors.CardBorder,
    onPrimary = AerionColors.Background,
    onBackground = AerionColors.TextPrimary,
    onSurface = AerionColors.TextPrimary,
    onSurfaceVariant = AerionColors.TextMuted
)

@Composable
fun AerionTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AerionDarkColorScheme,
        content = content
    )
}
