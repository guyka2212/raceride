package com.raceride.desktop.ui.library

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.Checkbox
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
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
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.raceride.desktop.domain.sync.ActivePhone
import com.raceride.desktop.domain.sync.DownloadState
import com.raceride.desktop.domain.sync.PhoneSync
import com.raceride.desktop.ui.components.Tag
import com.raceride.desktop.ui.components.VehicleIcon
import com.raceride.desktop.ui.format.Fmt
import com.raceride.desktop.ui.theme.NumberStyle
import com.raceride.desktop.ui.theme.RaceColors
import com.raceride.shared.sync.PhoneSession
import java.io.File
import java.time.OffsetDateTime

private val CheckW = 44.dp
private val TypeW = 40.dp
private val DateW = 170.dp
private val NumW = 100.dp
private val StatusW = 260.dp

/** The connected phone's sessions: what is already on this computer, what is new, download progress. */
@Composable
fun PhoneSessionsPane(active: ActivePhone, sync: PhoneSync, libraryPaths: Map<String, String>, onOpen: (File) -> Unit) {
    val list by sync.list.collectAsState()
    val downloads by sync.downloads.collectAsState()
    var selected by remember(active.phone.deviceId) { mutableStateOf(setOf<String>()) }
    var confirmDelete by remember { mutableStateOf<PhoneSession?>(null) }
    val new = list.sessions.filter { it.sessionId !in libraryPaths && !it.recording }

    Column(Modifier.fillMaxSize(), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                "${list.sessions.size} on ${active.name} · ${new.size} not on this computer yet",
                color = RaceColors.Muted, modifier = Modifier.weight(1f),
            )
            IconButton(onClick = sync::refresh) { Icon(Icons.Filled.Refresh, "Reload the phone's list", tint = RaceColors.Muted) }
            OutlinedButton(onClick = { sync.download(selected); selected = emptySet() }, enabled = selected.isNotEmpty()) {
                Text("Download selected (${selected.size})")
            }
            Button(onClick = { sync.download(new.map { it.sessionId }) }, enabled = new.isNotEmpty()) { Text("Download all new (${new.size})") }
        }
        list.error?.let { Text("Could not load the phone's sessions: $it", color = RaceColors.Red, style = MaterialTheme.typography.bodySmall) }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                list.loading && list.sessions.isEmpty() -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                list.sessions.isEmpty() && list.error == null -> Text("No recordings on the phone yet.", color = RaceColors.Muted, modifier = Modifier.align(Alignment.Center))
                else -> Column {
                    Header(
                        allSelected = new.isNotEmpty() && selected.containsAll(new.map { it.sessionId }),
                        onSelectAll = { all -> selected = if (all) new.map { it.sessionId }.toSet() else emptySet() },
                        anySelectable = new.isNotEmpty(),
                    )
                    LazyColumn(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        // Keyed by file too: a phone can hold two copies of one session (e.g. a recovered duplicate).
                        items(list.sessions, key = { "${it.sessionId}/${it.fileName}" }) { s ->
                            val localPath = libraryPaths[s.sessionId]
                            PhoneRow(
                                s, localPath, downloads[s.sessionId], s.sessionId in selected, active.info.allowDelete,
                                onSelect = { on -> selected = if (on) selected + s.sessionId else selected - s.sessionId },
                                onDownload = { sync.download(listOf(s.sessionId)) },
                                onCancel = { sync.cancel(s.sessionId) },
                                onOpen = { localPath?.let { onOpen(File(it)) } },
                                onDelete = { confirmDelete = s },
                            )
                        }
                    }
                }
            }
        }
    }

    confirmDelete?.let { s ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete from the phone?") },
            text = { Text("${s.title ?: s.trackName ?: s.fileName}. The copy on this computer stays. The phone's copy cannot be restored.", color = RaceColors.Muted) },
            confirmButton = { TextButton(onClick = { sync.deleteOnPhone(s.sessionId); confirmDelete = null }) { Text("Delete from phone", color = RaceColors.Red) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun Header(allSelected: Boolean, onSelectAll: (Boolean) -> Unit, anySelectable: Boolean) {
    Row(Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        Box(Modifier.width(CheckW)) { Checkbox(allSelected, onSelectAll, enabled = anySelectable) }
        Box(Modifier.width(TypeW))
        Label("Date & time", Modifier.width(DateW))
        Label("Session", Modifier.weight(1f))
        Label("Duration", Modifier.width(NumW), end = true)
        Label("Distance", Modifier.width(NumW), end = true)
        Label("Top speed", Modifier.width(NumW), end = true)
        Label("On this computer", Modifier.width(StatusW), end = true)
    }
}

@Composable
private fun Label(text: String, modifier: Modifier, end: Boolean = false) = Text(
    text.uppercase(), style = MaterialTheme.typography.labelSmall, color = RaceColors.Muted,
    textAlign = if (end) TextAlign.End else null, modifier = modifier.padding(horizontal = 8.dp),
)

@Composable
private fun PhoneRow(
    s: PhoneSession,
    localPath: String?,
    dl: DownloadState?,
    selected: Boolean,
    allowDelete: Boolean,
    onSelect: (Boolean) -> Unit,
    onDownload: () -> Unit,
    onCancel: () -> Unit,
    onOpen: () -> Unit,
    onDelete: () -> Unit,
) {
    val karting = s.type == "karting"
    val start = s.startTime?.let { runCatching { OffsetDateTime.parse(it) }.getOrNull() }
    val selectable = localPath == null && !s.recording
    Row(
        Modifier.fillMaxWidth().height(58.dp).clip(RoundedCornerShape(10.dp)).background(RaceColors.Surface).padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(Modifier.width(CheckW)) { if (selectable) Checkbox(selected, onSelect) }
        Box(Modifier.width(TypeW)) { VehicleIcon(karting, RaceColors.typeColor(karting), 24.dp) }
        Column(Modifier.width(DateW).padding(horizontal = 8.dp)) {
            Text(Fmt.date(start), style = MaterialTheme.typography.bodyMedium)
            Text(Fmt.time(start), style = MaterialTheme.typography.bodySmall, color = RaceColors.Muted)
        }
        Column(Modifier.weight(1f).padding(horizontal = 8.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(s.title ?: s.trackName?.takeIf { it.isNotBlank() } ?: if (karting) "Karting" else "Dirt bike", fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (s.recording) Tag("recording now", RaceColors.Red)
                if (s.simulated) Tag("simulated", RaceColors.Amber)
                if (s.damaged) Tag("damaged", RaceColors.Red)
            }
            Text(listOfNotNull(s.vehicleName?.takeIf { it.isNotBlank() }, Fmt.bytes(s.sizeBytes)).joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = RaceColors.Muted)
        }
        Num(Fmt.duration(s.durationNs))
        Num(Fmt.distance(s.distanceM))
        Num(Fmt.speed(s.maxSpeedMps), RaceColors.typeColor(karting))
        Row(Modifier.width(StatusW), horizontalArrangement = Arrangement.spacedBy(6.dp, Alignment.End), verticalAlignment = Alignment.CenterVertically) {
            Status(s, localPath, dl, allowDelete, onDownload, onCancel, onOpen, onDelete)
        }
    }
}

@Composable
private fun RowScope.Status(
    s: PhoneSession, localPath: String?, dl: DownloadState?, allowDelete: Boolean,
    onDownload: () -> Unit, onCancel: () -> Unit, onOpen: () -> Unit, onDelete: () -> Unit,
) {
    when {
        localPath != null -> {
            Text("✓ Downloaded", color = RaceColors.Green, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onOpen) { Text("Open", maxLines = 1, softWrap = false) }
            if (allowDelete) TextButton(onClick = onDelete) { Text("Delete", color = RaceColors.Red, maxLines = 1, softWrap = false) }
        }
        s.recording -> Text("Recording…", color = RaceColors.Muted, style = MaterialTheme.typography.bodySmall)
        dl is DownloadState.Running -> {
            Column(Modifier.width(110.dp)) {
                LinearProgressIndicator(progress = { if (dl.total > 0) dl.bytes.toFloat() / dl.total else 0f })
                Text("${(100 * dl.bytes / dl.total.coerceAtLeast(1))} %", style = MaterialTheme.typography.labelSmall, color = RaceColors.Muted)
            }
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
        dl is DownloadState.Waiting -> {
            Text("Waiting for phone…", color = RaceColors.Amber, style = MaterialTheme.typography.bodySmall)
            TextButton(onClick = onCancel) { Text("Cancel") }
        }
        dl == DownloadState.Queued -> { Text("Queued", color = RaceColors.Muted, style = MaterialTheme.typography.bodySmall); TextButton(onClick = onCancel) { Text("Cancel") } }
        dl == DownloadState.Verifying -> Text("Checking…", color = RaceColors.Muted, style = MaterialTheme.typography.bodySmall)
        dl is DownloadState.Failed -> {
            Text(dl.message, color = RaceColors.Red, style = MaterialTheme.typography.bodySmall, maxLines = 2, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            TextButton(onClick = onDownload) { Text("Retry") }
        }
        else -> { Text("New", color = RaceColors.Orange, style = MaterialTheme.typography.bodySmall); Spacer(Modifier.width(4.dp)); OutlinedButton(onClick = onDownload) { Text("Download") } }
    }
}

@Composable
private fun RowScope.Num(text: String, color: androidx.compose.ui.graphics.Color = RaceColors.Text) = Text(
    text, style = NumberStyle.copy(fontWeight = FontWeight.Bold), color = color, textAlign = TextAlign.End,
    modifier = Modifier.width(NumW).padding(horizontal = 8.dp),
)
