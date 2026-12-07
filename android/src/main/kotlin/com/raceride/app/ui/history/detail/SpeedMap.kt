package com.raceride.app.ui.history.detail

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.gestures.detectTransformGestures
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.toSize
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raceride.app.ui.theme.RaceColors
import com.raceride.shared.analysis.SessionTimeline
import com.raceride.shared.analysis.timing.LocalFrame
import com.raceride.shared.format.LatLon
import com.raceride.shared.format.TimingLine
import kotlin.math.hypot
import kotlin.math.min

/** Timing lines, numbered corners and jump spots drawn over the line. */
data class MapMarks(
    val startFinish: TimingLine? = null,
    val sectors: List<TimingLine> = emptyList(),
    val corners: List<Pair<Int, LatLon>> = emptyList(),
    val jumps: List<LatLon> = emptyList(),
)

/** Speed colour from slow (blue) through green and yellow to fast (red). */
fun speedColor(f: Float): Color {
    val stops = listOf(Color(0xFF3D5AFE), Color(0xFF29C6F2), Color(0xFF2ED47A), Color(0xFFFFB300), Color(0xFFFF3B47))
    val x = f.coerceIn(0f, 1f) * (stops.size - 1)
    val i = x.toInt().coerceAtMost(stops.size - 2)
    val t = x - i
    val a = stops[i]; val b = stops[i + 1]
    return Color(a.red + (b.red - a.red) * t, a.green + (b.green - a.green) * t, a.blue + (b.blue - a.blue) * t)
}

private class Projected(val x: FloatArray, val y: FloatArray, val idx: IntArray, val speed: FloatArray,
                        val minX: Float, val maxX: Float, val minY: Float, val maxY: Float, val frame: LocalFrame)

private fun project(tl: SessionTimeline, stride: Int = 3): Projected? {
    val first = (0 until tl.size).firstOrNull { !tl.lat[it].isNaN() } ?: return null
    val f = LocalFrame(tl.lat[first], tl.lon[first])
    val ids = (first until tl.size step stride).filter { !tl.lat[it].isNaN() && !tl.lon[it].isNaN() }
    val x = FloatArray(ids.size) { f.x(tl.lon[ids[it]]).toFloat() }
    val y = FloatArray(ids.size) { -f.y(tl.lat[ids[it]]).toFloat() } // screen y grows downwards
    return Projected(x, y, ids.toIntArray(), FloatArray(ids.size) { tl.speedMps[ids[it]] },
        x.min(), x.max(), y.min(), y.max(), f)
}

/**
 * The driving line coloured by speed, without map tiles (works offline). Pinch to zoom, drag to pan.
 * With [onPick] set, a tap picks the nearest point of the line (timeline index).
 */
