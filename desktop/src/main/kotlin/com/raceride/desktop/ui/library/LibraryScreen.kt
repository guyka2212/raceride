package com.raceride.desktop.ui.library

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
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
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.raceride.desktop.domain.LibraryEntry
import com.raceride.desktop.ui.components.Panel
import com.raceride.desktop.ui.theme.RaceColors
import java.io.File

@Composable
fun LibraryScreen(vm: LibraryViewModel, onOpen: (File) -> Unit, onOpenFile: () -> Unit, onImport: () -> Unit, onOpenFolder: () -> Unit) {
    val ui by vm.ui.collectAsState()
    var confirmDelete by remember { mutableStateOf<LibraryEntry?>(null) }

    Column(Modifier.fillMaxSize().padding(horizontal = 24.dp, vertical = 16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Library", style = MaterialTheme.typography.headlineSmall)
            Text("${ui.totalCount} session${if (ui.totalCount == 1) "" else "s"}", color = RaceColors.Muted)
            Spacer(Modifier.weight(1f))
            IconButton(onClick = vm::refresh) { Icon(Icons.Filled.Refresh, "Rescan library folder", tint = RaceColors.Muted) }
            OutlinedButton(onClick = onOpenFolder) { Text("Show folder") }
            OutlinedButton(onClick = onImport) { Text("Import…") }
            Button(onClick = onOpenFile) { Text("Open file…") }
        }

        if (ui.totalCount > 0) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                OutlinedTextField(
                    ui.query, vm::setQuery, singleLine = true,
                    placeholder = { Text("Search track, vehicle or title") },
                    leadingIcon = { Icon(Icons.Filled.Search, null) },
                    modifier = Modifier.widthIn(max = 420.dp).fillMaxWidth(),
                )
                Spacer(Modifier.width(8.dp))
                TypeFilter.entries.forEach { f ->
                    FilterChip(selected = ui.filter == f, onClick = { vm.setFilter(f) }, label = { Text(f.label) })
                }
            }
        }

        if (ui.problems.isNotEmpty()) {
            Text(
                "${ui.problems.size} file${if (ui.problems.size == 1) "" else "s"} in the library folder could not be read: " +
                    ui.problems.joinToString { "${it.fileName} (${it.message})" },
                color = RaceColors.Amber, style = MaterialTheme.typography.bodySmall,
            )
        }

        Box(Modifier.weight(1f).fillMaxWidth()) {
            when {
                ui.loading && ui.totalCount == 0 -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                ui.totalCount == 0 -> EmptyLibrary(vm.folder, onImport, vm::addSamples, Modifier.align(Alignment.Center))
                ui.rows.isEmpty() -> Text("No sessions match.", color = RaceColors.Muted, modifier = Modifier.align(Alignment.Center))
                else -> LibraryTable(ui.rows, ui.sort, vm::sortBy, { onOpen(File(it.path)) }, { confirmDelete = it })
            }
        }
    }

    confirmDelete?.let { e ->
        AlertDialog(
            onDismissRequest = { confirmDelete = null },
            title = { Text("Delete this session?") },
            text = {
                Text(
                    "${e.displayName}, ${com.raceride.desktop.ui.format.Fmt.dateTime(e.start)}.\n\n" +
                        if (vm.canMoveToTrash) "The file is moved to the trash, so you can still restore it."
                        else "This system has no trash: the file is deleted permanently. Any copy on the phone is not affected.",
                )
            },
            confirmButton = { TextButton(onClick = { vm.delete(e); confirmDelete = null }) { Text("Delete", color = RaceColors.Red) } },
            dismissButton = { TextButton(onClick = { confirmDelete = null }) { Text("Cancel") } },
        )
    }
}

@Composable
private fun EmptyLibrary(folder: File, onImport: () -> Unit, onSamples: () -> Unit, modifier: Modifier) {
    Panel(modifier.widthIn(max = 560.dp)) {
        Text("No sessions yet", style = MaterialTheme.typography.titleLarge)
        Text(
            "Import .rrdf files you copied from the phone, or drop them on this window. They are kept in\n${folder.path}\n" +
                "so you can view them any time without the phone. Pulling sessions straight from the phone over Wi-Fi or USB comes next.",
            color = RaceColors.Muted, textAlign = TextAlign.Start,
        )
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            Button(onClick = onImport) { Text("Import .rrdf files…") }
            OutlinedButton(onClick = onSamples) { Text("Add sample sessions") }
        }
    }
}
