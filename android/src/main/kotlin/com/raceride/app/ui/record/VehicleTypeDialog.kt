package com.raceride.app.ui.record

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Dialog
import com.raceride.app.domain.VehicleType
import com.raceride.app.ui.components.VehicleIcon

/** "Dirt bike or Karting?" with optional track and vehicle names (pre-filled with the last ones used). */
@Composable
fun VehicleTypeDialog(
    initialType: VehicleType,
    lastTrack: (VehicleType) -> String,
    lastVehicle: (VehicleType) -> String,
    onDismiss: () -> Unit,
    onStart: (VehicleType, String, String) -> Unit,
) {
    var type by remember { mutableStateOf(initialType) }
    var track by remember { mutableStateOf(lastTrack(initialType)) }
    var vehicle by remember { mutableStateOf(lastVehicle(initialType)) }

    Dialog(onDismissRequest = onDismiss) {
        Card(shape = RoundedCornerShape(28.dp), colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surface)) {
            Column(Modifier.padding(20.dp), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                Text("Dirt bike or Karting?", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.Black)
                Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                    for (t in listOf(VehicleType.KARTING, VehicleType.DIRTBIKE)) {
                        val selected = t == type
                        Card(
                            modifier = Modifier.weight(1f).height(130.dp).clickable {
                                if (t != type) { type = t; track = lastTrack(t); vehicle = lastVehicle(t) }
                            },
                            shape = RoundedCornerShape(20.dp),
                            border = BorderStroke(if (selected) 3.dp else 1.dp, if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outlineVariant),
                            colors = CardDefaults.cardColors(containerColor = if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.12f) else MaterialTheme.colorScheme.surfaceContainerHigh),
                        ) {
                            Column(Modifier.fillMaxWidth().padding(12.dp), horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.Center) {
                                VehicleIcon(t, if (selected) MaterialTheme.colorScheme.primary else Color.White, size = 64.dp)
                                Text(t.label, fontWeight = FontWeight.Bold, modifier = Modifier.padding(top = 8.dp))
                            }
                        }
                    }
                }
                OutlinedTextField(track, { track = it }, label = { Text("Track / location (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                OutlinedTextField(vehicle, { vehicle = it }, label = { Text("Vehicle (optional)") }, singleLine = true, modifier = Modifier.fillMaxWidth())
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.End) {
                    TextButton(onClick = onDismiss) { Text("Cancel") }
                    Button(onClick = { onStart(type, track.trim(), vehicle.trim()) }) { Text("Start") }
                }
            }
        }
    }
}
