package com.raceride.desktop.ui.session.analysis

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import com.raceride.desktop.ui.components.Panel
import com.raceride.desktop.ui.components.Stat
import com.raceride.desktop.ui.format.Fmt
import com.raceride.desktop.ui.theme.RaceColors
import com.raceride.shared.analysis.SessionAnalysis
import com.raceride.shared.analysis.timing.LapStats
import java.util.Locale

/** Purple is the usual timing-screen colour for the best sector. */
val BestSector = Color(0xFFC77DFF)

/** Best lap, theoretical best, the lap table and a bar chart of lap times. Click a lap to replay it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun LapsPanel(a: SessionAnalysis, onOpenLap: (LapStats) -> Unit, modifier: Modifier = Modifier) {
    val best = a.bestLap
    Panel(modifier, title = "Laps", pngName = "laps") {
        FlowRow(horizontalArrangement = Arrangement.spacedBy(36.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Stat("Laps", a.laps.size.toString())
            Stat("Best lap", Fmt.lapTime(best?.lap?.lapNs), valueColor = RaceColors.Green)
            if (a.timing.sectors.isNotEmpty()) Stat("Theoretical best", Fmt.lapTime(a.theoreticalBestNs), valueColor = BestSector)
            Stat("Average", Fmt.lapTime(a.laps.map { it.lap.lapNs }.average().toLong()))
            Stat("Timing accuracy", String.format(Locale.US, "±%.2f s", a.lapAccuracyS))
        }
        Text(accuracyNote(a), style = MaterialTheme.typography.bodySmall, color = RaceColors.Muted)
        LapTimeBars(a.laps, best?.lap?.n, Modifier.fillMaxWidth().height(110.dp))
        LapTable(a, onOpenLap)
    }
}

private fun accuracyNote(a: SessionAnalysis): String {
    val hz = String.format(Locale.US, "%.0f Hz", a.gpsRateHz)
    return if (a.gpsRateHz >= 8) "Laps are timed where the GPS line crosses the start/finish line, interpolated between fixes ($hz)."
    else "The phone GPS gave $hz, so the crossing is interpolated between fixes several metres apart: lap times are good to about ±${String.format(Locale.US, "%.2f", a.lapAccuracyS)} s. An external 10–25 Hz Bluetooth GPS makes them much tighter."
}

@Composable
private fun LapTable(a: SessionAnalysis, onOpenLap: (LapStats) -> Unit) {
    val sectors = a.timing.sectors.size.let { if (it > 0) it + 1 else 0 }
    val bestNs = a.bestLap?.lap?.lapNs
    val bestSector = (0 until sectors).map { k -> a.laps.mapNotNull { it.lap.sectorsNs.getOrNull(k) }.minOrNull() }
    Column(Modifier.fillMaxWidth()) {
        Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp)) {
            Header("Lap", 50.dp); Header("Time", 90.dp); Header("Gap", 80.dp)
            for (k in 0 until sectors) Header("S${k + 1}", 76.dp)
            Header("Top speed", 100.dp); Header("Slowest corner", 140.dp)
        }
        for (s in a.laps) {
            val isBest = s.lap.n == a.bestLap?.lap?.n
            Row(
                Modifier.fillMaxWidth().clip(RoundedCornerShape(8.dp)).background(if (isBest) RaceColors.Green.copy(alpha = 0.12f) else Color.Transparent)
                    .clickable { onOpenLap(s) }.padding(horizontal = 8.dp, vertical = 5.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Cell(s.lap.n.toString(), 50.dp, RaceColors.Muted)
                Cell(Fmt.lapTime(s.lap.lapNs), 90.dp, if (isBest) RaceColors.Green else RaceColors.Text)
                Cell(if (isBest || bestNs == null) "" else Fmt.gap((s.lap.lapNs - bestNs) / 1e9), 80.dp, RaceColors.Muted)
                for (k in 0 until sectors) {
                    val v = s.lap.sectorsNs.getOrNull(k)
                    Cell(Fmt.lapTime(v), 76.dp, if (v != null && v == bestSector[k]) BestSector else RaceColors.Text)
                }
                Cell(Fmt.speed(s.topSpeedMps), 100.dp)
                Cell(Fmt.speed(s.minCornerMps), 140.dp)
            }
        }
    }
}

@Composable
private fun RowScope.Header(text: String, w: Dp) =
    Text(text.uppercase(), Modifier.width(w), style = MaterialTheme.typography.labelSmall, color = RaceColors.Muted, textAlign = TextAlign.Start)

@Composable
private fun RowScope.Cell(text: String, w: Dp, color: Color = RaceColors.Text) =
    Text(text, Modifier.width(w), style = MaterialTheme.typography.bodyMedium, color = color)

/** One bar per lap, scaled between the fastest and slowest lap so differences are visible. */
@Composable
private fun LapTimeBars(laps: List<LapStats>, bestN: Int?, modifier: Modifier) {
    if (laps.isEmpty()) return
    val times = laps.map { it.lap.lapNs / 1e9 }
    val lo = times.min(); val hi = times.max()
    val floor = lo - maxOf((hi - lo) * 0.6, 0.5)
    val text = rememberTextMeasurer()
    Column(modifier, verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Text("Lap times (bars start ${Fmt.lapTime((floor * 1e9).toLong())}, so differences show)", style = MaterialTheme.typography.labelSmall, color = RaceColors.Muted)
        Canvas(Modifier.fillMaxWidth().weight(1f)) {
            val n = laps.size
            val labelH = 16f
            val slot = (size.width / n).coerceAtMost(70f)
            val w = slot * 0.7f
            val hMax = size.height - labelH
            laps.forEachIndexed { i, s ->
                val f = ((times[i] - floor) / (hi - floor).coerceAtLeast(1e-6)).toFloat()
                val h = hMax * f
                val x = i * slot + (slot - w) / 2
                val c = if (s.lap.n == bestN) RaceColors.Green else RaceColors.Orange.copy(alpha = 0.55f)
                drawRoundRect(c, Offset(x, hMax - h), Size(w, h), CornerRadius(4f, 4f))
                val label = text.measure(s.lap.n.toString(), TextStyle(fontSize = 10.sp, color = RaceColors.Muted))
                drawText(label, topLeft = Offset(x + (w - label.size.width) / 2, hMax + 2))
            }
        }
    }
}
