package app.aerion.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/**
 * Aerion design tokens (DESIGN.md §10.3).
 *
 * The legacy token names are kept as aliases so existing screens inherit the
 * new calm dark-first palette until they are migrated to the new components.
 */
object AerionColors {
    // Neutral surfaces
    val Background = Color(0xFF0A0F14)
    val Surface = Color(0xFF111920)
    val SurfaceElevated = Color(0xFF16222C)
    val SurfaceRaised = SurfaceElevated
    val CardBorder = Color(0xFF1F2E3A)
    val Border = CardBorder

    // Text
    val TextPrimary = Color(0xFFE9F1F7)
    val TextMuted = Color(0xFF8EA0AE)
    val TextSubtle = Color(0xFF637685)

    // Brand
    val TargetGreen = Color(0xFF37E0A5)
    val Brand = TargetGreen
    val BrandPressed = Color(0xFF2BC48E)
    val OnBrand = Color(0xFF052018)

    // Metric accents
    val Heart = Color(0xFFFF7F8F)
    val AboveCoral = Heart
    val Sleep = Color(0xFFB49CFF)
    val SleepIndigo = Sleep
    val Spo2 = Color(0xFF5CC8FF)
    val BelowSky = Spo2
    val Stress = Color(0xFFFFC857)
    val LoadAmber = Stress
    val Error = Color(0xFFFF6B7A)
}

private val AerionDarkColorScheme = darkColorScheme(
    primary = AerionColors.Brand,
    onPrimary = AerionColors.OnBrand,
    secondary = AerionColors.Sleep,
    tertiary = AerionColors.Stress,
    background = AerionColors.Background,
    onBackground = AerionColors.TextPrimary,
    surface = AerionColors.Surface,
    onSurface = AerionColors.TextPrimary,
    surfaceVariant = AerionColors.SurfaceRaised,
    onSurfaceVariant = AerionColors.TextMuted,
    outline = AerionColors.Border,
    error = AerionColors.Error
)

@Composable
fun AerionTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AerionDarkColorScheme,
        content = content
    )
}
