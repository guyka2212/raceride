package com.raceride.app.ui.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.material3.AssistChip
import com.raceride.app.data.storage.SimulatorImporter
import android.content.Context
import android.content.Intent
import android.location.LocationManager
import android.provider.Settings
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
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
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raceride.app.BuildConfig
import com.raceride.app.ui.history.SessionRow
import com.raceride.app.ui.onboarding.Permissions
import com.raceride.app.ui.record.VehicleTypeDialog
import com.raceride.app.ui.theme.RaceColors
import org.koin.androidx.compose.koinViewModel

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HomeScreen(
    onNeedPermissions: () -> Unit,
    onOpenRecording: () -> Unit,
    onOpenHistory: () -> Unit,
    onOpenSession: (String) -> Unit,
    onOpenSync: () -> Unit,
    vm: HomeViewModel = koinViewModel(),
) {
    val context = LocalContext.current
    val state by vm.state.collectAsState()
    val recent by vm.recent.collectAsState()
    val simulator by vm.simulatorAsset.collectAsState()
    var showTypeDialog by remember { mutableStateOf(false) }
    var showGpsOff by remember { mutableStateOf(false) }

    fun onRecord() {
        when {
            state.isActive -> onOpenRecording()
            !Permissions.hasPreciseLocation(context) -> onNeedPermissions()
            simulator == null && !gpsEnabled(context) -> showGpsOff = true
            else -> showTypeDialog = true
        }
    }

    Column(
        Modifier.fillMaxSize().systemBarsPadding().verticalScroll(rememberScrollState()).padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("RACE", style = MaterialTheme.typography.headlineLarge, color = MaterialTheme.colorScheme.primary)
            Text("RIDE", style = MaterialTheme.typography.headlineLarge, modifier = Modifier.weight(1f))
            OutlinedButton(onClick = onOpenSync) { Text("Sync with computer") }
        }

        Box(Modifier.fillMaxWidth().padding(vertical = 16.dp), contentAlignment = Alignment.Center) {
            Box(
                Modifier.size(220.dp).border(6.dp, RaceColors.Orange.copy(alpha = 0.35f), CircleShape).padding(14.dp)
                    .background(Brush.radialGradient(listOf(Color(0xFFFF7A3D), RaceColors.Orange, Color(0xFFC63B0B))), CircleShape)
                    .clickable { onRecord() },
                contentAlignment = Alignment.Center,
            ) {
                Column(horizontalAlignment = Alignment.CenterHorizontally) {
                    Box(Modifier.size(34.dp).background(Color.White, CircleShape))
                    Spacer(Modifier.height(10.dp))
                    Text(if (state.isActive) "RECORDING…" else "RECORD", fontSize = 26.sp, fontWeight = FontWeight.Black, color = Color.White)
                }
            }
        }

        if (BuildConfig.DEBUG) {
            Card(colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh)) {
                Column(Modifier.padding(12.dp)) {
                    Text("RIDE SIMULATOR (debug build)", style = MaterialTheme.typography.labelSmall, color = RaceColors.Amber)
                    val picker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri -> uri?.let(vm::importSimulatorFile) }
                    val note by vm.simulatorNote.collectAsState()
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        FilterChip(simulator == null, { vm.setSimulator(null) }, label = { Text("Real sensors") })
                        for (a in vm.simulatorSources) FilterChip(simulator == a, { vm.setSimulator(a) },
                            label = { Text(SimulatorImporter.label(a), maxLines = 1) })
                        AssistChip(onClick = { picker.launch(arrayOf("*/*")) }, label = { Text("Open .rrdf / .gpx…") })
                    }
                    note?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant) }
                }
            }
        }

        Row(verticalAlignment = Alignment.CenterVertically) {
            Text("Recent sessions", style = MaterialTheme.typography.titleLarge, modifier = Modifier.weight(1f))
            TextButton(onClick = onOpenHistory) { Text("History") }
        }
        if (recent.isEmpty()) Text("No sessions yet. Tap RECORD, mount the phone and ride.", color = MaterialTheme.colorScheme.onSurfaceVariant)
        recent.forEach { SessionRow(it, onClick = { onOpenSession(it.id) }) }
        if (recent.isNotEmpty()) OutlinedButton(onClick = onOpenHistory, modifier = Modifier.fillMaxWidth()) { Text("All sessions") }
    }

    if (showTypeDialog) VehicleTypeDialog(
        initialType = vm.lastType, lastTrack = vm::lastTrack, lastVehicle = vm::lastVehicle,
        onDismiss = { showTypeDialog = false },
        onStart = { t, track, vehicle -> showTypeDialog = false; vm.start(t, track, vehicle); onOpenRecording() },
    )
    if (showGpsOff) AlertDialog(
        onDismissRequest = { showGpsOff = false },
        title = { Text("Location is off") },
        text = { Text("Turn on location (GPS) in the phone settings. Without it RaceRide cannot measure speed, distance or laps.") },
        confirmButton = { TextButton(onClick = { showGpsOff = false; context.startActivity(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS)) }) { Text("Open settings") } },
        dismissButton = { TextButton(onClick = { showGpsOff = false }) { Text("Cancel") } },
    )
}

private fun gpsEnabled(c: Context) = c.getSystemService(LocationManager::class.java).isProviderEnabled(LocationManager.GPS_PROVIDER)
