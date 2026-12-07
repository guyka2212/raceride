package com.raceride.desktop.ui.session

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.dp
import com.raceride.desktop.domain.AnalysisController
import com.raceride.desktop.domain.LineTool
import com.raceride.desktop.ui.format.Fmt
import com.raceride.desktop.ui.map.MapOverlay
import com.raceride.desktop.ui.theme.RaceColors
import com.raceride.shared.format.LatLon

/** Buttons over the map for placing the start/finish and sector lines, and saving them into the file. */
@Composable
fun TimingToolbar(ac: AnalysisController, modifier: Modifier = Modifier) {
    val t = ac.timing
    val a = ac.analysis
    Column(
        modifier.background(Color.Black.copy(alpha = 0.62f), RoundedCornerShape(10.dp)).padding(8.dp).widthIn(max = 460.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(2.dp)) {
            ToolButton(if (t.startFinish == null) "Set start/finish" else "Move start/finish", ac.tool == LineTool.START_FINISH) { ac.toggle(LineTool.START_FINISH) }
            if (t.startFinish != null) ToolButton("Add sector line", ac.tool == LineTool.SECTOR) { ac.toggle(LineTool.SECTOR) }
            if (t.sectors.isNotEmpty()) Small("Remove last sector", ac::removeLastSector)
            if (t.startFinish != null) Small("Clear", ac::clear)
        }
        when {
            ac.tool != null -> Hint("Click the track where the ${if (ac.tool == LineTool.SECTOR) "sector" else "start/finish"} line goes. It is placed across the direction of travel.")
            a != null && a.laps.isNotEmpty() -> Hint("${a.laps.size} lap${if (a.laps.size == 1) "" else "s"} · best ${Fmt.lapTime(a.bestLap?.lap?.lapNs)}")
        }
        ac.message?.let { Hint(it, RaceColors.Amber) }
        if (ac.dirty) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
            Button(onClick = { ac.save() }, contentPadding = PaddingValues(horizontal = 12.dp), modifier = Modifier.height(30.dp),
                colors = ButtonDefaults.buttonColors(containerColor = RaceColors.Orange)) { Text("Save lines to file") }
            Small("Undo changes", ac::revert)
        }
    }
}

@Composable
private fun ToolButton(text: String, active: Boolean, onClick: () -> Unit) {
    TextButton(
        onClick, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(30.dp)
            .background(if (active) RaceColors.Orange.copy(alpha = 0.3f) else Color.Transparent, RoundedCornerShape(8.dp)),
    ) { Text(text, color = if (active) RaceColors.Orange else Color.White) }
}

@Composable
private fun Small(text: String, onClick: () -> Unit) =
    TextButton(onClick, contentPadding = PaddingValues(horizontal = 8.dp), modifier = Modifier.height(30.dp)) { Text(text, color = RaceColors.Muted) }

@Composable
private fun Hint(text: String, color: Color = Color.White.copy(alpha = 0.85f)) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)

/** What the map draws for the current analysis. */
fun overlayOf(ac: AnalysisController): MapOverlay {
    val a = ac.analysis
    val tl = ac.session.timeline
    return MapOverlay(
        startFinish = ac.timing.startFinish,
        sectors = ac.timing.sectors,
        corners = a?.corners?.map { it.n to LatLon(it.apexLat, it.apexLon) }.orEmpty(),
        jumps = a?.jumps?.mapNotNull { j ->
            val i = tl.indexAt(j.takeoffNs + j.airNs / 2)
            if (tl.lat[i].isNaN()) null else LatLon(tl.lat[i], tl.lon[i])
        }.orEmpty(),
    )
}
