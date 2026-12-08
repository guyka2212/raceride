package com.raceride.desktop.ui.session.analysis

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raceride.desktop.ui.components.Panel
import com.raceride.desktop.ui.format.Fmt
import com.raceride.desktop.ui.theme.RaceColors
import com.raceride.shared.analysis.SessionAnalysis
import kotlin.math.abs
import kotlin.math.roundToInt

/**
 * Corners found from the change of heading along the GPS line, numbered as on the map. With laps the
 * figures are from the best lap and the slowest/fastest apex over all laps is shown next to them.
 */
@Composable
fun CornersPanel(a: SessionAnalysis, modifier: Modifier = Modifier) {
    val ref = a.referenceLap
    Panel(modifier, title = if (ref != null) "Corners (best lap ${ref.lap.n})" else "Corners", pngName = "corners") {
        if (a.corners.isEmpty()) {
            Text("No clear corners found (the GPS line is too straight or too noisy).", color = RaceColors.Muted)
            return@Panel
        }
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(vertical = 4.dp)) {
                H("Corner", 70.dp); H("Turn", 90.dp); H("Entry", 80.dp); H("Apex (min)", 90.dp); H("Exit", 80.dp); H("Max lateral", 110.dp)
                if (a.laps.size > 1) H("Apex range, all laps", 170.dp)
            }
            a.corners.forEachIndexed { k, c ->
                val st = ref?.corners?.getOrNull(k) ?: c.stats
                Row(Modifier.padding(vertical = 3.dp)) {
                    C("T${c.n}", 70.dp, RaceColors.Amber)
                    C("${if (c.left) "Left" else "Right"} ${abs(c.angleDeg).roundToInt()}°", 90.dp)
                    C(Fmt.speed(st.entryMps), 80.dp)
                    C(Fmt.speed(st.minMps), 90.dp, RaceColors.Orange)
                    C(Fmt.speed(st.exitMps), 80.dp)
                    C(Fmt.gForce(st.maxLatG), 110.dp)
                    if (a.laps.size > 1) {
                        val apexes = a.laps.mapNotNull { it.corners.getOrNull(k)?.minMps }
                        C(if (apexes.isEmpty()) "--" else "${Fmt.speedValue(apexes.min())}–${Fmt.speed(apexes.max())}", 170.dp, RaceColors.Muted)
                    }
                }
            }
        }
        Text(
            "Entry and exit are the speeds where the heading starts and stops changing; the apex is the slowest point between them. " +
                "Lateral g needs a calibrated mount.",
            style = MaterialTheme.typography.bodySmall, color = RaceColors.Muted,
        )
    }
}

@Composable
private fun H(t: String, w: Dp) = Text(t.uppercase(), Modifier.width(w), style = MaterialTheme.typography.labelSmall, color = RaceColors.Muted)

@Composable
private fun C(t: String, w: Dp, color: Color = RaceColors.Text) = Text(t, Modifier.width(w), style = MaterialTheme.typography.bodyMedium, color = color)
