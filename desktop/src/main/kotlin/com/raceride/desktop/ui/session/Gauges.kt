package com.raceride.desktop.ui.session

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raceride.desktop.domain.LoadedSession
import com.raceride.desktop.ui.charts.SpeedColors
import com.raceride.desktop.ui.components.SectionLabel
import com.raceride.desktop.ui.format.Fmt
import com.raceride.desktop.ui.theme.NumberStyle
import com.raceride.desktop.ui.theme.RaceColors
import kotlin.math.abs

/** Live readouts for the replay. Reads the display time itself so only this block recomposes per frame. */
@Composable
fun Gauges(s: LoadedSession, timeNs: () -> Long, modifier: Modifier = Modifier) {
    val tl = s.timeline
    val t = timeNs()
    val speed = tl.interpolate(tl.speedMps, t)
    val gLong = tl.interpolate(tl.gLong, t)
    val gLat = tl.interpolate(tl.gLat, t)
    Column(modifier, verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            Text(Fmt.speedValue(speed), style = NumberStyle.copy(fontSize = 64.sp), color = SpeedColors.at((speed / s.maxSpeedMps.coerceAtLeast(1.0)).toFloat()).takeIf { !speed.isNaN() } ?: RaceColors.Muted)
            Text("km/h", color = RaceColors.Muted, modifier = Modifier.padding(bottom = 12.dp))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            CenterBar("Long g", gLong, 1.5, Fmt.signedG(gLong), if (gLong >= 0) RaceColors.Green else RaceColors.Red, Modifier.weight(1f))
            // lat > 0 is acceleration to the left (a left turn): drawn to the left, labelled L
            val side = if (gLat > 0.05) " L" else if (gLat < -0.05) " R" else ""
            CenterBar("Lat g", -gLat, 2.0, if (gLat.isNaN()) "--" else String.format(java.util.Locale.US, "%.2f", abs(gLat)) + side, RaceColors.Cyan, Modifier.weight(1f))
        }
        Row(horizontalArrangement = Arrangement.spacedBy(16.dp)) {
            if (tl.hasAttitude && !s.isKarting) {
                val lean = tl.interpolate(tl.leanDeg, t)
                CenterBar("Lean", lean, 60.0, Fmt.lean(lean), RaceColors.Violet, Modifier.weight(1f))
            }
            Column(Modifier.weight(1f)) {
                SectionLabel("Altitude")
                Text(Fmt.meters(tl.interpolate(tl.altitudeM, t)), style = NumberStyle.copy(fontSize = 20.sp))
            }
            Column(Modifier.weight(1f)) {
                SectionLabel("Distance")
                Text(Fmt.distance(tl.interpolate(tl.distanceM, t)), style = NumberStyle.copy(fontSize = 20.sp))
            }
        }
    }
}

/** A bar growing left or right from the centre, for signed values (g, lean). */
@Composable
private fun CenterBar(label: String, value: Double, fullScale: Double, text: String, color: Color, modifier: Modifier) {
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            SectionLabel(label)
            Text(text, style = NumberStyle.copy(fontSize = 15.sp), color = color)
        }
        Canvas(Modifier.fillMaxWidth().height(8.dp)) {
            val mid = size.width / 2; val y = size.height / 2
            drawLine(Color.White.copy(alpha = 0.1f), Offset(0f, y), Offset(size.width, y), strokeWidth = size.height, cap = StrokeCap.Round)
            if (!value.isNaN()) {
                val end = mid + (value / fullScale).coerceIn(-1.0, 1.0).toFloat() * mid
                drawLine(color, Offset(mid, y), Offset(end, y), strokeWidth = size.height, cap = StrokeCap.Round)
            }
            drawLine(Color.White.copy(alpha = 0.5f), Offset(mid, 0f), Offset(mid, size.height), strokeWidth = 1.5f)
        }
    }
}
