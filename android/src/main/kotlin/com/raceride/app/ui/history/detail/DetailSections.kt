package com.raceride.app.ui.history.detail

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raceride.app.ui.format.Fmt
import com.raceride.app.ui.theme.RaceColors
import com.raceride.shared.analysis.Bands
import com.raceride.shared.analysis.Downsample
import com.raceride.shared.analysis.SessionAnalysis
import com.raceride.shared.analysis.SessionTimeline
import java.util.Locale
import kotlin.math.roundToInt

@Composable
fun Section(title: String, content: @Composable () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(title.uppercase(), style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            content()
        }
    }
}

/** Speed over the session time, downsampled to the width. */
@Composable
fun SpeedGraph(tl: SessionTimeline, maxSpeedMps: Double, modifier: Modifier = Modifier) {
    val kmh = remember(tl) { FloatArray(tl.size) { tl.speedMps[it] * 3.6f } }
    val runs = remember(tl) { Downsample.finiteRuns(kmh).map { r -> Downsample.lttb(r.first, r.last + 1, 600 * (r.last - r.first + 1) / kmh.size.coerceAtLeast(1) + 3, { it.toDouble() }, { kmh[it].toDouble() }) } }
    val top = (maxSpeedMps * 3.6 * 1.05).coerceAtLeast(10.0).toFloat()
    Box(modifier) {
        Canvas(Modifier.fillMaxWidth().height(140.dp)) {
            for (k in 1..3) drawLine(Color.White.copy(alpha = 0.06f), Offset(0f, size.height * k / 4), Offset(size.width, size.height * k / 4))
            for (run in runs) {
                val path = Path()
                run.forEachIndexed { j, i ->
                    val x = i.toFloat() / (kmh.size - 1).coerceAtLeast(1) * size.width
                    val y = size.height - kmh[i] / top * size.height
                    if (j == 0) path.moveTo(x, y) else path.lineTo(x, y)
                }
                drawPath(path, RaceColors.Orange, style = Stroke(2.5f))
            }
        }
        Text("${top.roundToInt()} km/h", style = MaterialTheme.typography.labelSmall, color = RaceColors.Muted, modifier = Modifier.align(Alignment.TopStart))
        Text(Fmt.duration(tl.endNs), style = MaterialTheme.typography.labelSmall, color = RaceColors.Muted, modifier = Modifier.align(Alignment.BottomEnd))
    }
}

/** Lap table with the best lap and best sectors highlighted. */
@Composable
fun LapTable(a: SessionAnalysis) {
    val sectors = if (a.timing.sectors.isNotEmpty()) a.timing.sectors.size + 1 else 0
    val bestSector = (0 until sectors).map { k -> a.laps.mapNotNull { it.lap.sectorsNs.getOrNull(k) }.minOrNull() }
    val best = a.bestLap
    Row(horizontalArrangement = Arrangement.spacedBy(24.dp)) {
        Column { Label("Best lap"); Text(best?.let { Fmt.lap(it.lap.lapNs) } ?: "--", color = RaceColors.Green, style = MaterialTheme.typography.titleLarge) }
        if (sectors > 0) Column { Label("Theoretical"); Text(a.theoreticalBestNs?.let(Fmt::lap) ?: "--", color = BestSectorColor, style = MaterialTheme.typography.titleLarge) }
        Column { Label("Accuracy"); Text(String.format(Locale.US, "±%.2f s", a.lapAccuracyS), style = MaterialTheme.typography.titleLarge) }
    }
    Row { H("Lap", 36.dp); H("Time", 76.dp); for (k in 0 until sectors) H("S${k + 1}", 62.dp); H("Top", 64.dp) }
    for (s in a.laps) {
        val isBest = s.lap.n == best?.lap?.n
        Row(Modifier.fillMaxWidth().background(if (isBest) RaceColors.Green.copy(alpha = 0.12f) else Color.Transparent, RoundedCornerShape(6.dp)).padding(vertical = 3.dp)) {
            C(s.lap.n.toString(), 36.dp, RaceColors.Muted)
            C(Fmt.lap(s.lap.lapNs), 76.dp, if (isBest) RaceColors.Green else Color.Unspecified)
            for (k in 0 until sectors) {
                val v = s.lap.sectorsNs.getOrNull(k)
                C(v?.let(Fmt::lap) ?: "--", 62.dp, if (v != null && v == bestSector[k]) BestSectorColor else Color.Unspecified)
            }
            C(Fmt.speedValue(s.topSpeedMps), 64.dp)
        }
    }
    if (a.gpsRateHz < 8) Text(
        String.format(Locale.US, "GPS at %.0f Hz: each crossing is interpolated between fixes several metres apart, so laps are good to about ±%.2f s. A 10–25 Hz Bluetooth GPS makes this much tighter.", a.gpsRateHz, a.lapAccuracyS),
        style = MaterialTheme.typography.bodySmall, color = RaceColors.Muted,
    )
}

