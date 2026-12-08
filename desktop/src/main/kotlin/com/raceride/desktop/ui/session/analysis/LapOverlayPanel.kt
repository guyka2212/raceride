package com.raceride.desktop.ui.session.analysis

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.raceride.desktop.ui.charts.LapOverlayChart
import com.raceride.desktop.ui.components.Panel
import com.raceride.desktop.ui.format.Fmt
import com.raceride.desktop.ui.theme.RaceColors
import com.raceride.shared.analysis.SessionAnalysis
import com.raceride.shared.analysis.SessionTimeline

private val ColorA = RaceColors.Green
private val ColorB = RaceColors.Cyan

/** Two laps on top of each other: speed against distance and the running gap. Defaults to best vs. second best. */
@Composable
fun LapOverlayPanel(a: SessionAnalysis, tl: SessionTimeline, modifier: Modifier = Modifier) {
    if (a.laps.size < 2) return
    val byTime = remember(a) { a.laps.sortedBy { it.lap.lapNs } }
    var lapA by remember(a) { mutableStateOf(byTime[0].lap.n) }
    var lapB by remember(a) { mutableStateOf(byTime[1].lap.n) }
    val traceA = remember(a, lapA) { a.trace(tl, lapA) }
    val traceB = remember(a, lapB) { a.trace(tl, lapB) }
    Panel(modifier, title = "Lap comparison (speed over distance)", pngName = "lap comparison") {
        LapPicker("Reference", ColorA, a, lapA) { lapA = it }
        LapPicker("Compare", ColorB, a, lapB) { lapB = it }
        if (traceA != null && traceB != null) LapOverlayChart(traceA, traceB, ColorA, ColorB, Modifier.fillMaxWidth())
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LapPicker(label: String, color: Color, a: SessionAnalysis, selected: Int, onPick: (Int) -> Unit) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Text(label, style = MaterialTheme.typography.bodyMedium, color = RaceColors.Muted)
        FlowRow(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            for (s in a.laps) {
                FilterChip(
                    selected = s.lap.n == selected, onClick = { onPick(s.lap.n) },
                    label = { Text("${s.lap.n} · ${Fmt.lapTime(s.lap.lapNs)}") },
                    colors = FilterChipDefaults.filterChipColors(selectedContainerColor = color.copy(alpha = 0.25f)),
                )
            }
        }
    }
}
