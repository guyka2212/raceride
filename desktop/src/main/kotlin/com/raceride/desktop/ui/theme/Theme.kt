package com.raceride.desktop.ui.theme

import androidx.compose.material3.LocalContentColor
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

/** Same palette as the Android app. */
object RaceColors {
    val Orange = Color(0xFFFF5A1F)
    val Amber = Color(0xFFFFB300)
    val Green = Color(0xFF2ED47A)
    val Red = Color(0xFFFF3B47)
    val Cyan = Color(0xFF29C6F2)
    val Violet = Color(0xFFB388FF)
    val Background = Color(0xFF0D0E11)
    val Surface = Color(0xFF16181D)
    val SurfaceHigh = Color(0xFF20232A)
    val Outline = Color(0xFF2C3038)
    val Muted = Color(0xFF8B909A)
    val Text = Color(0xFFE6E1E5)

    fun typeColor(karting: Boolean) = if (karting) Orange else Cyan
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
    surfaceContainerHighest = RaceColors.SurfaceHigh,
    onSurface = RaceColors.Text,
    onBackground = RaceColors.Text,
    onSurfaceVariant = RaceColors.Muted,
    outline = RaceColors.Outline,
    outlineVariant = RaceColors.Outline,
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
            headlineSmall = base.headlineSmall.copy(fontWeight = FontWeight.Black),
            titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Bold),
            titleMedium = base.titleMedium.copy(fontWeight = FontWeight.Bold),
            labelSmall = base.labelSmall.copy(letterSpacing = 1.2.sp, fontWeight = FontWeight.SemiBold),
        ),
    ) {
        // Default text/icon colour for everything not inside a Material surface.
        CompositionLocalProvider(LocalContentColor provides RaceColors.Text, content = content)
    }
}
