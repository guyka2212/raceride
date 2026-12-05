package com.raceride.desktop

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.unit.dp
import androidx.compose.ui.window.Window
import androidx.compose.ui.window.application
import com.raceride.shared.format.RrdfException
import com.raceride.shared.format.RrdfFile
import com.raceride.shared.format.RrdfReader
import com.raceride.shared.io.FileSource
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

/** Phase 1 placeholder: opens a .rrdf file and shows what the shared codec reads from it. */
fun main(args: Array<String>) = application {
    Window(onCloseRequest = ::exitApplication, title = "RaceRide") {
        MaterialTheme(colorScheme = darkColorScheme(primary = Color(0xFFFF5A1F))) {
            Surface(Modifier.fillMaxSize()) {
                var text by remember { mutableStateOf(args.firstOrNull()?.let { describe(File(it)) } ?: "Open a .rrdf file to inspect it.") }
                Column(Modifier.padding(24.dp).verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(16.dp)) {
                    Text("RaceRide", style = MaterialTheme.typography.headlineMedium, color = MaterialTheme.colorScheme.primary)
                    Button(onClick = {
                        val dialog = FileDialog(null as Frame?, "Open .rrdf", FileDialog.LOAD).apply {
                            setFilenameFilter { _, name -> name.endsWith(".rrdf", ignoreCase = true) }
                            isVisible = true
                        }
                        if (dialog.file != null) text = describe(File(dialog.directory, dialog.file))
                    }) { Text("Open .rrdf…") }
                    Text(text, fontFamily = FontFamily.Monospace)
                }
            }
        }
    }
}

private fun describe(file: File): String = try {
    describe(file.name, FileSource(file).use { RrdfReader.read(it) })
} catch (e: RrdfException) {
    "${file.name}: ${e.message}"
} catch (e: java.io.IOException) {
    "Cannot open ${file.path}: ${e.message ?: e::class.simpleName}"
}

private fun describe(name: String, f: RrdfFile): String = buildString {
    val m = f.metadata
    appendLine(name)
    appendLine("${m.type} · ${m.startTime} · ${m.track.name ?: "-"} · ${m.vehicle.name ?: "-"}")
    appendLine("duration %.1f s%s".format(f.durationNs / 1e9, if (f.header.simulated) " · SIMULATED" else ""))
    m.summary?.let { s ->
        appendLine("top %.1f km/h · distance %.0f m".format((s.maxSpeedMps ?: 0.0) * 3.6, s.distanceM ?: 0.0))
        if (s.laps.isNotEmpty()) appendLine("laps: " + s.laps.joinToString { "%.3f".format(it.lapNs / 1e9) })
    }
    appendLine()
    f.channels.values.forEach { appendLine("%-18s %8d samples".format(it.def.name, it.size)) }
    appendLine("events: ${f.events.size}")
    val d = f.diagnostics
    if (d.damaged) appendLine("\nDamaged file: truncated=${d.truncated}, corrupted blocks=${d.corruptedBlocks + d.corruptedRanges.size}, gaps=${d.sequenceGaps.size}. Everything readable was recovered.")
}
