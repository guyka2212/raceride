package com.raceride.desktop.ui.components

import androidx.compose.foundation.Image
import androidx.compose.foundation.layout.size
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.ColorFilter
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.path
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp

/** Simple line icons for the two vehicle types (24x24 grid). Same drawings as the Android app. */
object VehicleIcons {
    val Kart: ImageVector by lazy {
        ImageVector.Builder("kart", 24.dp, 24.dp, 24f, 24f).apply {
            val stroke = SolidColor(Color.White)
            // chassis
            path(stroke = stroke, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(3f, 14.5f); lineTo(21f, 14.5f)
                moveTo(9f, 14.5f); lineTo(10.5f, 10f); lineTo(14f, 10f); lineTo(15.5f, 14.5f)
                moveTo(12.5f, 10f); lineTo(14.5f, 7f)          // steering column
                moveTo(13.2f, 6.5f); lineTo(16f, 7.6f)          // wheel
                moveTo(10.5f, 10f); lineTo(9.5f, 7.5f)          // seat back
            }
            // wheels
            path(fill = stroke) { moveTo(3f, 16f); arcToRelative(2.5f, 2.5f, 0f, true, false, 5f, 0f); arcToRelative(2.5f, 2.5f, 0f, true, false, -5f, 0f) }
            path(fill = stroke) { moveTo(16f, 16f); arcToRelative(2.5f, 2.5f, 0f, true, false, 5f, 0f); arcToRelative(2.5f, 2.5f, 0f, true, false, -5f, 0f) }
        }.build()
    }

    val DirtBike: ImageVector by lazy {
        ImageVector.Builder("dirtbike", 24.dp, 24.dp, 24f, 24f).apply {
            val stroke = SolidColor(Color.White)
            path(stroke = stroke, strokeLineWidth = 1.6f) {
                moveTo(2f, 16.5f); arcToRelative(3.5f, 3.5f, 0f, true, false, 7f, 0f); arcToRelative(3.5f, 3.5f, 0f, true, false, -7f, 0f)
                moveTo(15f, 16.5f); arcToRelative(3.5f, 3.5f, 0f, true, false, 7f, 0f); arcToRelative(3.5f, 3.5f, 0f, true, false, -7f, 0f)
            }
            path(stroke = stroke, strokeLineWidth = 1.8f, strokeLineCap = StrokeCap.Round, strokeLineJoin = StrokeJoin.Round) {
                moveTo(5.5f, 16.5f); lineTo(9f, 11f); lineTo(14.5f, 11f); lineTo(18.5f, 16.5f) // frame + fork
                moveTo(14.5f, 11f); lineTo(16f, 6.5f); lineTo(18f, 6f)                       // fork to bars
                moveTo(8f, 9.5f); lineTo(13f, 9.5f)                                          // seat
                moveTo(9f, 11f); lineTo(11.5f, 14.5f); lineTo(14f, 14.5f)                    // engine
            }
        }.build()
    }

    fun of(karting: Boolean) = if (karting) Kart else DirtBike
}

@Composable
fun VehicleIcon(karting: Boolean, tint: Color, size: Dp = 24.dp, modifier: Modifier = Modifier) {
    Image(
        VehicleIcons.of(karting), contentDescription = if (karting) "Karting" else "Dirt bike",
        colorFilter = ColorFilter.tint(tint), modifier = modifier.size(size),
    )
}
