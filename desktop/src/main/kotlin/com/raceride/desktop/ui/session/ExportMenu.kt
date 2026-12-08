package com.raceride.desktop.ui.session

import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.raceride.desktop.domain.AnalysisController
import com.raceride.desktop.domain.ExportFormat
import com.raceride.desktop.domain.SessionExporter
import com.raceride.desktop.ui.components.FileSaver
import com.raceride.desktop.ui.components.LocalFileSaver
import com.raceride.desktop.ui.theme.RaceColors
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch

/** "Export" button: CSV of all channels, GPX or KML of the driving line. Charts have their own "Save PNG". */
@Composable
fun ExportMenu(ac: AnalysisController, baseName: String) {
    val saver = LocalFileSaver.current ?: return
    val scope = rememberCoroutineScope()
    var open by remember { mutableStateOf(false) }
    var busy by remember { mutableStateOf(false) }
    Box {
        OutlinedButton(onClick = { open = true }, enabled = !busy) { Text(if (busy) "Exporting…" else "Export") }
        DropdownMenu(open, onDismissRequest = { open = false }) {
            ExportFormat.entries.forEach { f ->
                DropdownMenuItem(
                    text = {
                        Column {
                            Text(f.label)
                            Text(f.hint, style = MaterialTheme.typography.bodySmall, color = RaceColors.Muted)
                        }
                    },
                    onClick = {
                        open = false
                        exportSession(scope, saver, ac, f, baseName) { busy = it }
                    },
                )
            }
            Text(
                "Charts: hover a chart and click \"Save PNG\".", style = MaterialTheme.typography.bodySmall, color = RaceColors.Muted,
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            )
        }
    }
}

/** Asks for a target file and writes the export. Also used by the File menu. */
fun exportSession(scope: CoroutineScope, saver: FileSaver, ac: AnalysisController, f: ExportFormat, baseName: String, onBusy: (Boolean) -> Unit = {}) {
    val target = saver.chooseTarget("Export ${f.label}", baseName + f.suffix, f.ext) ?: return
    scope.launch {
        onBusy(true)
        runCatching { SessionExporter.export(ac.session.rrdf, f, target, ac.timing) }
            .onSuccess { saver.notify("Exported ${target.name}") }
            .onFailure { saver.notify("Export failed: ${it.message}") }
        onBusy(false)
    }
}
