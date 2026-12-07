package com.raceride.desktop.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.unit.dp
import com.raceride.desktop.ui.format.Fmt
import com.raceride.desktop.ui.theme.RaceColors
import com.raceride.shared.analysis.timing.LapAnalysis
import com.raceride.shared.analysis.timing.LapTrace
import kotlin.math.abs

/**
 * Speed of two laps against distance into the lap, with the running gap of [b] to [a] underneath
 * (above the middle line = [b] is behind). Hover to read both speeds and the gap at a point.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun LapOverlayChart(a: LapTrace, b: LapTrace, colorA: Color, colorB: Color, modifier: Modifier = Modifier) {
    val delta = remember(a, b) { LapAnalysis.delta(a, b) }
    val length = maxOf(a.lengthM, b.lengthM).coerceAtLeast(1f)
    val vMax = maxOf(a.speedMps.maxOrNull() ?: 1f, b.speedMps.maxOrNull() ?: 1f) * 1.05f
    val vMin = (minOf(a.speedMps.filter { !it.isNaN() }.minOrNull() ?: 0f, b.speedMps.filter { !it.isNaN() }.minOrNull() ?: 0f) * 0.85f)
    val dMax = delta.filter { !it.isNaN() }.maxOfOrNull { abs(it) }?.coerceAtLeast(0.2f) ?: 0.2f
    /** Hovered distance into the lap, as a fraction of [length]. */
    var hover by remember(a, b) { mutableStateOf<Float?>(null) }
    val hoverMod = Modifier
        .onPointerEvent(PointerEventType.Move) { e -> hover = (e.changes.first().position.x / size.width).coerceIn(0f, 1f) }
        .onPointerEvent(PointerEventType.Exit) { hover = null }

    Column(modifier) {
        Box(Modifier.fillMaxWidth().height(200.dp)) {
            Canvas(Modifier.fillMaxWidth().height(200.dp).then(hoverMod)) {
                for (k in 1..3) drawLine(Color.White.copy(alpha = 0.05f), Offset(0f, size.height * k / 4), Offset(size.width, size.height * k / 4))
                trace(a.distM, a.speedMps, length, vMin, vMax, colorA)
                trace(b.distM, b.speedMps, length, vMin, vMax, colorB)
                hover?.let { cursor(it) }
            }
            Text("speed (${Fmt.speed(vMin.toDouble())} to ${Fmt.speed(vMax.toDouble())})", style = MaterialTheme.typography.labelSmall, color = RaceColors.Muted, modifier = Modifier.align(Alignment.TopStart))
        }
        Box(Modifier.fillMaxWidth().height(90.dp)) {
            Canvas(Modifier.fillMaxWidth().height(90.dp).then(hoverMod)) {
                val mid = size.height / 2
                drawLine(RaceColors.Outline, Offset(0f, mid), Offset(size.width, mid))
                val p = Path(); var started = false
                for (i in a.distM.indices) {
                    val v = delta[i]
                    if (v.isNaN()) { started = false; continue }
                    val x = a.distM[i] / length * size.width
                    val y = mid - v / dMax * (size.height / 2 - 4)
                    if (!started) { p.moveTo(x, y); started = true } else p.lineTo(x, y)
                }
                drawPath(p, colorB, style = Stroke(2f))
                hover?.let { cursor(it) }
            }
            Text("gap of lap ${b.lapN} to lap ${a.lapN} (up = behind, scale ±${String.format(java.util.Locale.US, "%.2f", dMax)} s)",
                style = MaterialTheme.typography.labelSmall, color = RaceColors.Muted, modifier = Modifier.align(Alignment.TopStart))
            Text(Fmt.distance(length.toDouble()), style = MaterialTheme.typography.labelSmall, color = RaceColors.Muted, modifier = Modifier.align(Alignment.BottomEnd))
        }
        val h = hover
        Text(
            if (h == null) "Hover the chart to compare the two laps at one point."
            else {
                val d = h * length
                val i = nearest(a.distM, d); val j = nearest(b.distM, d)
                "${Fmt.distance(d.toDouble())} into the lap · lap ${a.lapN} ${Fmt.speed(a.speedMps[i].toDouble())} · " +
                    "lap ${b.lapN} ${Fmt.speed(b.speedMps[j].toDouble())} · gap ${Fmt.gap(delta[i].toDouble())} s"
            },
            style = MaterialTheme.typography.bodySmall, color = if (h == null) RaceColors.Muted else RaceColors.Text,
        )
    }
}

private fun nearest(d: FloatArray, x: Float): Int = d.indexOfFirst { it >= x }.takeIf { it >= 0 } ?: d.lastIndex

private fun DrawScope.cursor(frac: Float) {
    val x = frac * size.width
    drawLine(Color.White.copy(alpha = 0.4f), Offset(x, 0f), Offset(x, size.height))
}

private fun DrawScope.trace(d: FloatArray, v: FloatArray, length: Float, vMin: Float, vMax: Float, c: Color) {
    val p = Path(); var started = false
    for (i in d.indices) {
        if (v[i].isNaN()) { started = false; continue }
        val x = d[i] / length * size.width
        val y = size.height - (v[i] - vMin) / (vMax - vMin).coerceAtLeast(0.1f) * size.height
        if (!started) { p.moveTo(x, y); started = true } else p.lineTo(x, y)
    }
    drawPath(p, c, style = Stroke(2.2f))
}
