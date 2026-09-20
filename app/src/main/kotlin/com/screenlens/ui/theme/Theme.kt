package com.screenlens.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/**
 * The palette.
 *
 * A dark interface is not just a style choice here: the app draws on top of other apps, and a bright
 * panel next to arbitrary content reads as an intrusion. A dark control surface with a single cool
 * accent stays legible over both light and dark screens underneath.
 *
 * The accent is used sparingly and always means the same thing - "this is live" - so it carries
 * information rather than decoration.
 */
object Palette {
    val Background = Color(0xFF070A10)
    val BackgroundElevated = Color(0xFF0B1019)
    val Surface = Color(0xFF0E141F)
    val SurfaceHigh = Color(0xFF151D2B)
    val Border = Color(0xFF1E2A3D)
    val BorderStrong = Color(0xFF2A3A52)

    val Accent = Color(0xFF3BE0CE)
    val AccentDim = Color(0xFF1B7A72)
    val Violet = Color(0xFF8B7CFF)
    val OnSurface = Color(0xFFE4ECF7)
    val Muted = Color(0xFF7B8CA6)
    val Faint = Color(0xFF4A5A72)

    val Success = Color(0xFF3BE0CE)
    val Warning = Color(0xFFFFB454)
    val Danger = Color(0xFFFF5C7A)
}

private val scheme = darkColorScheme(
    primary = Palette.Accent,
    onPrimary = Color(0xFF00201C),
    primaryContainer = Palette.AccentDim,
    onPrimaryContainer = Palette.OnSurface,
    secondary = Palette.Violet,
    onSecondary = Color(0xFF120C2E),
    background = Palette.Background,
    onBackground = Palette.OnSurface,
    surface = Palette.Surface,
    onSurface = Palette.OnSurface,
    surfaceVariant = Palette.SurfaceHigh,
    onSurfaceVariant = Palette.Muted,
    outline = Palette.Border,
    outlineVariant = Palette.Border,
    error = Palette.Danger,
    onError = Color(0xFF2A0009),
)

/**
 * Type scale.
 *
 * Headings are tightened and slightly letterspaced, and every number the app reports is set in a
 * monospace face: measured values that shift width as they change are hard to read, and a monospace
 * column makes a changing frame rate or millisecond count obviously a measurement.
 */
private val typography = Typography().let { base ->
    base.copy(
        displaySmall = base.displaySmall.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.5).sp,
        ),
        headlineMedium = base.headlineMedium.copy(
            fontWeight = FontWeight.SemiBold,
            letterSpacing = (-0.3).sp,
        ),
        titleMedium = base.titleMedium.copy(fontWeight = FontWeight.SemiBold),
        labelSmall = base.labelSmall.copy(letterSpacing = 0.8.sp),
    )
}

/** Monospace, for values that are measurements rather than prose. */
val NumericStyle: TextStyle = TextStyle(
    fontFamily = FontFamily.Monospace,
    fontSize = 13.sp,
    color = Palette.OnSurface,
)

@Composable
fun ScreenLensTheme(@Suppress("UNUSED_PARAMETER") darkTheme: Boolean = isSystemInDarkTheme(), content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = scheme, typography = typography, content = content)
}