@Composable
fun SpeedMap(tl: SessionTimeline, maxSpeedMps: Double, marks: MapMarks, onPick: ((Int) -> Unit)?, modifier: Modifier = Modifier) {
    val p = remember(tl) { project(tl) }
    var zoom by remember(tl) { mutableFloatStateOf(1f) }
    var pan by remember(tl) { mutableStateOf(Offset.Zero) }
    var canvasSize by remember { mutableStateOf(Size.Zero) }
    val pick by rememberUpdatedState(onPick)
    val text = rememberTextMeasurer()

    Box(modifier.clip(RoundedCornerShape(14.dp)).background(Color(0xFF111317))) {
        if (p == null) { Text("No GPS position in this session", Modifier.align(Alignment.Center), color = RaceColors.Muted); return@Box }
        fun base(s: Size): Float {
            val w = (p.maxX - p.minX).coerceAtLeast(1f); val h = (p.maxY - p.minY).coerceAtLeast(1f)
            return min(s.width * 0.9f / w, s.height * 0.9f / h)
        }
        fun toScreen(x: Float, y: Float, s: Size): Offset {
            val k = base(s) * zoom
            val cx = (p.minX + p.maxX) / 2; val cy = (p.minY + p.maxY) / 2
            return Offset((x - cx) * k + s.width / 2 + pan.x, (y - cy) * k + s.height / 2 + pan.y)
        }
        fun ll(q: LatLon, s: Size) = toScreen(p.frame.x(q.lon).toFloat(), -p.frame.y(q.lat).toFloat(), s)

        Canvas(
            Modifier.fillMaxSize()
                .onSizeChanged { canvasSize = it.toSize() }
                .pointerInput(tl) {
                    detectTransformGestures { centroid, dPan, dZoom, _ ->
                        val nz = (zoom * dZoom).coerceIn(1f, 12f)
                        val c = Offset(canvasSize.width / 2, canvasSize.height / 2)
                        // keep the point under the fingers in place
                        pan = (pan - (centroid - c)) * (nz / zoom) + (centroid - c) + dPan
                        zoom = nz
                        if (zoom == 1f) pan = Offset.Zero
                    }
                }
                .pointerInput(tl) {
                    detectTapGestures { tap ->
                        val cb = pick ?: return@detectTapGestures
                        var best = -1; var bestD = Float.MAX_VALUE
                        for (i in p.x.indices) {
                            val s = toScreen(p.x[i], p.y[i], canvasSize)
                            val d = hypot(s.x - tap.x, s.y - tap.y)
                            if (d < bestD) { bestD = d; best = i }
                        }
                        if (best >= 0 && bestD < 48.dp.toPx()) cb(p.idx[best])
                    }
                },
        ) {
            val outline = Path()
            var prev: Offset? = null
            for (i in p.x.indices) {
                val s = toScreen(p.x[i], p.y[i], this.size)
                val pv = prev
                if (pv != null && p.idx[i] - p.idx[i - 1] <= 30) {
                    outline.moveTo(pv.x, pv.y); outline.lineTo(s.x, s.y)
                }
                prev = s
            }
            drawPath(outline, Color.Black.copy(alpha = 0.6f), style = Stroke(9f, cap = StrokeCap.Round))
            prev = null
            for (i in p.x.indices) {
                val s = toScreen(p.x[i], p.y[i], this.size)
                val pv = prev
                if (pv != null && p.idx[i] - p.idx[i - 1] <= 30) {
                    val f = if (maxSpeedMps > 0) (p.speed[i] / maxSpeedMps).toFloat() else 0f
                    drawLine(speedColor(f), pv, s, strokeWidth = 5f, cap = StrokeCap.Round)
                }
                prev = s
            }
            fun line(l: TimingLine, c: Color, label: String) {
                val a = ll(l.a, this.size); val b = ll(l.b, this.size)
                drawLine(Color.Black, a, b, 10f, StrokeCap.Round); drawLine(c, a, b, 6f, StrokeCap.Round)
                badge(text.measure(label, TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.Black)), b + Offset(8f, -10f), c)
            }
            marks.startFinish?.let { line(it, Color.White, "S/F") }
            marks.sectors.forEachIndexed { k, l -> line(l, RaceColors.Amber, "S${k + 1}") }
            for (j in marks.jumps) { val c = ll(j, this.size); drawCircle(Color.Black, 10f, c); drawCircle(RaceColors.Cyan, 7f, c) }
            for ((n, q) in marks.corners) {
                val c = ll(q, this.size)
                drawCircle(RaceColors.Amber, 4f, c)
                badge(text.measure("T$n", TextStyle(fontSize = 10.sp, fontWeight = FontWeight.Bold, color = Color.Black)), c + Offset(8f, -22f), RaceColors.Amber)
            }
        }
        if (onPick != null) Text("Tap the line where it goes", style = MaterialTheme.typography.labelMedium, color = Color.Black,
            modifier = Modifier.align(Alignment.TopCenter).padding(8.dp).background(RaceColors.Amber, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp))
    }
}

private fun DrawScope.badge(layout: androidx.compose.ui.text.TextLayoutResult, at: Offset, bg: Color) {
    drawRoundRect(bg, at - Offset(4f, 2f), Size(layout.size.width + 8f, layout.size.height + 4f), androidx.compose.ui.geometry.CornerRadius(6f))
    drawText(layout, topLeft = at)
}
