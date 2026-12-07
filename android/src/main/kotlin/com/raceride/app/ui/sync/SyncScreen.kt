package com.raceride.app.ui.sync

import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.LifecycleStartEffect
import com.raceride.app.sync.ActivityItem
import com.raceride.app.sync.ServerState
import com.raceride.app.ui.theme.RaceColors
import com.raceride.shared.sync.server.PairingManager
import org.koin.androidx.compose.koinViewModel
import java.text.DateFormat
import java.util.Date

/**
 * "Sync with computer": while this screen is open (or "Keep sync on" is enabled) the phone serves its
 * sessions to paired computers on the same Wi-Fi or over USB. Pairing a new computer needs the 6-digit
 * code shown here.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SyncScreen(onBack: () -> Unit, vm: SyncViewModel = koinViewModel()) {
    val server by vm.server.collectAsState()
    val pairing by vm.pairing.collectAsState()
    val computers by vm.computers.collectAsState()
    val activity by vm.activity.collectAsState()
    val allowDelete by vm.allowDelete.collectAsState()
    val keepOn by vm.keepOn.collectAsState()
    val now by vm.now.collectAsState()
    var confirmRemove by remember { mutableStateOf<ComputerRow?>(null) }

    LifecycleStartEffect(Unit) {
        vm.onVisible()
        onStopOrDispose { vm.onHidden() }
    }
    val localNetwork = rememberLocalNetworkPermission()

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Sync with computer") },
                navigationIcon = { IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") } },
            )
        },
    ) { padding ->
        LazyColumn(
            Modifier.fillMaxSize().padding(padding),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp),
        ) {
            if (!localNetwork.granted) item { LocalNetworkCard(localNetwork.request) }
            item { StatusCard(server, vm.deviceName) }
            item { PairingCard(pairing, now, vm::showCode, vm::hideCode) }
            item { SectionTitle("Paired computers") }
            if (computers.isEmpty()) item { Muted("None yet. A paired computer reconnects by itself whenever sync is on.") }
            items(computers, key = { it.clientId }) { c -> ComputerCard(c, now) { confirmRemove = c } }
            item { SectionTitle("Settings") }
            item {
                SwitchRow("Keep sync on in the background", "Computers can download while RaceRide is closed. A notification shows while it is on.", keepOn, vm::setKeepOn)
            }
            item {
                SwitchRow("Allow computers to delete sessions", "Off: computers can only copy sessions. The phone's copy is never changed.", allowDelete, vm::setAllowDelete)
            }
            item { UsbCard() }
            if (activity.isNotEmpty()) {
                item { SectionTitle("Activity") }
                items(activity) { ActivityRow(it) }
            }
        }
    }

    confirmRemove?.let { c ->
        AlertDialog(
            onDismissRequest = { confirmRemove = null },
            title = { Text("Remove ${c.name}?") },
            text = { Text("It will no longer be able to read this phone. To use it again, pair it with a new code.") },
            confirmButton = { TextButton(onClick = { vm.remove(c.clientId); confirmRemove = null }) { Text("Remove", color = RaceColors.Red) } },
            dismissButton = { TextButton(onClick = { confirmRemove = null }) { Text("Cancel") } },
        )
    }
}

// ---------------------------------------------------------------- sections

@Composable
private fun StatusCard(s: ServerState, deviceName: String) = SyncCard {
    Row(verticalAlignment = Alignment.CenterVertically) {
        val (color, text) = when {
            s.error != null -> RaceColors.Red to "Sync could not start"
            !s.running -> RaceColors.Muted to "Starting…"
            s.addresses.isEmpty() -> RaceColors.Amber to "Not on a network"
            else -> RaceColors.Green to "Ready for computers"
        }
        Box(Modifier.size(10.dp).background(color, CircleShape))
        Spacer(Modifier.width(10.dp))
        Text(text, style = MaterialTheme.typography.titleMedium)
    }
    Spacer(Modifier.padding(4.dp))
    when {
        s.error != null -> Text(s.error, color = RaceColors.Red)
        s.running && s.addresses.isEmpty() ->
            Muted("Join the same Wi-Fi as the computer (or turn on this phone's hotspot and connect the computer to it). A USB cable works too, see below.")
        s.running -> {
            Muted("The computer finds \"$deviceName\" by itself. If it does not, type this address in its Connect window:")
            s.addresses.forEach { a -> Text("$a:${s.port}", fontFamily = FontFamily.Monospace, fontSize = 18.sp, modifier = Modifier.padding(top = 4.dp)) }
        }
    }
    s.announceError?.let { Text(it, color = RaceColors.Amber, style = MaterialTheme.typography.bodySmall, modifier = Modifier.padding(top = 6.dp)) }
}

@Composable
private fun PairingCard(state: PairingManager.State, now: Long, onShow: () -> Unit, onHide: () -> Unit) = SyncCard {
    Text("Pair a new computer", style = MaterialTheme.typography.titleMedium)
    Spacer(Modifier.padding(3.dp))
    when (state) {
        is PairingManager.State.Open -> {
            val left = ((state.expiresAtMs - now) / 1000).coerceAtLeast(0)
            Muted("Type this code on the computer:")
            Text(
                state.code.chunked(3).joinToString(" "),
                fontFamily = FontFamily.Monospace, fontWeight = FontWeight.Bold, fontSize = 44.sp, letterSpacing = 4.sp,
                color = RaceColors.Orange, modifier = Modifier.padding(vertical = 8.dp),
            )
            Muted("Expires in ${left / 60}:${"%02d".format(left % 60)} · ${state.attemptsLeft} attempt(s) left. Never give this code to anyone else.")
            Row(Modifier.fillMaxWidth().padding(top = 8.dp), horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.End)) {
                TextButton(onClick = onHide) { Text("Cancel") }
                OutlinedButton(onClick = onShow) { Text("New code") }
            }
        }
        PairingManager.State.Locked -> {
            Text("Too many wrong codes, so pairing was stopped.", color = RaceColors.Red)
            Muted("If that was not you, someone nearby may be trying to pair. Ask for a new code when you are ready.")
            Button(onClick = onShow, modifier = Modifier.padding(top = 8.dp)) { Text("New code") }
        }
        is PairingManager.State.Paired -> {
            Text("✓ Paired with ${state.clientName}", color = RaceColors.Green)
            Muted("It now reconnects by itself. You can download sessions from the computer.")
            OutlinedButton(onClick = onShow, modifier = Modifier.padding(top = 8.dp)) { Text("Pair another computer") }
        }
        PairingManager.State.Closed -> {
            Muted("On the computer, open RaceRide and click Connect, then choose this phone. Then tap below and type the code on the computer. You only do this once per computer.")
            Button(onClick = onShow, modifier = Modifier.padding(top = 8.dp)) { Text("Pair a computer") }
        }
    }
}

@Composable
private fun ComputerCard(c: ComputerRow, now: Long, onRemove: () -> Unit) = SyncCard {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f)) {
            Text(c.name, style = MaterialTheme.typography.titleSmall)
            Muted("Paired ${DateFormat.getDateInstance(DateFormat.MEDIUM).format(Date(c.pairedAtMs))} · last seen ${ago(now - c.lastSeenMs)}")
        }
        TextButton(onClick = onRemove) { Text("Remove", color = RaceColors.Red) }
    }
}

@Composable
private fun SwitchRow(title: String, text: String, checked: Boolean, onChange: (Boolean) -> Unit) = SyncCard {
    Row(verticalAlignment = Alignment.CenterVertically) {
        Column(Modifier.weight(1f).padding(end = 12.dp)) {
            Text(title, style = MaterialTheme.typography.titleSmall)
            Muted(text)
        }
        Switch(checked, onChange)
    }
}

@Composable
private fun UsbCard() = SyncCard {
    Text("Using a USB cable", style = MaterialTheme.typography.titleSmall)
    Muted(
        "Works without Wi-Fi. Turn on USB debugging once: Settings › About phone › tap \"Build number\" 7 times, " +
            "then Settings › System › Developer options › USB debugging. Plug in the cable, keep this screen open and " +
            "tap \"Allow\" when the phone asks about the computer.",
    )
}

@Composable
private fun LocalNetworkCard(onRequest: () -> Unit) = SyncCard {
    Text("Allow local network access", style = MaterialTheme.typography.titleSmall, color = RaceColors.Amber)
    Muted("Android needs your permission before computers on your Wi-Fi can find and reach this phone. RaceRide only talks to computers you pair.")
    Button(onClick = onRequest, modifier = Modifier.padding(top = 8.dp)) { Text("Allow") }
}

@Composable
private fun ActivityRow(a: ActivityItem) = Row {
    Text(DateFormat.getTimeInstance(DateFormat.SHORT).format(Date(a.timeMs)), color = RaceColors.Muted, style = MaterialTheme.typography.bodySmall, modifier = Modifier.width(64.dp))
    Text(a.text, color = if (a.warning) RaceColors.Amber else MaterialTheme.colorScheme.onSurface, style = MaterialTheme.typography.bodySmall)
}

// ---------------------------------------------------------------- bits

@Composable
private fun SyncCard(content: @Composable () -> Unit) = Card(
    Modifier.fillMaxWidth(),
    colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceContainerHigh),
) { Column(Modifier.padding(16.dp)) { content() } }

@Composable
private fun SectionTitle(text: String) = Text(text, style = MaterialTheme.typography.titleLarge, modifier = Modifier.padding(top = 6.dp))

@Composable
private fun Muted(text: String, color: Color = RaceColors.Muted) = Text(text, color = color, style = MaterialTheme.typography.bodyMedium)

private fun ago(ms: Long): String = when {
    ms < 90_000 -> "just now"
    ms < 3_600_000 -> "${ms / 60_000} min ago"
    ms < 48 * 3_600_000L -> "${ms / 3_600_000} h ago"
    else -> "${ms / 86_400_000} days ago"
}

private class LocalNetworkPermission(val granted: Boolean, val request: () -> Unit)

/** Android 17+ asks the user before an app may use the local network (NSD, connections from the LAN). */
@Composable
private fun rememberLocalNetworkPermission(): LocalNetworkPermission {
    if (Build.VERSION.SDK_INT < 37) return LocalNetworkPermission(true) {}
    val context = LocalContext.current
    fun check() = ContextCompat.checkSelfPermission(context, ACCESS_LOCAL_NETWORK) == PackageManager.PERMISSION_GRANTED
    var granted by remember { mutableStateOf(check()) }
    val launcher = rememberLauncherForActivityResult(ActivityResultContracts.RequestPermission()) { granted = it || check() }
    LaunchedEffect(Unit) { if (!granted) launcher.launch(ACCESS_LOCAL_NETWORK) }
    return LocalNetworkPermission(granted) { launcher.launch(ACCESS_LOCAL_NETWORK) }
}

private const val ACCESS_LOCAL_NETWORK = "android.permission.ACCESS_LOCAL_NETWORK"
