package com.raceride.desktop.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.unit.dp
import com.raceride.desktop.ui.theme.RaceColors
import com.raceride.shared.analysis.SessionTimeline
import kotlin.math.abs
import kotlin.math.ceil
import kotlin.math.max

/**
 * g-g diagram (friction circle): lateral g across, longitudinal g up (acceleration) and down (braking).
 * A left turn shows on the left. The dot trails the last 2 seconds.
 */
@Composable
fun GgDiagram(timeline: SessionTimeline, cursorNs: () -> Long, modifier: Modifier = Modifier) {
    val maxG = androidx.compose.runtime.remember(timeline) { maxScale(timeline) }
    Box(modifier.aspectRatio(1f)) {
        Canvas(Modifier.fillMaxSize().padding(14.dp)) {
            val r = size.minDimension / 2
            val c = Offset(size.width / 2, size.height / 2)
            fun pt(lat: Float, long: Float) = Offset(c.x - lat / maxG * r, c.y - long / maxG * r)
            // rings every 0.5 g
            var g = 0.5f
            while (g <= maxG + 1e-3f) {
                drawCircle(Color.White.copy(alpha = if (g % 1f == 0f) 0.22f else 0.1f), g / maxG * r, c, style = Stroke(1f))
                g += 0.5f
            }
            drawLine(Color.White.copy(alpha = 0.12f), Offset(c.x - r, c.y), Offset(c.x + r, c.y))
            drawLine(Color.White.copy(alpha = 0.12f), Offset(c.x, c.y - r), Offset(c.x, c.y + r))

            // trail
            val t = cursorNs()
            val end = timeline.indexAt(t)
            val trail = (TRAIL_NS / timeline.stepNs).toInt()
            var prev: Offset? = null
            for (i in max(0, end - trail)..end) {
                val la = timeline.gLat[i]; val lo = timeline.gLong[i]
                if (la.isNaN() || lo.isNaN()) { prev = null; continue }
                val p = pt(la, lo)
                val age = (end - i).toFloat() / trail
                prev?.let { drawLine(RaceColors.Orange.copy(alpha = (1 - age) * 0.8f), it, p, strokeWidth = 2.5f) }
                prev = p
            }
            val la = timeline.interpolate(timeline.gLat, t).toFloat(); val lo = timeline.interpolate(timeline.gLong, t).toFloat()
            if (!la.isNaN() && !lo.isNaN()) {
                val p = pt(la, lo)
                drawCircle(Color.White, 6f, p)
                drawCircle(RaceColors.Orange, 4f, p)
            }
        }
        Label("ACCEL", Alignment.TopCenter); Label("BRAKE", Alignment.BottomCenter)
        Label("L", Alignment.CenterStart); Label("R", Alignment.CenterEnd)
        Text("${"%.1f".format(maxG)} g", style = MaterialTheme.typography.labelSmall, color = RaceColors.Muted, modifier = Modifier.align(Alignment.TopEnd))
    }
}

@Composable
private fun androidx.compose.foundation.layout.BoxScope.Label(text: String, align: Alignment) {
    Text(text, style = MaterialTheme.typography.labelSmall, color = RaceColors.Muted, modifier = Modifier.align(align))
}

private const val TRAIL_NS = 2_000_000_000L

/** Outer ring: the session's peak g rounded up to 0.5 g (at least 1 g). */
private fun maxScale(tl: SessionTimeline): Float {
    var m = 0f
    for (i in 0 until tl.size) {
        val a = tl.gLat[i]; val b = tl.gLong[i]
        if (!a.isNaN()) m = max(m, abs(a)); if (!b.isNaN()) m = max(m, abs(b))
    }
    return max(1f, ceil(m * 2) / 2)
}
