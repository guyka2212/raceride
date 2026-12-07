package com.raceride.app.ui.record

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.systemBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.alpha
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raceride.app.domain.LiveTelemetry
import com.raceride.app.domain.RecordingState
import com.raceride.app.domain.VehicleType
import com.raceride.app.ui.components.HoldToConfirmButton
import com.raceride.app.ui.components.Stat
import com.raceride.app.ui.components.VehicleIcon
import com.raceride.app.ui.format.Fmt
import com.raceride.app.ui.theme.NumberStyle
import com.raceride.app.ui.theme.RaceColors
import org.koin.androidx.compose.koinViewModel
import java.util.Locale

@Composable
fun RecordingScreen(onClose: () -> Unit, onOpenSession: (String) -> Unit, vm: RecordingViewModel = koinViewModel()) {
    val state by vm.state.collectAsState()
    val keepOn by vm.keepScreenOn.collectAsState()
    val view = LocalView.current
    DisposableEffect(keepOn, state.isActive) {
        view.keepScreenOn = keepOn && state.isActive
        onDispose { view.keepScreenOn = false }
    }

    Box(Modifier.fillMaxSize().systemBarsPadding().padding(20.dp)) {
        when (val s = state) {
            is RecordingState.Calibrating -> Calibrating(s, onCancel = vm::stop)
            is RecordingState.Recording -> Live(s.type, s.live, keepOn, vm::toggleKeepScreenOn, vm::marker, vm::setLineHere, vm::stop)
            RecordingState.Stopping -> Centered { CircularProgressIndicator(); Text("Saving session…", Modifier.padding(top = 16.dp)) }
            is RecordingState.Finished -> Finished(s, onDone = { vm.acknowledge(); onClose() }, onView = { vm.acknowledge(); onOpenSession(s.sessionId) })
            is RecordingState.Failed -> Centered {
                Text("Recording stopped", style = MaterialTheme.typography.headlineMedium, color = RaceColors.Red)
                Text(s.message, textAlign = TextAlign.Center, modifier = Modifier.padding(16.dp))
                if (s.savedPath != null) Text("The session is in History.", color = MaterialTheme.colorScheme.onSurfaceVariant)
                Button(onClick = { vm.acknowledge(); onClose() }, modifier = Modifier.padding(top = 16.dp)) { Text("OK") }
            }
            RecordingState.Idle -> Centered {
                Text("Not recording", style = MaterialTheme.typography.titleLarge)
                Button(onClick = onClose, modifier = Modifier.padding(top = 16.dp)) { Text("Back") }
            }
        }
    }
}

@Composable
private fun Centered(content: @Composable () -> Unit) {
    Column(Modifier.fillMaxSize(), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) { content() }
}

@Composable
private fun Calibrating(s: RecordingState.Calibrating, onCancel: () -> Unit) {
    Centered {
        VehicleIcon(s.type, MaterialTheme.colorScheme.primary, size = 48.dp)
        Spacer(Modifier.height(24.dp))
        Box(contentAlignment = Alignment.Center) {
            CircularProgressIndicator(
                progress = { s.progress }, modifier = Modifier.size(200.dp), strokeWidth = 12.dp,
                color = if (s.still) RaceColors.Green else RaceColors.Red, trackColor = MaterialTheme.colorScheme.surfaceContainerHigh,
            )
            Text(String.format(Locale.US, "%.1f", (1 - s.progress) * 3), style = NumberStyle.copy(fontSize = 56.sp))
        }
        Spacer(Modifier.height(24.dp))
        Text("Calibrating", style = MaterialTheme.typography.headlineMedium)
        Text(s.message, color = if (s.still) MaterialTheme.colorScheme.onSurfaceVariant else RaceColors.Red,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 8.dp))
        Text("Mount the phone firmly before starting. This measures how it sits, so g-forces line up with the vehicle.",
            style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.Center, modifier = Modifier.padding(top = 16.dp, start = 24.dp, end = 24.dp))
        TextButton(onClick = onCancel, modifier = Modifier.padding(top = 24.dp)) { Text("Cancel") }
    }
}

