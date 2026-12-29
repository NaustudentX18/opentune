package app.opentune.studio.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

/** OpenTune studio palette: deep charcoal surfaces, signal-orange primary, teal secondary. */
object StudioColors {
    val Background = Color(0xFF0E1016)
    val Surface = Color(0xFF161922)
    val SurfaceHigh = Color(0xFF1F2430)
    val SurfaceHighest = Color(0xFF2A3040)
    val Orange = Color(0xFFFF6B35)
    val OrangeDim = Color(0xFFB34A26)
    val Teal = Color(0xFF2DD4BF)
    val TextPrimary = Color(0xFFF4F6FB)
    val TextSecondary = Color(0xFF9AA3B2)
    val Outline = Color(0xFF3A4254)
    val Error = Color(0xFFEF4444)
    val Success = Color(0xFF34D399)
    val Warning = Color(0xFFFBBF24)
}

private val StudioDarkColors = darkColorScheme(
    primary = StudioColors.Orange,
    onPrimary = Color(0xFF1A0D06),
    primaryContainer = StudioColors.OrangeDim,
    onPrimaryContainer = StudioColors.TextPrimary,
    secondary = StudioColors.Teal,
    onSecondary = Color(0xFF04201C),
    secondaryContainer = Color(0xFF123A35),
    onSecondaryContainer = Color(0xFFC9FFF5),
    background = StudioColors.Background,
    onBackground = StudioColors.TextPrimary,
    surface = StudioColors.Surface,
    onSurface = StudioColors.TextPrimary,
    surfaceVariant = StudioColors.SurfaceHigh,
    onSurfaceVariant = StudioColors.TextSecondary,
    surfaceContainer = StudioColors.Surface,
    surfaceContainerHigh = StudioColors.SurfaceHigh,
    surfaceContainerHighest = StudioColors.SurfaceHighest,
    outline = StudioColors.Outline,
    outlineVariant = Color(0xFF2A3040),
    error = StudioColors.Error,
    onError = Color.White,
)

@Composable
fun OpenTuneTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = StudioDarkColors, content = content)
}
