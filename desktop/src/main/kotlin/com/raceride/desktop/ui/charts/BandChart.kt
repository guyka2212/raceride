package com.raceride.desktop.ui.charts

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.raceride.desktop.ui.format.Fmt
import com.raceride.desktop.ui.theme.RaceColors
import com.raceride.shared.analysis.Bands
import java.util.Locale
import kotlin.math.roundToInt

/**
 * Time spent per band as horizontal bars: "40–60 km/h  ███████  1:12 · 31%".
 * [unit] is appended to the band labels; [colorOf] gives each band its colour.
 */
@Composable
fun BandChart(bands: Bands, unit: String, colorOf: (Int) -> Color, modifier: Modifier = Modifier) {
    val maxNs = bands.timeNs.maxOrNull()?.coerceAtLeast(1) ?: 1
    Column(modifier, verticalArrangement = Arrangement.spacedBy(6.dp)) {
        for (k in bands.edges.indices) {
            val sep = if (unit == "°") "" else " "
            val label = if (k == bands.edges.lastIndex) "${bands.edges[k].roundToInt()}+$sep$unit"
            else "${bands.edges[k].roundToInt()}–${bands.edges[k + 1].roundToInt()}$sep$unit"
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Text(label, style = MaterialTheme.typography.bodySmall, color = RaceColors.Muted, modifier = Modifier.width(96.dp), textAlign = TextAlign.End)
                Box(Modifier.weight(1f).height(16.dp)) {
                    val f = bands.timeNs[k].toFloat() / maxNs
                    if (f > 0) Box(Modifier.fillMaxHeight().fillMaxWidth(f).background(colorOf(k), RoundedCornerShape(4.dp)))
                }
                Text(
                    "${Fmt.duration(bands.timeNs[k])} · ${String.format(Locale.US, "%.0f%%", bands.fraction(k) * 100)}",
                    style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(96.dp),
                )
            }
        }
    }
}