@Composable
private fun Live(
    type: VehicleType, live: LiveTelemetry, keepOn: Boolean,
    onToggleKeepOn: () -> Unit, onMarker: () -> Unit, onSetLine: () -> Unit, onStop: () -> Unit,
) {
    Column(Modifier.fillMaxSize()) {
        Column(Modifier.weight(1f).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                RecDot()
                Spacer(Modifier.width(8.dp))
                VehicleIcon(type, Color.White, size = 22.dp)
                Spacer(Modifier.width(8.dp))
                Text(Fmt.duration(live.elapsedNs), style = NumberStyle.copy(fontSize = 30.sp), modifier = Modifier.weight(1f))
                GpsChip(live)
            }

            Column(Modifier.fillMaxWidth(), horizontalAlignment = Alignment.CenterHorizontally) {
                Text(live.speedMps?.let { Fmt.speedValue(it) } ?: "--", style = NumberStyle.copy(fontSize = 120.sp, lineHeight = 120.sp))
                Text("km/h", color = MaterialTheme.colorScheme.onSurfaceVariant)
            }

            live.notice?.let { Text(it, color = RaceColors.Amber, style = MaterialTheme.typography.bodyMedium) }
            LiveTimingCard(type, live, onSetLine)

            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Row {
                        Stat("Max speed", Fmt.speed(live.maxSpeedMps), Modifier.weight(1f))
                        Stat("Distance", Fmt.distance(live.distanceM), Modifier.weight(1f))
                    }
                    if (type == VehicleType.DIRTBIKE) Row {
                        Stat("Lean", live.leanDeg?.let { String.format(Locale.US, "%+.0f°", it) } ?: "--", Modifier.weight(1f))
                        Stat("Markers", live.markers.toString(), Modifier.weight(1f))
                    }
                    Row {
                        Stat("Long g", String.format(Locale.US, "%+.2f", live.gLong), Modifier.weight(1f), size = 20.sp)
                        Stat("Lat g", String.format(Locale.US, "%+.2f", live.gLat), Modifier.weight(1f), size = 20.sp)
                    }
                }
            }

            gpsNote(live)?.let { Note(it, RaceColors.Amber) }
            if (!live.yawResolved) Note("Learning which way is forward: accelerate and brake normally for a minute. g-force directions are approximate until then.")
            if (live.resumed) Note("The app was stopped by the system and the recording resumed. A short gap is marked in the file.", RaceColors.Amber)
            live.warnings.forEach { Note(it, RaceColors.Amber) }
            Text("Saved continuously · ${Fmt.bytes(live.bytesWritten)}", style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
        }

        Row(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(vertical = 12.dp)) {
            OutlinedButton(onClick = onMarker, modifier = Modifier.weight(1f).height(52.dp)) { Text("Marker") }
            OutlinedButton(onClick = onToggleKeepOn, modifier = Modifier.weight(1f).height(52.dp)) { Text(if (keepOn) "Screen: stay on" else "Screen: auto off") }
        }
        HoldToConfirmButton("HOLD TO STOP", "Keep holding to stop", RaceColors.Red, onConfirm = onStop)
    }
}

private fun gpsNote(live: LiveTelemetry): String? = when {
    !live.hasFix && live.gpsRateHz == 0.0 -> "Waiting for GPS… Stay under open sky. Speed and distance start with the first fix."
    !live.hasFix -> "GPS signal lost. Sensors keep recording; the gap is marked in the file."
    live.gpsRateHz in 0.1..2.5 -> String.format(Locale.US,
        "This phone's GPS updates at %.0f Hz: lap times are accurate to about ±0.2–0.3 s. A 10–25 Hz Bluetooth GPS (planned) improves this.", live.gpsRateHz)
    else -> null
}

@Composable
private fun Note(text: String, color: Color = MaterialTheme.colorScheme.onSurfaceVariant) {
    Text(text, style = MaterialTheme.typography.bodySmall, color = color)
}

@Composable
private fun GpsChip(live: LiveTelemetry) {
    val (label, color) = when {
        !live.hasFix -> "NO GPS" to RaceColors.Red
        (live.gpsAccuracyM ?: 99.0) <= 5 -> "GPS ±${live.gpsAccuracyM!!.toInt()} m" to RaceColors.Green
        (live.gpsAccuracyM ?: 99.0) <= 15 -> "GPS ±${live.gpsAccuracyM!!.toInt()} m" to RaceColors.Amber
        else -> "GPS weak" to RaceColors.Red
    }
    val rate = if (live.hasFix && live.gpsRateHz > 0) String.format(Locale.US, " · %.0f Hz", live.gpsRateHz) else ""
    Text(label + rate, fontWeight = FontWeight.Bold, fontSize = 13.sp, color = Color.Black,
        modifier = Modifier.background(color, RoundedCornerShape(50)).padding(horizontal = 10.dp, vertical = 4.dp))
}

@Composable
private fun RecDot() {
    val t = rememberInfiniteTransition(label = "rec")
    val a by t.animateFloat(1f, 0.25f, infiniteRepeatable(tween(700), RepeatMode.Reverse), label = "recAlpha")
    Box(Modifier.size(14.dp).alpha(a).background(RaceColors.Red, CircleShape))
}

@Composable
private fun Finished(s: RecordingState.Finished, onDone: () -> Unit, onView: () -> Unit) {
    Centered {
        Text("Session saved", style = MaterialTheme.typography.headlineMedium, color = RaceColors.Green)
        Spacer(Modifier.height(24.dp))
        Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
            Column(Modifier.padding(20.dp).fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Row {
                    Stat("Duration", Fmt.duration(s.live.elapsedNs), Modifier.weight(1f))
                    Stat("Distance", Fmt.distance(s.live.distanceM), Modifier.weight(1f))
                }
                Row {
                    Stat("Top speed", Fmt.speed(s.live.maxSpeedMps), Modifier.weight(1f))
                    Stat("File", Fmt.bytes(s.live.bytesWritten), Modifier.weight(1f))
                }
                if (s.live.lapCount > 0) Row {
                    Stat("Laps", s.live.lapCount.toString(), Modifier.weight(1f))
                    Stat("Best lap", s.live.bestLapNs?.let(Fmt::lap) ?: "--", Modifier.weight(1f), color = RaceColors.Green)
                }
                if (s.type == VehicleType.DIRTBIKE) Row {
                    Stat("Jumps", s.live.jumpCount.toString(), Modifier.weight(1f))
                    Stat("Last airtime", s.live.lastJumpAirNs?.let { String.format(Locale.US, "%.2f s", it / 1e9) } ?: "--", Modifier.weight(1f))
                }
            }
        }
        Spacer(Modifier.height(24.dp))
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            OutlinedButton(onClick = onView) { Text("View session") }
            Button(onClick = onDone) { Text("Done") }
        }
    }
}
