package com.raceride.desktop.ui.session.analysis

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.raceride.desktop.ui.charts.ProfileChart
import com.raceride.desktop.ui.components.Panel
import com.raceride.desktop.ui.components.Stat
import com.raceride.desktop.ui.format.Fmt
import com.raceride.desktop.ui.theme.RaceColors
import com.raceride.shared.analysis.SessionAnalysis
import com.raceride.shared.analysis.jumps.Jump
import com.raceride.shared.analysis.jumps.Roughness
import java.util.Locale

/** Jump list: take-off time, airtime, estimated height and landing force. Click a jump to replay it. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun JumpsPanel(a: SessionAnalysis, onOpenJump: (Jump) -> Unit, modifier: Modifier = Modifier) {
    Panel(modifier, title = "Jumps", pngName = "jumps") {
        if (a.jumps.isEmpty()) {
            Text("No jumps found (no free fall of at least 0.2 s while moving).", color = RaceColors.Muted)
            return@Panel
        }
        FlowRow(horizontalArrangement = Arrangement.spacedBy(36.dp)) {
            Stat("Jumps", a.jumps.size.toString())
            Stat("Longest airtime", Fmt.seconds(a.jumps.maxOf { it.airNs }), valueColor = RaceColors.Cyan)
            Stat("Hardest landing", Fmt.gForce(a.jumps.maxOf { it.landingG }))
        }
        Column(Modifier.fillMaxWidth()) {
            Row(Modifier.padding(vertical = 4.dp)) { H("#", 40.dp); H("Time", 80.dp); H("Airtime", 80.dp); H("Height (est.)", 100.dp); H("Landing", 80.dp) }
            for (j in a.jumps) {
                Row(Modifier.fillMaxWidth().clickable { onOpenJump(j) }.padding(vertical = 3.dp)) {
                    C(j.n.toString(), 40.dp, RaceColors.Muted)
                    C(Fmt.clock(j.takeoffNs), 80.dp)
                    C(Fmt.seconds(j.airNs), 80.dp, RaceColors.Cyan)
                    C(String.format(Locale.US, "%.1f m", j.heightM), 100.dp)
                    C(Fmt.gForce(j.landingG), 80.dp, if (j.landingG >= 4) RaceColors.Red else RaceColors.Text)
                }
            }
        }
        Text(
            "Airtime is measured from the accelerometer (free fall reads close to 0 g). Height assumes landing at the take-off level " +
                "(h = g·t²/8): a step-down makes it read too high, an up-ramp too low. Landing g is the peak the phone felt, which depends on how it is mounted.",
            style = MaterialTheme.typography.bodySmall, color = RaceColors.Muted,
        )
    }
}

/** Vertical vibration per second while riding (jumps left out), as a chart over the session. */
@Composable
fun RoughnessPanel(r: Roughness, modifier: Modifier = Modifier) {
    val x = remember(r) { DoubleArray(r.values.size) { it * r.stepNs / 1e9 } }
    Panel(modifier, title = "Roughness over time", pngName = "roughness") {
        Text(
            "Score ${String.format(Locale.US, "%.2f g", r.score)} · standard deviation of vertical acceleration per second, while moving. Higher = bumpier ground (or a looser mount).",
            style = MaterialTheme.typography.bodySmall, color = RaceColors.Muted,
        )
        ProfileChart(x, r.values, RaceColors.Violet, { Fmt.duration((it * 1e9).toLong()) }, { String.format(Locale.US, "%.2f g", it) }, Modifier.fillMaxWidth().height(140.dp))
    }
}

@Composable
private fun H(t: String, w: Dp) = Text(t.uppercase(), Modifier.width(w), style = MaterialTheme.typography.labelSmall, color = RaceColors.Muted)

@Composable
private fun C(t: String, w: Dp, color: Color = RaceColors.Text) = Text(t, Modifier.width(w), style = MaterialTheme.typography.bodyMedium, color = color)
