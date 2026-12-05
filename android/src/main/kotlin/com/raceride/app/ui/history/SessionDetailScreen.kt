package com.raceride.app.ui.history

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raceride.app.data.repo.SessionRepository
import com.raceride.app.ui.components.Stat
import com.raceride.app.ui.format.Fmt
import com.raceride.app.ui.theme.RaceColors
import com.raceride.shared.format.RrdfFile
import org.koin.compose.koinInject

/** Basic detail view. The map, speed graph, lap table and jump list come with the analysis phases. */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SessionDetailScreen(id: String, onBack: () -> Unit, repository: SessionRepository = koinInject()) {
    var file by remember { mutableStateOf<RrdfFile?>(null) }
    var loaded by remember { mutableStateOf(false) }
    LaunchedEffect(id) { file = repository.load(id); loaded = true }

    Scaffold(topBar = {
        TopAppBar(
            title = { Text(file?.let { it.metadata.user.title ?: it.metadata.track.name } ?: "Session") },
            navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
        )
    }) { padding ->
        Column(Modifier.padding(padding).padding(16.dp).fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
            val f = file
            if (!loaded) { CircularProgressIndicator(); return@Column }
            if (f == null) { Text("This file could not be read."); return@Column }
            val m = f.metadata
            val s = m.summary
            Text("${m.type.replaceFirstChar { it.uppercase() }} · ${m.vehicle.name ?: "no vehicle"}", color = MaterialTheme.colorScheme.onSurfaceVariant)
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row {
                        Stat("Duration", Fmt.duration(f.durationNs), Modifier.weight(1f))
                        Stat("Distance", s?.distanceM?.let { Fmt.distance(it) } ?: "--", Modifier.weight(1f))
                    }
                    Row {
                        Stat("Top speed", s?.maxSpeedMps?.let { Fmt.speed(it) } ?: "--", Modifier.weight(1f))
                        Stat("Avg speed", s?.avgSpeedMps?.let { Fmt.speed(it) } ?: "--", Modifier.weight(1f))
                    }
                    Row {
                        Stat("Max brake", s?.maxBrakeG?.let { Fmt.gForce(it) } ?: "--", Modifier.weight(1f), size = 20.sp)
                        Stat("Max accel", s?.maxAccelG?.let { Fmt.gForce(it) } ?: "--", Modifier.weight(1f), size = 20.sp)
                        Stat("Max lateral", s?.maxLatG?.let { Fmt.gForce(it) } ?: "--", Modifier.weight(1f), size = 20.sp)
                    }
                    Row {
                        Stat("Climb", s?.elevGainM?.let { "${it.toInt()} m" } ?: "--", Modifier.weight(1f), size = 20.sp)
                        Stat("Descent", s?.elevLossM?.let { "${it.toInt()} m" } ?: "--", Modifier.weight(1f), size = 20.sp)
                    }
                    if (s != null && s.laps.isNotEmpty()) Text("Laps: " + s.laps.joinToString { Fmt.lap(it.lapNs) })
                }
            }
            val d = f.diagnostics
            if (d.damaged) Text(
                "This file was damaged (battery died or storage error). Everything readable was recovered" +
                    (if (d.truncated) "; the end was cut off." else "."),
                color = RaceColors.Amber,
            )
            Text("Channels", style = MaterialTheme.typography.titleMedium)
            f.channels.values.forEach { c ->
                Text("${c.def.name}  ·  ${c.size} samples${c.def.sensorName?.let { "  ·  $it" } ?: ""}", style = MaterialTheme.typography.bodySmall)
            }
            Text("Events: ${f.events.size}", style = MaterialTheme.typography.bodySmall)
            Text("Map, speed graph, laps and jumps will appear here.", color = MaterialTheme.colorScheme.onSurfaceVariant, style = MaterialTheme.typography.bodySmall)
        }
    }
}

private val Int.sp get() = androidx.compose.ui.unit.TextUnit(this.toFloat(), androidx.compose.ui.unit.TextUnitType.Sp)
