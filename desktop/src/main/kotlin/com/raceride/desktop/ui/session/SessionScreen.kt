package com.raceride.desktop.ui.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.PrimaryTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raceride.desktop.data.TileCache
import com.raceride.desktop.domain.AnalysisController
import com.raceride.desktop.domain.LoadedSession
import com.raceride.desktop.ui.components.DialogFileSaver
import com.raceride.desktop.ui.components.LocalExportPrefix
import com.raceride.desktop.ui.components.Tag
import com.raceride.desktop.ui.components.VehicleIcon
import com.raceride.desktop.ui.format.Fmt
import com.raceride.desktop.ui.theme.RaceColors

@Composable
fun SessionScreen(vm: SessionViewModel, inLibrary: Boolean, tiles: TileCache?, onBack: () -> Unit, onAddToLibrary: () -> Unit) {
    Column(Modifier.fillMaxSize().padding(horizontal = 20.dp, vertical = 12.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        when (val l = vm.load) {
            SessionLoad.Loading -> {
                Header(null, vm, inLibrary, onBack, onAddToLibrary)
                Box(Modifier.fillMaxSize()) {
                    Column(Modifier.align(Alignment.Center), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                        CircularProgressIndicator()
                        Text("Reading ${vm.file.name}…", color = RaceColors.Muted)
                    }
                }
            }
            is SessionLoad.Failed -> {
                Header(null, vm, inLibrary, onBack, onAddToLibrary)
                Text("Could not open this file.\n${l.message}", color = RaceColors.Red)
            }
            is SessionLoad.Ready -> CompositionLocalProvider(LocalExportPrefix provides exportBaseName(l.session)) {
                Header(l.session, vm, inLibrary, onBack, onAddToLibrary, l.analysis)
                Box(Modifier.weight(1f)) {
                    when (vm.tab) {
                        SessionTab.REPLAY -> ReplayPane(vm, l.session, l.playback, l.window, l.analysis, tiles)
                        SessionTab.SUMMARY -> SummaryPane(l.session, l.analysis) { ns -> l.playback.seek(ns); vm.tab = SessionTab.REPLAY }
                    }
                }
            }
        }
    }
}

@Composable
private fun Header(s: LoadedSession?, vm: SessionViewModel, inLibrary: Boolean, onBack: () -> Unit, onAddToLibrary: () -> Unit, ac: AnalysisController? = null) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back to library") }
        if (s != null) {
            VehicleIcon(s.isKarting, RaceColors.typeColor(s.isKarting), 30.dp)
            Column {
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                    Text(s.displayName, style = MaterialTheme.typography.titleLarge)
                    if (s.rrdf.header.simulated) Tag("simulated", RaceColors.Amber)
                    if (s.rrdf.diagnostics.damaged) Tag("damaged", RaceColors.Red)
                }
                Text(
                    listOfNotNull(Fmt.dateTime(s.start), s.meta.vehicle.name, Fmt.distance(s.summary.distanceM), Fmt.duration(s.rrdf.durationNs)).joinToString(" · "),
                    color = RaceColors.Muted, style = MaterialTheme.typography.bodyMedium,
                )
            }
        } else Text(vm.file.name, style = MaterialTheme.typography.titleLarge)
        Spacer(Modifier.weight(1f))
        if (!inLibrary && s != null) OutlinedButton(onClick = onAddToLibrary) { Text("Add to library") }
        if (s != null && ac != null) ExportMenu(ac, exportBaseName(s))
        if (s != null) {
            PrimaryTabRow(selectedTabIndex = vm.tab.ordinal, modifier = Modifier.width(260.dp), containerColor = RaceColors.Background) {
                Tab(vm.tab == SessionTab.REPLAY, { vm.tab = SessionTab.REPLAY }, text = { Text("Replay") })
                Tab(vm.tab == SessionTab.SUMMARY, { vm.tab = SessionTab.SUMMARY }, text = { Text("Summary") })
            }
        }
    }
}

/** Suggested file name (without extension) for exports of this session, e.g. "Sim Kart Circuit 2026-12-05 10-00". */
fun exportBaseName(s: LoadedSession): String =
    DialogFileSaver.safeName(listOfNotNull(s.displayName, s.start?.format(java.time.format.DateTimeFormatter.ofPattern("yyyy-MM-dd HH-mm"))).joinToString(" "))
