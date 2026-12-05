package com.raceride.desktop.ui.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material3.FilledIconButton
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raceride.desktop.domain.PlaybackController
import com.raceride.desktop.ui.format.Fmt
import com.raceride.desktop.ui.theme.NumberStyle
import com.raceride.desktop.ui.theme.RaceColors

/** Play/pause, position slider, clock and playback speed (×0.25 to ×16). */
@Composable
fun TransportBar(p: PlaybackController, modifier: Modifier = Modifier) {
    Row(modifier, verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        FilledIconButton(onClick = p::togglePlay) {
            if (p.playing) Text("❚❚", style = MaterialTheme.typography.labelLarge) else Icon(Icons.Filled.PlayArrow, "Play")
        }
        Text("${Fmt.clock(p.positionNs - p.startNs)} / ${Fmt.duration(p.durationNs)}", style = NumberStyle, modifier = Modifier.width(150.dp))
        Slider(
            value = p.fraction, onValueChange = { p.seekFraction(it) }, modifier = Modifier.weight(1f),
            colors = SliderDefaults.colors(thumbColor = RaceColors.Orange, activeTrackColor = RaceColors.Orange, inactiveTrackColor = RaceColors.SurfaceHigh),
        )
        Row(horizontalArrangement = Arrangement.spacedBy(0.dp)) {
            PlaybackController.RATES.forEach { r ->
                val label = if (r < 1) "×$r" else "×${r.toInt()}"
                TextButton(onClick = { p.selectRate(r) }) {
                    Text(label, color = if (p.rate == r) RaceColors.Orange else RaceColors.Muted, style = MaterialTheme.typography.labelLarge)
                }
            }
        }
    }
}
