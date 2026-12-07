package com.raceride.desktop.ui.map

import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.DrawScope
import androidx.compose.ui.text.TextMeasurer
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.drawText
import androidx.compose.ui.unit.sp
import com.raceride.desktop.ui.theme.RaceColors
import com.raceride.shared.format.LatLon
import com.raceride.shared.format.TimingLine

/** Things drawn on top of the driving line: timing lines, numbered corners and jump spots. */
data class MapOverlay(
    val startFinish: TimingLine? = null,
    val sectors: List<TimingLine> = emptyList(),
    /** Corner number and its apex. */
    val corners: List<Pair<Int, LatLon>> = emptyList(),
    val jumps: List<LatLon> = emptyList(),
) {
    val isEmpty: Boolean get() = startFinish == null && sectors.isEmpty() && corners.isEmpty() && jumps.isEmpty()
}

private val LabelStyle = TextStyle(fontSize = 11.sp, fontWeight = FontWeight.Bold, color = Color.White)

internal fun DrawScope.drawOverlay(o: MapOverlay, vp: MapViewport, text: TextMeasurer) {
    fun screen(p: LatLon) = vp.toScreen(Mercator.x(p.lon), Mercator.y(p.lat))

    fun line(l: TimingLine, color: Color, label: String) {
        val a = screen(l.a); val b = screen(l.b)
        drawLine(Color.Black.copy(alpha = 0.6f), a, b, strokeWidth = 7f, cap = StrokeCap.Round)
        drawLine(color, a, b, strokeWidth = 4f, cap = StrokeCap.Round)
        badge(text, label, Offset(b.x + 6, b.y - 8), color)
    }
    o.startFinish?.let { line(it, Color.White, "S/F") }
    o.sectors.forEachIndexed { k, l -> line(l, RaceColors.Amber, "S${k + 1}") }

    for (p in o.jumps) {
        val c = screen(p)
        drawCircle(Color.Black.copy(alpha = 0.6f), 8f, c)
        drawCircle(RaceColors.Cyan, 6f, c)
    }
    for ((n, p) in o.corners) {
        val c = screen(p)
        badge(text, "T$n", Offset(c.x + 8, c.y - 18), RaceColors.Amber.copy(alpha = 0.9f), dark = true)
        drawCircle(RaceColors.Amber, 3.5f, c)
    }
}

private fun DrawScope.badge(text: TextMeasurer, s: String, at: Offset, color: Color, dark: Boolean = false) {
    val layout = text.measure(s, LabelStyle.copy(color = if (dark) Color.Black else Color.White))
    val pad = 4f
    val bg = if (dark) color else Color.Black.copy(alpha = 0.7f)
    drawRoundRect(bg, Offset(at.x - pad, at.y - 1), Size(layout.size.width + pad * 2, layout.size.height + 2f),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(5f, 5f))
    if (!dark) drawRoundRect(color, Offset(at.x - pad, at.y - 1), Size(layout.size.width + pad * 2, layout.size.height + 2f),
        cornerRadius = androidx.compose.ui.geometry.CornerRadius(5f, 5f), style = androidx.compose.ui.graphics.drawscope.Stroke(1.2f))
    drawText(layout, topLeft = at)
}
