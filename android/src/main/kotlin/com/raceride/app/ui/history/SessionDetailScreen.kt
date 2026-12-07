package com.raceride.app.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raceride.app.ui.components.Stat
import com.raceride.app.ui.format.Fmt
import com.raceride.app.ui.history.detail.BandBars
import com.raceride.app.ui.history.detail.DetailData
import com.raceride.app.ui.history.detail.DetailUi
import com.raceride.app.ui.history.detail.JumpList
import com.raceride.app.ui.history.detail.LapTable
import com.raceride.app.ui.history.detail.LineTool
import com.raceride.app.ui.history.detail.MapMarks
import com.raceride.app.ui.history.detail.Section
import com.raceride.app.ui.history.detail.SessionDetailViewModel
import com.raceride.app.ui.history.detail.SpeedGraph
import com.raceride.app.ui.history.detail.SpeedMap
import com.raceride.app.ui.history.detail.speedColor
import com.raceride.app.ui.theme.RaceColors
import com.raceride.shared.format.LatLon
import org.koin.androidx.compose.koinViewModel
import org.koin.core.parameter.parametersOf

/** Session detail: speed map with timing lines, corners and jumps, summary, laps or jumps, speed graph, bands. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionDetailScreen(id: String, onBack: () -> Unit, vm: SessionDetailViewModel = koinViewModel(key = "detail-$id") { parametersOf(id) }) {
    val ui by vm.ui.collectAsState()
    val d = ui.data
    Scaffold(topBar = {
        TopAppBar(
            title = { Text(d?.let { it.file.metadata.user.title ?: it.file.metadata.track.name } ?: "Session") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        )
    }) { padding ->
        Column(Modifier.padding(padding).padding(horizontal = 16.dp).fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            when {
                ui.loading -> CircularProgressIndicator(Modifier.padding(24.dp))
                d == null -> Text("This file could not be read.")
                else -> Content(d, ui, vm)
            }
        }
    }
}

@Composable
private fun Content(d: DetailData, ui: DetailUi, vm: SessionDetailViewModel) {
    val m = d.file.metadata
    val a = ui.analysis
    Text("${if (d.isKarting) "Karting" else "Dirt bike"} · ${m.vehicle.name ?: "no vehicle"}", color = MaterialTheme.colorScheme.onSurfaceVariant)

    val marks = MapMarks(
        startFinish = ui.timing.startFinish, sectors = ui.timing.sectors,
        corners = a?.corners?.map { it.n to LatLon(it.apexLat, it.apexLon) }.orEmpty(),
        jumps = a?.jumps?.mapNotNull { j ->
            val i = d.timeline.indexAt(j.takeoffNs + j.airNs / 2)
            if (d.timeline.lat[i].isNaN()) null else LatLon(d.timeline.lat[i], d.timeline.lon[i])
        }.orEmpty(),
    )
    SpeedMap(d.timeline, d.maxSpeedMps, marks, if (ui.tool != null) vm::placeAt else null, Modifier.fillMaxWidth().height(320.dp))
    if (d.timeline.hasPosition) LineTools(ui, vm)

    Summary(d)

    if (a != null && a.laps.isNotEmpty()) Section("Laps") { LapTable(a) }
    if (!d.isKarting && a != null) Section("Jumps") { JumpList(a) }

    Section("Speed") { SpeedGraph(d.timeline, d.maxSpeedMps, Modifier.fillMaxWidth()) }
    Section("Time per speed band") {
        val n = d.speedBands.edges.size
        BandBars(d.speedBands, "km/h") { speedColor(it / (n - 1f).coerceAtLeast(1f)) }
    }
    d.leanBands?.let { lb -> Section("Lean angle") { BandBars(lb, "°") { RaceColors.Cyan.copy(alpha = 0.4f + 0.6f * it / (lb.edges.size - 1f)) } } }

    if (d.file.diagnostics.damaged) Text(
        "This file was damaged (battery died or storage error). Everything readable was recovered" + (if (d.file.diagnostics.truncated) "; the end was cut off." else "."),
        color = RaceColors.Amber,
    )
    Text("${d.file.channels.size} channels · ${d.file.events.size} events", style = MaterialTheme.typography.bodySmall, color = RaceColors.Muted, modifier = Modifier.padding(bottom = 24.dp))
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun LineTools(ui: DetailUi, vm: SessionDetailViewModel) {
    val t = ui.timing
    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        FilterChip(ui.tool == LineTool.START_FINISH, { vm.toggleTool(LineTool.START_FINISH) }, { Text(if (t.startFinish == null) "Set start/finish" else "Move start/finish") })
        if (t.startFinish != null) FilterChip(ui.tool == LineTool.SECTOR, { vm.toggleTool(LineTool.SECTOR) }, { Text("Add sector") })
        if (t.sectors.isNotEmpty()) TextButton(onClick = vm::removeLastSector) { Text("Remove sector") }
        if (t.startFinish != null) TextButton(onClick = vm::clearLines) { Text("Clear") }
    }
    ui.analysis?.takeIf { it.laps.isNotEmpty() }?.let { a ->
        Text("${a.laps.size} lap${if (a.laps.size == 1) "" else "s"} · best ${Fmt.lap(a.bestLap!!.lap.lapNs)}", style = MaterialTheme.typography.bodyMedium)
    }
    ui.message?.let { Text(it, color = RaceColors.Amber, style = MaterialTheme.typography.bodySmall) }
    if (ui.dirty) Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        Button(onClick = vm::save) { Text("Save lines") }
        TextButton(onClick = vm::revert) { Text("Undo") }
    }
}

@Composable
private fun Summary(d: DetailData) {
    val s = d.summary
    Section("Summary") {
        Row {
            Stat("Duration", Fmt.duration(d.file.durationNs), Modifier.weight(1f))
            Stat("Distance", s.distanceM?.let { Fmt.distance(it) } ?: "--", Modifier.weight(1f))
        }
        Row {
            Stat("Top speed", s.maxSpeedMps?.let { Fmt.speed(it) } ?: "--", Modifier.weight(1f))
            Stat("Avg speed", s.avgSpeedMps?.let { Fmt.speed(it) } ?: "--", Modifier.weight(1f))
        }
        Row {
            Stat("Max brake", s.maxBrakeG?.let { Fmt.gForce(it) } ?: "--", Modifier.weight(1f), size = 20.sp)
            Stat("Max accel", s.maxAccelG?.let { Fmt.gForce(it) } ?: "--", Modifier.weight(1f), size = 20.sp)
            Stat("Max lateral", s.maxLatG?.let { Fmt.gForce(it) } ?: "--", Modifier.weight(1f), size = 20.sp)
        }
        Row {
            Stat("Climb", s.elevGainM?.let { "${it.toInt()} m" } ?: "--", Modifier.weight(1f), size = 20.sp)
            Stat("Descent", s.elevLossM?.let { "${it.toInt()} m" } ?: "--", Modifier.weight(1f), size = 20.sp)
        }
    }
}
