package com.agydroid.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

val OledCanvas = Color(0xFF070A0F)
val OledSurface = Color(0xFF0E131D)
val OledSurfaceHigh = Color(0xFF161D2B)
val OledOutline = Color(0xFF232E42)

val AgyBlue = Color(0xFF048CD2)
val AgyCyan = Color(0xFF38BDF8)
val AgyBlueContainer = Color(0xFF072B40)

val EmeraldOk = Color(0xFF22C55E)
val AmberPrimary = Color(0xFFFFB020)
val CrimsonStop = Color(0xFFEF4444)
val TextPrimary = Color(0xFFF1F5F9)
val TextSecondary = Color(0xFF94A3B8)

private val AgyDarkScheme = darkColorScheme(
    primary = AgyBlue,
    onPrimary = Color.White,
    primaryContainer = AgyBlueContainer,
    onPrimaryContainer = AgyCyan,
    secondary = AgyCyan,
    background = OledCanvas,
    onBackground = TextPrimary,
    surface = OledSurface,
    onSurface = TextPrimary,
    surfaceVariant = OledSurfaceHigh,
    onSurfaceVariant = TextSecondary,
    outline = OledOutline,
    error = CrimsonStop
)

private val AgyTypography = Typography(
    headlineMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp
    ),
    titleLarge = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.SemiBold,
        fontSize = 18.sp,
        lineHeight = 24.sp
    ),
    titleMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Medium,
        fontSize = 15.sp,
        lineHeight = 20.sp
    ),
    bodyMedium = TextStyle(
        fontFamily = FontFamily.SansSerif,
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp
    ),
    labelMedium = TextStyle(
        fontFamily = FontFamily.Monospace,
        fontWeight = FontWeight.SemiBold,
        fontSize = 12.sp,
        lineHeight = 16.sp
    )
)

@Composable
fun AgyDroidTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = AgyDarkScheme,
        typography = AgyTypography,
        content = content
    )
}
