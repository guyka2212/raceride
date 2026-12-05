package com.raceride.desktop.ui.session

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raceride.desktop.domain.LoadedSession
import com.raceride.desktop.ui.charts.BandChart
import com.raceride.desktop.ui.charts.ProfileChart
import com.raceride.desktop.ui.charts.Profiles
import com.raceride.desktop.ui.charts.SpeedColors
import com.raceride.desktop.ui.components.Panel
import com.raceride.desktop.ui.components.Stat
import com.raceride.desktop.ui.format.Fmt
import com.raceride.desktop.ui.theme.RaceColors

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun SummaryPane(s: LoadedSession) {
    val sum = s.summary
    val tl = s.timeline
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        Panel(Modifier.fillMaxWidth(), title = "Session") {
            FlowRow(horizontalArrangement = Arrangement.spacedBy(36.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
                Stat("Duration", Fmt.duration(s.rrdf.durationNs))
                Stat("Distance", Fmt.distance(sum.distanceM))
                Stat("Top speed", Fmt.speed(sum.maxSpeedMps), valueColor = RaceColors.typeColor(s.isKarting))
                Stat("Avg moving speed", Fmt.speed(sum.avgSpeedMps))
                Stat("Max braking", Fmt.gForce(sum.maxBrakeG))
                Stat("Max accel", Fmt.gForce(sum.maxAccelG))
                Stat("Max lateral", Fmt.gForce(sum.maxLatG))
                Stat("Climb", Fmt.meters(sum.elevGainM))
                Stat("Descent", Fmt.meters(sum.elevLossM))
            }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            Panel(Modifier.weight(1f), title = "Time per speed band (moving)") {
                val n = s.speedBands.edges.size
                BandChart(s.speedBands, "km/h", { SpeedColors.at(it / (n - 1f).coerceAtLeast(1f)) })
            }
            s.leanBands?.let { lb ->
                Panel(Modifier.weight(1f), title = "Lean angle (moving, either side)") {
                    BandChart(lb, "°", { RaceColors.Violet.copy(alpha = 0.4f + 0.6f * it / (lb.edges.size - 1f)) })
                }
            }
        }
        if (tl.hasAltitude && tl.hasPosition) {
            Panel(Modifier.fillMaxWidth(), title = "Elevation profile (altitude over distance)") {
                ProfileChart(tl.distanceM, tl.altitudeM, RaceColors.Amber, Profiles::distanceLabel, Profiles::metersLabel, Modifier.fillMaxWidth().height(160.dp))
            }
        }
        Panel(Modifier.fillMaxWidth(), title = if (s.isKarting) "Laps, sectors and corners" else "Jumps, corners and roughness") {
            Text(
                if (s.isKarting) "Lap table, best and theoretical best lap, lap overlay and corner analysis arrive in the next analysis phase. They need a start/finish line, which can then be set on this map."
                else "Jump list (airtime, landing g, estimated height), corner analysis and a roughness score arrive in the next analysis phase.",
                color = RaceColors.Muted,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            InfoPanel(s, Modifier.weight(1f))
            EventsPanel(s, Modifier.weight(1f))
        }
    }
}

@Composable
private fun InfoPanel(s: LoadedSession, modifier: Modifier) {
    val m = s.meta
    val d = s.rrdf.diagnostics
    Panel(modifier, title = "Recording") {
        Info("Recorded", Fmt.dateTime(s.start) + (m.timeZone?.let { " ($it)" } ?: ""))
        Info("Track", m.track.name ?: "—")
        Info("Vehicle", m.vehicle.name ?: "—")
        Info("Phone", listOfNotNull(m.device.manufacturer, m.device.model).joinToString(" ").ifBlank { "—" })
        Info("App", "${m.app.name} ${m.app.version}")
        val gps = s.rrdf.channel("gps.fix")
        if (gps != null && s.rrdf.durationNs > 0) Info("GPS rate", String.format(java.util.Locale.US, "%.1f Hz", gps.timestamps.count { it >= 0 } / (s.rrdf.durationNs / 1e9)))
        Info("Mount", when (m.calibration?.yawSource) {
            "motion-refined" -> "Calibrated, forward direction learned while driving"
            "manual" -> "Calibrated, forward direction set by hand"
            null -> "Not calibrated"
            else -> "Calibrated (tilt only): g-force directions are approximate"
        })
        Info("File", "${s.file.name} · ${Fmt.bytes(s.file.length())} · format ${m.format.major}.${m.format.minor}")
        if (s.rrdf.header.simulated) Text("Simulated session (made by the ride simulator).", color = RaceColors.Amber)
        if (!d.finalized) Text("The recording was not stopped cleanly (phone app killed or battery died). Everything up to the last saved second was recovered.", color = RaceColors.Amber)
        if (d.damaged) Text(
            "Damaged file: ${if (d.truncated) "cut off at the end, " else ""}${d.corruptedBlocks + d.corruptedRanges.size} damaged block(s), ${d.sequenceGaps.size} gap(s). The readable data is shown.",
            color = RaceColors.Red,
        )
    }
}

@Composable
private fun Info(label: String, value: String) {
    Row {
        Text(label, color = RaceColors.Muted, modifier = Modifier.width(110.dp), style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}

@Composable
private fun EventsPanel(s: LoadedSession, modifier: Modifier) {
    Panel(modifier, title = "Events") {
        if (s.markers.isEmpty()) Text("No markers or events.", color = RaceColors.Muted)
        s.markers.take(50).forEach { e ->
            Row {
                Text(Fmt.clock(e.timestampNs), style = MaterialTheme.typography.bodyMedium, modifier = Modifier.width(90.dp))
                Text(eventLabel(e.name), style = MaterialTheme.typography.bodyMedium)
            }
        }
    }
}

private fun eventLabel(code: String) = when (code) {
    "USER_MARKER" -> "Marker"
    "GPS_LOST" -> "GPS signal lost"
    "GPS_REGAINED" -> "GPS signal back"
    "RECORDING_RESUMED" -> "Recording resumed after the app was stopped"
    "LOW_STORAGE" -> "Phone storage almost full: recording stopped"
    "SENSOR_ERROR" -> "Sensor error"
    "LAP" -> "Lap"
    "JUMP" -> "Jump"
    else -> code
}