/** Jumps: take-off time, airtime, estimated height, landing g. */
@Composable
fun JumpList(a: SessionAnalysis) {
    if (a.jumps.isEmpty()) { Text("No jumps found.", color = RaceColors.Muted); return }
    Row { H("#", 30.dp); H("Time", 64.dp); H("Air", 64.dp); H("Height", 64.dp); H("Landing", 70.dp) }
    for (j in a.jumps) Row(Modifier.padding(vertical = 2.dp)) {
        C(j.n.toString(), 30.dp, RaceColors.Muted)
        C(Fmt.duration(j.takeoffNs), 64.dp)
        C(String.format(Locale.US, "%.2f s", j.airNs / 1e9), 64.dp, RaceColors.Cyan)
        C(String.format(Locale.US, "%.1f m", j.heightM), 64.dp)
        C(Fmt.gForce(j.landingG), 70.dp, if (j.landingG >= 4) RaceColors.Red else Color.Unspecified)
    }
    a.roughness?.score?.takeIf { !it.isNaN() }?.let {
        Text(String.format(Locale.US, "Roughness %.2f g (vertical vibration while riding)", it), style = MaterialTheme.typography.bodyMedium)
    }
    Text("Height is estimated from airtime assuming landing at take-off level; landing g depends on the mount.",
        style = MaterialTheme.typography.bodySmall, color = RaceColors.Muted)
}

/** Time per band as bars (speed or lean). */
@Composable
fun BandBars(b: Bands, unit: String, color: (Int) -> Color) {
    val maxNs = b.timeNs.maxOrNull()?.coerceAtLeast(1) ?: 1
    for (k in b.edges.indices) {
        val label = if (k == b.edges.lastIndex) "${b.edges[k].roundToInt()}+ $unit" else "${b.edges[k].roundToInt()}–${b.edges[k + 1].roundToInt()} $unit"
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(label, style = MaterialTheme.typography.bodySmall, color = RaceColors.Muted, modifier = Modifier.width(84.dp), textAlign = TextAlign.End)
            Box(Modifier.weight(1f).height(12.dp)) {
                val f = b.timeNs[k].toFloat() / maxNs
                if (f > 0) Box(Modifier.fillMaxHeight().fillMaxWidth(f).background(color(k), RoundedCornerShape(3.dp)))
            }
            Text(String.format(Locale.US, "%.0f%%", b.fraction(k) * 100), style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(40.dp))
        }
    }
}

val BestSectorColor = Color(0xFFC77DFF)

@Composable private fun Label(t: String) = Text(t.uppercase(), style = MaterialTheme.typography.labelSmall, color = RaceColors.Muted)
@Composable private fun H(t: String, w: Dp) = Text(t.uppercase(), Modifier.width(w), style = MaterialTheme.typography.labelSmall, color = RaceColors.Muted)
@Composable private fun C(t: String, w: Dp, color: Color = Color.Unspecified) = Text(t, Modifier.width(w), style = MaterialTheme.typography.bodyMedium, color = color)
