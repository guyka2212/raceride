package com.raceride.desktop.ui.charts

import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp

/** Slow = blue, fast = red. Shared by the map line, the legend and the speed histogram. */
object SpeedColors {
    private val stops = listOf(
        Color(0xFF3D5AFE), Color(0xFF29C6F2), Color(0xFF2ED47A), Color(0xFFFFD600), Color(0xFFFF8F00), Color(0xFFFF3B47),
    )

    fun at(fraction: Float): Color {
        if (fraction.isNaN()) return Color.Gray
        val f = fraction.coerceIn(0f, 1f) * (stops.size - 1)
        val i = f.toInt().coerceAtMost(stops.size - 2)
        return lerp(stops[i], stops[i + 1], f - i)
    }

    fun legend(): Brush = Brush.horizontalGradient(stops)
}
