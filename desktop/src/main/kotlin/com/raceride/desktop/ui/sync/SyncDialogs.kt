package com.raceride.desktop.ui.sync

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.focus.FocusRequester
import androidx.compose.ui.focus.focusRequester
import androidx.compose.ui.input.key.Key
import androidx.compose.ui.input.key.KeyEventType
import androidx.compose.ui.input.key.key
import androidx.compose.ui.input.key.type
import androidx.compose.ui.input.key.onPreviewKeyEvent
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.raceride.desktop.data.sync.DiscoveredPhone
import com.raceride.desktop.domain.sync.PairingRequest
import com.raceride.desktop.ui.theme.NumberStyle
import com.raceride.desktop.ui.theme.RaceColors

/** "Found [phone]. Connect?" */
@Composable
fun FoundPhoneDialog(phone: DiscoveredPhone, onConnect: () -> Unit, onIgnore: () -> Unit) {
    AlertDialog(
        onDismissRequest = onIgnore,
        title = { Text("Found ${phone.name}") },
        text = { Text("RaceRide is open on this phone (${phone.endpoint.transport.label}). Connect to it?", color = RaceColors.Muted) },
        confirmButton = { Button(onClick = onConnect) { Text("Connect") } },
        dismissButton = { TextButton(onClick = onIgnore) { Text("Ignore") } },
    )
}

/** First-time pairing: the phone shows a 6-digit code, the user types it here. */
@Composable
fun PairingDialog(req: PairingRequest, onPair: (String) -> Unit, onCancel: () -> Unit) {
    var code by remember(req.target.key) { mutableStateOf("") }
    val focus = remember { FocusRequester() }
    LaunchedEffect(Unit) { runCatching { focus.requestFocus() } }
    val submit = { if (code.length == 6 && !req.busy) onPair(code) }

    AlertDialog(
        onDismissRequest = { if (!req.busy) onCancel() },
        title = { Text("Pair with ${req.info.deviceName}") },
        text = {
            Column(Modifier.width(420.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(
                    "On the phone, open Sync and tap \"Pair a computer\". Type the 6-digit code it shows. " +
                        "You only do this once: after that, this computer reconnects by itself.",
                    color = RaceColors.Muted,
                )
                OutlinedTextField(
                    code, { v -> code = v.filter { it.isDigit() }.take(6) },
                    singleLine = true, enabled = !req.busy,
                    textStyle = NumberStyle.copy(fontSize = 30.sp, letterSpacing = 8.sp, textAlign = TextAlign.Center, color = RaceColors.Text),
                    placeholder = { Text("000000", style = TextStyle(fontSize = 30.sp, letterSpacing = 8.sp, textAlign = TextAlign.Center), color = RaceColors.Outline) },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
                    modifier = Modifier.width(420.dp).focusRequester(focus).onPreviewKeyEvent { e ->
                        if (e.key == Key.Enter || e.key == Key.NumPadEnter) { if (e.type == KeyEventType.KeyDown) submit(); true } else false
                    },
                )
                req.error?.let { Text(it, color = RaceColors.Red, style = MaterialTheme.typography.bodyMedium) }
                if (req.busy) CircularProgressIndicator(Modifier.width(24.dp))
                Text(
                    "The code never travels over the network: both sides prove they know it, so nobody else on the Wi-Fi can pair or read your sessions.",
                    color = RaceColors.Muted, style = MaterialTheme.typography.bodySmall,
                )
            }
        },
        confirmButton = { Button(onClick = submit, enabled = code.length == 6 && !req.busy) { Text("Pair") } },
        dismissButton = { TextButton(onClick = onCancel, enabled = !req.busy) { Text("Cancel") } },
    )
}
