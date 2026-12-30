package com.uniqueroute.android.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val BgDark = Color(0xFF0F1117)
val SurfaceDark = Color(0xFF1A1D27)
val BorderDark = Color(0xFF252A3A)
val TextPrimary = Color(0xFFE6EAF2)
val TextMuted = Color(0xFF94A3B8)
val PrimaryBlue = Color(0xFF3B82F6)
val ConnectedGreen = Color(0xFF22C55E)
val WarningAmber = Color(0xFFF59E0B)
val ErrorRed = Color(0xFFEF4444)

private val UniqueRouteDarkColorScheme = darkColorScheme(
    primary = PrimaryBlue,
    onPrimary = Color.White,
    background = BgDark,
    onBackground = TextPrimary,
    surface = SurfaceDark,
    onSurface = TextPrimary,
    surfaceVariant = BorderDark,
    onSurfaceVariant = TextMuted,
    outline = BorderDark,
    error = ErrorRed,
    onError = Color.White
)

@Composable
fun UniqueRouteTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = UniqueRouteDarkColorScheme,
        content = content
    )
}
