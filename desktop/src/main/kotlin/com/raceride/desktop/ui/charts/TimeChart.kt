package com.raceride.desktop.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.ExperimentalComposeUiApi
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.isPrimaryPressed
import androidx.compose.ui.input.pointer.onPointerEvent
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.unit.dp
import com.raceride.desktop.ui.theme.RaceColors
import com.raceride.shared.analysis.Downsample
import com.raceride.shared.analysis.SessionTimeline
import kotlin.math.abs

/** One channel to plot against time. [format] renders a value for the readout. */
class ChartSeries(
    val label: String,
    val values: FloatArray,
    val color: Color,
    val format: (Double) -> String,
    /** Charts of signed quantities (g, lean) draw a zero line and use a range symmetric around it. */
    val symmetric: Boolean = false,
)

/**
 * A channel strip. The line is downsampled with LTTB to ~2 points per pixel for the visible window,
 * so 100k+ samples stay smooth. Moving the mouse previews a moment, clicking or dragging seeks.
 */
@OptIn(ExperimentalComposeUiApi::class)
@Composable
fun TimeChart(
    series: ChartSeries,
    timeline: SessionTimeline,
    window: ChartWindow,
    cursorNs: () -> Long,
    markersNs: List<Long>,
    onPreview: (Long?) -> Unit,
    onSeek: (Long) -> Unit,
    modifier: Modifier = Modifier,
) {
    var widthPx by remember { mutableIntStateOf(0) }
    val from = timeline.indexAt(window.fromNs)
    val to = (timeline.indexAt(window.toNs) + 1).coerceAtMost(timeline.size)

    val runs = remember(series, from, to, widthPx) { Downsample.forChart(series.values, from, to, maxOf(widthPx * 2, 50)) }
    val range = remember(series, from, to) { yRange(series, from, to) }

    Box(
        modifier
            .onSizeChanged { widthPx = it.width }
            .onPointerEvent(PointerEventType.Move) { e ->
                val p = e.changes.first()
                val t = window.timeAt(p.position.x, size.width.toFloat())
                if (e.buttons.isPrimaryPressed) onSeek(t) else onPreview(t)
            }
            .onPointerEvent(PointerEventType.Press) { e -> onSeek(window.timeAt(e.changes.first().position.x, size.width.toFloat())) }
            .onPointerEvent(PointerEventType.Exit) { onPreview(null) }
            .onPointerEvent(PointerEventType.Scroll) { e ->
                val c = e.changes.first()
                window.zoom(if (c.scrollDelta.y > 0) 1.25 else 0.8, window.timeAt(c.position.x, size.width.toFloat()))
            },
    ) {
        Canvas(Modifier.fillMaxSize()) {
            val (lo, hi) = range
            fun y(v: Float) = size.height - ((v - lo) / (hi - lo) * size.height).toFloat()
            // grid
            drawLine(RaceColors.Outline, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f))
            if (series.symmetric || (lo < 0 && hi > 0)) drawLine(Color.White.copy(alpha = 0.18f), Offset(0f, y(0f)), Offset(size.width, y(0f)),
                pathEffect = PathEffect.dashPathEffect(floatArrayOf(6f, 6f)))
            for (m in markersNs) if (m in window.fromNs..window.toNs) {
                val x = window.xOf(m, size.width)
                drawLine(RaceColors.Amber.copy(alpha = 0.5f), Offset(x, 0f), Offset(x, size.height))
            }
            // line
            val path = Path()
            for (run in runs) {
                run.forEachIndexed { k, i ->
                    val x = window.xOf(timeline.timeNs(i), size.width); val yy = y(series.values[i])
                    if (k == 0) path.moveTo(x, yy) else path.lineTo(x, yy)
                }
            }
            drawPath(path, series.color, style = Stroke(width = 1.6f))
        }
        // cursor + readout: redrawn every frame during playback without recomputing the line
        Canvas(Modifier.fillMaxSize()) {
            val t = cursorNs()
            if (t in window.fromNs..window.toNs) {
                val x = window.xOf(t, size.width)
                drawLine(Color.White.copy(alpha = 0.8f), Offset(x, 0f), Offset(x, size.height), strokeWidth = 1.2f)
            }
        }
        Readout(series, timeline, cursorNs, Modifier.align(Alignment.TopStart).padding(start = 6.dp, top = 2.dp))
    }
}

@Composable
private fun Readout(series: ChartSeries, timeline: SessionTimeline, cursorNs: () -> Long, modifier: Modifier) {
    val v = timeline.interpolate(series.values, cursorNs())
    Text(
        "${series.label}  ${series.format(v)}", color = series.color, style = MaterialTheme.typography.labelMedium,
        modifier = modifier.background(RaceColors.Surface.copy(alpha = 0.85f), RoundedCornerShape(4.dp)).padding(horizontal = 4.dp),
    )
}

private fun yRange(s: ChartSeries, from: Int, to: Int): Pair<Float, Float> {
    var lo = Float.MAX_VALUE; var hi = -Float.MAX_VALUE
    for (i in from until to) { val v = s.values[i]; if (!v.isNaN()) { if (v < lo) lo = v; if (v > hi) hi = v } }
    if (lo > hi) return 0f to 1f
    if (s.symmetric) { val m = maxOf(abs(lo), abs(hi), 0.2f) * 1.1f; return -m to m }
    val pad = maxOf((hi - lo) * 0.08f, 0.5f)
    return (lo - pad) to (hi + pad)
}
