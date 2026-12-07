package com.raceride.app.ui.record

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raceride.app.domain.LiveTelemetry
import com.raceride.app.domain.VehicleType
import com.raceride.app.ui.components.Stat
import com.raceride.app.ui.format.Fmt
import com.raceride.app.ui.theme.NumberStyle
import com.raceride.app.ui.theme.RaceColors
import java.util.Locale
import kotlin.math.abs

/**
 * Lap timer while recording: time into the current lap, the gap to the best lap at the same point,
 * last and best lap. Without a start/finish line it offers to set one where the phone is now.
 * Dirt bike adds the jump count.
 */
@Composable
fun LiveTimingCard(type: VehicleType, live: LiveTelemetry, onSetLine: () -> Unit) {
    Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
        Column(Modifier.padding(16.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            if (live.hasTiming) {
                Row(verticalAlignment = Alignment.Bottom) {
                    Column(Modifier.weight(1f)) {
                        Text(if (live.currentLapNs == null) "Cross the line to start a lap" else "Lap ${live.lapCount + 1}",
                            style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
                        Text(live.currentLapNs?.let { Fmt.lap(it).dropLast(2) } ?: "--", style = NumberStyle.copy(fontSize = 44.sp))
                    }
                    live.deltaNs?.let { d -> DeltaChip(d) }
                }
                Row {
                    Stat("Last lap", live.lastLapNs?.let(Fmt::lap) ?: "--", Modifier.weight(1f),
                        color = if (live.lastLapIsBest) RaceColors.Green else Color.Unspecified)
                    Stat("Best lap", live.bestLapNs?.let(Fmt::lap) ?: "--", Modifier.weight(1f), color = RaceColors.Green)
                }
                live.trackName?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
            } else {
                Text(
                    if (type == VehicleType.KARTING) "No start/finish line for this track yet. Stop on the line (or ride over it) and set it here: laps are timed from the next crossing, and the line is saved for next time."
                    else "Lap timing is optional. Set a start/finish line here to time laps on a loop.",
                    style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (type == VehicleType.DIRTBIKE) Row {
                Stat("Jumps", live.jumpCount.toString(), Modifier.weight(1f))
                Stat("Last airtime", live.lastJumpAirNs?.let { String.format(Locale.US, "%.2f s", it / 1e9) } ?: "--", Modifier.weight(1f))
            }
            OutlinedButton(onClick = onSetLine, enabled = live.hasFix, modifier = Modifier.fillMaxWidth()) {
                Text(if (live.hasTiming) "Move start/finish here" else "Set start/finish here")
            }
        }
    }
}

@Composable
private fun DeltaChip(deltaNs: Long) {
    val s = deltaNs / 1e9
    val color = when {
        abs(s) < 0.05 -> MaterialTheme.colorScheme.onSurface
        s < 0 -> RaceColors.Green
        else -> RaceColors.Red
    }
    Column(horizontalAlignment = Alignment.End) {
        Text("vs best", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant)
        Text(String.format(Locale.US, "%+.2f", s), style = NumberStyle.copy(fontSize = 32.sp), color = color)
    }
}
