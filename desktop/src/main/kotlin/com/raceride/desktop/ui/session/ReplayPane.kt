package com.raceride.desktop.ui.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.width
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.remember
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raceride.desktop.data.TileCache
import com.raceride.desktop.domain.AnalysisController
import com.raceride.desktop.domain.LoadedSession
import com.raceride.desktop.domain.PlaybackController
import com.raceride.desktop.ui.charts.ChartSeries
import com.raceride.desktop.ui.charts.ChartWindow
import com.raceride.desktop.ui.charts.GgDiagram
import com.raceride.desktop.ui.charts.TimeChart
import com.raceride.desktop.ui.components.Panel
import com.raceride.desktop.ui.components.SectionLabel
import com.raceride.desktop.ui.format.Fmt
import com.raceride.desktop.ui.map.TrackMap
import com.raceride.desktop.ui.theme.RaceColors
import java.util.Locale

@Composable
fun ReplayPane(vm: SessionViewModel, s: LoadedSession, p: PlaybackController, window: ChartWindow, ac: AnalysisController, tiles: TileCache?) {
    val tl = s.timeline
    val display = { vm.displayNs(p) }

    // the playback clock: advance by real frame time while playing
    LaunchedEffect(p.playing) {
        if (!p.playing) return@LaunchedEffect
        var last = withFrameNanos { it }
        while (p.playing) {
            withFrameNanos { now -> p.advance(now - last); last = now }
            window.follow(p.positionNs)
        }
    }

    val series = remember(s) { chartSeries(s) }
    val markers = remember(s) { s.markers.map { it.timestampNs } }
    val seek: (Long) -> Unit = { p.seek(it) }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Row(Modifier.weight(1f), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Box(Modifier.weight(0.58f).fillMaxWidth()) {
                    TrackMap(
                        tl, s.maxSpeedMps, display, seek, tiles, Modifier.fillMaxSize(),
                        overlay = overlayOf(ac), onPick = if (ac.tool != null) ac::placeAt else null,
                    )
                    if (tl.hasPosition) TimingToolbar(ac, Modifier.align(Alignment.TopStart).padding(10.dp))
                }
                Panel(Modifier.weight(0.42f).fillMaxWidth(), title = "Channels · scroll to zoom, click to jump", pngName = "channels") {
                    if (window.zoomed) Row(Modifier.height(24.dp), verticalAlignment = Alignment.CenterVertically) {
                        Spacer(Modifier.weight(1f))
                        TextButton(onClick = window::reset, contentPadding = PaddingValues(horizontal = 8.dp)) { Text("Show whole session") }
                    }
                    Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        series.forEachIndexed { k, cs ->
                            TimeChart(cs, tl, window, display, if (k == 0) markers else emptyList(), { vm.previewNs = it }, seek, Modifier.weight(1f).fillMaxWidth())
                        }
                    }
                }
            }
            Column(Modifier.width(340.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Panel(Modifier.fillMaxWidth()) {
                    SectionLabel(if (vm.previewNs != null) "At cursor · ${Fmt.clock(display())}" else "Live")
                    Gauges(s, display)
                }
                Panel(Modifier.fillMaxWidth(), title = "g-g diagram", pngName = "g-g diagram") { GgDiagram(tl, display, Modifier.fillMaxWidth()) }
                if (!tl.hasAccel) Text("No vehicle-axis acceleration in this file.", color = RaceColors.Muted, style = MaterialTheme.typography.bodySmall)
            }
        }
        Panel(Modifier.fillMaxWidth()) { TransportBar(p, Modifier.fillMaxWidth()) }
    }
}

private fun chartSeries(s: LoadedSession): List<ChartSeries> {
    val tl = s.timeline
    val kmh = FloatArray(tl.size) { tl.speedMps[it] * 3.6f }
    fun f2(v: Double) = if (v.isNaN()) "--" else String.format(Locale.US, "%+.2f g", v)
    return buildList {
        add(ChartSeries("Speed", kmh, RaceColors.Orange, { if (it.isNaN()) "--" else "${it.toInt()} km/h" }))
        if (tl.hasAccel) {
            add(ChartSeries("Long g", tl.gLong, RaceColors.Green, ::f2, symmetric = true))
            add(ChartSeries("Lat g", tl.gLat, RaceColors.Cyan, ::f2, symmetric = true))
        }
        if (tl.hasAttitude && !s.isKarting) add(ChartSeries("Lean", tl.leanDeg, RaceColors.Violet, Fmt::lean, symmetric = true))
        if (tl.hasAltitude) add(ChartSeries("Altitude", tl.altitudeM, RaceColors.Amber, { Fmt.meters(it) }))
    }
}
