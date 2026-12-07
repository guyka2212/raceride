package com.raceride.desktop.ui.sync

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.raceride.desktop.data.sync.DiscoveredPhone
import com.raceride.desktop.domain.sync.AdbSetup
import com.raceride.desktop.domain.sync.ConnectionManager
import com.raceride.desktop.domain.sync.ConnectionStatus
import com.raceride.desktop.ui.components.SectionLabel
import com.raceride.desktop.ui.components.Tag
import com.raceride.desktop.ui.theme.RaceColors

/** The device picker: phones found on Wi-Fi and USB, manual address entry, paired phones, USB help. */
@Composable
fun ConnectDialog(conn: ConnectionManager, adb: AdbSetup, onDismiss: () -> Unit) {
    val status by conn.status.collectAsState()
    val found by conn.discovered.collectAsState()
    val paired by conn.pairedPhones.collectAsState()
    val usb by conn.usb.state.collectAsState()
    val download by adb.state.collectAsState()
    val discoveryError by conn.discoveryError.collectAsState()
    var address by remember { mutableStateOf("") }
    val connectedId = (status as? ConnectionStatus.Connected)?.active?.phone?.deviceId

    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Connect to your phone") },
        text = {
            Column(
                Modifier.width(620.dp).heightIn(max = 620.dp).verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(14.dp),
            ) {
                (status as? ConnectionStatus.Connected)?.let { s ->
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Text("Connected to ${s.active.name} over ${s.active.transport.label}.", color = RaceColors.Green, modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = conn::disconnect) { Text("Disconnect") }
                    }
                }

                SectionLabel("Phones found")
                if (found.isEmpty()) {
                    Note(
                        "None yet. On the phone, open RaceRide → Sync. It must be on the same Wi-Fi as this computer, " +
                            "or connected by USB (see below).",
                        RaceColors.Muted,
                    )
                }
                found.forEach { d ->
                    PhoneRow(d, isPaired = d.deviceId != null && paired.any { it.deviceId == d.deviceId }, isConnected = d.deviceId != null && d.deviceId == connectedId) { conn.connect(d) }
                }
                discoveryError?.let { Note(it, RaceColors.Amber) }

                SectionLabel("Enter the address")
                Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                    OutlinedTextField(
                        address, { address = it }, singleLine = true, modifier = Modifier.weight(1f),
                        placeholder = { Text("e.g. 192.168.1.23 (shown on the phone's Sync screen)") },
                    )
                    OutlinedButton(onClick = { conn.connectManual(address) }, enabled = address.isNotBlank()) { Text("Connect") }
                }
                Note(
                    "If the phone does not show up on Wi-Fi: check both are on the same network (guest networks often block devices from " +
                        "seeing each other), and allow RaceRide in the firewall if Windows asks.",
                    RaceColors.Muted,
                )

                if (paired.isNotEmpty()) {
                    SectionLabel("Paired phones")
                    paired.forEach { p ->
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Column(Modifier.weight(1f)) {
                                Text(p.deviceName, fontWeight = FontWeight.SemiBold)
                                Text(
                                    listOfNotNull("paired ${com.raceride.desktop.ui.format.Fmt.date(java.time.Instant.ofEpochMilli(p.pairedAtMs).atOffset(java.time.ZoneOffset.UTC))}", p.lastHost?.let { "last seen at $it" }).joinToString(" · "),
                                    style = MaterialTheme.typography.bodySmall, color = RaceColors.Muted,
                                )
                            }
                            TextButton(onClick = { conn.forget(p.deviceId) }) { Text("Forget", color = RaceColors.Red) }
                        }
                    }
                }

                HorizontalDivider(color = RaceColors.Outline)
                UsbSection(usb, download, adb.sourceUrl, adb::download)
            }
        },
        confirmButton = { TextButton(onClick = onDismiss) { Text("Close") } },
    )
}

@Composable
private fun PhoneRow(d: DiscoveredPhone, isPaired: Boolean, isConnected: Boolean, onConnect: () -> Unit) {
    Row(
        Modifier.fillMaxWidth().clip(RoundedCornerShape(10.dp)).background(RaceColors.SurfaceHigh).padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Column(Modifier.weight(1f)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(d.name, fontWeight = FontWeight.SemiBold)
                Tag(d.endpoint.transport.label, RaceColors.Cyan)
                if (isPaired) Tag("paired", RaceColors.Green)
            }
            Text("${d.endpoint.host}:${d.endpoint.port}", style = MaterialTheme.typography.bodySmall, color = RaceColors.Muted)
        }
        Spacer(Modifier.width(4.dp))
        if (isConnected) Text("Connected", color = RaceColors.Green, style = MaterialTheme.typography.bodySmall)
        else OutlinedButton(onClick = onConnect) { Text(if (isPaired) "Connect" else "Pair…") }
    }
}
