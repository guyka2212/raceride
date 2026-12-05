package com.raceride.desktop.ui.charts

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onSizeChanged
import com.raceride.desktop.ui.format.Fmt
import com.raceride.desktop.ui.theme.RaceColors
import com.raceride.shared.analysis.Downsample

/** A filled area chart of [y] against [x] (e.g. altitude against distance), downsampled with LTTB. */
@Composable
fun ProfileChart(x: DoubleArray, y: FloatArray, color: Color, xLabel: (Double) -> String, yLabel: (Double) -> String, modifier: Modifier = Modifier) {
    var width by remember { mutableIntStateOf(0) }
    val runs = remember(y, width) { Downsample.finiteRuns(y).map { r ->
        Downsample.lttb(r.first, r.last + 1, maxOf(width * 2, 50) * (r.last - r.first + 1) / y.size.coerceAtLeast(1) + 3, { x[it] }, { y[it].toDouble() })
    } }
    val lo = remember(y) { y.filter { !it.isNaN() }.minOrNull() ?: 0f }
    val hi = remember(y) { y.filter { !it.isNaN() }.maxOrNull() ?: 1f }
    val x0 = x.firstOrNull() ?: 0.0
    val x1 = (x.lastOrNull() ?: 1.0).coerceAtLeast(x0 + 1e-9)
    Box(modifier.onSizeChanged { width = it.width }) {
        Canvas(Modifier.fillMaxSize()) {
            val pad = maxOf((hi - lo) * 0.15f, 1f)
            val yLo = lo - pad; val yHi = hi + pad
            fun px(v: Double) = ((v - x0) / (x1 - x0) * size.width).toFloat()
            fun py(v: Float) = size.height - (v - yLo) / (yHi - yLo) * size.height
            for (run in runs) {
                if (run.isEmpty()) continue
                val line = Path(); val area = Path()
                run.forEachIndexed { k, i ->
                    val p = Offset(px(x[i]), py(y[i]))
                    if (k == 0) { line.moveTo(p.x, p.y); area.moveTo(p.x, size.height); area.lineTo(p.x, p.y) } else { line.lineTo(p.x, p.y); area.lineTo(p.x, p.y) }
                }
                area.lineTo(px(x[run.last()]), size.height); area.close()
                drawPath(area, Brush.verticalGradient(listOf(color.copy(alpha = 0.35f), color.copy(alpha = 0.02f))))
                drawPath(line, color, style = Stroke(2f))
            }
            drawLine(RaceColors.Outline, Offset(0f, size.height - 0.5f), Offset(size.width, size.height - 0.5f))
        }
        Text("${yLabel(hi.toDouble())} max · ${yLabel(lo.toDouble())} min", style = MaterialTheme.typography.labelSmall, color = RaceColors.Muted, modifier = Modifier.align(Alignment.TopStart))
        Text(xLabel(x1), style = MaterialTheme.typography.labelSmall, color = RaceColors.Muted, modifier = Modifier.align(Alignment.BottomEnd))
    }
}

/** Helper for the common case: altitude against distance. */
object Profiles {
    fun distanceLabel(m: Double) = Fmt.distance(m)
    fun metersLabel(m: Double) = Fmt.meters(m)
}
