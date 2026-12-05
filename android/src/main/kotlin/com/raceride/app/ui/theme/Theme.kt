package com.raceride.app.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

object RaceColors {
    val Orange = Color(0xFFFF5A1F)
    val Amber = Color(0xFFFFB300)
    val Green = Color(0xFF2ED47A)
    val Red = Color(0xFFFF3B47)
    val Cyan = Color(0xFF29C6F2)
    val Background = Color(0xFF0D0E11)
    val Surface = Color(0xFF16181D)
    val SurfaceHigh = Color(0xFF20232A)
    val Muted = Color(0xFF8B909A)
}

private val scheme = darkColorScheme(
    primary = RaceColors.Orange,
    onPrimary = Color.Black,
    secondary = RaceColors.Amber,
    tertiary = RaceColors.Cyan,
    background = RaceColors.Background,
    surface = RaceColors.Surface,
    surfaceVariant = RaceColors.SurfaceHigh,
    surfaceContainer = RaceColors.Surface,
    surfaceContainerHigh = RaceColors.SurfaceHigh,
    onSurfaceVariant = RaceColors.Muted,
    error = RaceColors.Red,
)

/** Tabular figures so numbers do not jump around while they change. */
val NumberStyle = TextStyle(fontWeight = FontWeight.Black, fontFeatureSettings = "tnum")

@Composable
fun RaceRideTheme(content: @Composable () -> Unit) {
    val base = Typography()
    MaterialTheme(
        colorScheme = scheme,
        typography = base.copy(
            headlineLarge = base.headlineLarge.copy(fontWeight = FontWeight.Black, letterSpacing = (-0.5).sp),
            headlineMedium = base.headlineMedium.copy(fontWeight = FontWeight.Black),
            titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold),
            labelSmall = base.labelSmall.copy(letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold),
        ),
        content = content,
    )
}
