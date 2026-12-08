package com.raceride.desktop.domain

import com.raceride.shared.export.CsvExporter
import com.raceride.shared.export.GpxExporter
import com.raceride.shared.export.KmlExporter
import com.raceride.shared.format.RrdfFile
import com.raceride.shared.format.Timing
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/** What a session can be exported as. [suffix] is added to the session's file name. */
enum class ExportFormat(val label: String, val hint: String, val ext: String, val suffix: String) {
    CSV_ALL("CSV, every sample", "Exact values, one row per timestamp. Large.", "csv", ""),
    CSV_10HZ("CSV, 10 rows per second", "Averaged onto a 0.1 s grid. Opens easily in a spreadsheet.", "csv", " 10Hz"),
    GPX("GPX driving line", "For mapping apps and other lap timers.", "gpx", ""),
    KML("KML driving line", "Coloured by speed, with the timing lines. For Google Earth.", "kml", ""),
}

object SessionExporter {
    /** Writes [file] as [format] to [target] (overwritten), via a temporary file so a failure leaves nothing half-written. */
    suspend fun export(file: RrdfFile, format: ExportFormat, target: File, timing: Timing = file.metadata.timing) = withContext(Dispatchers.IO) {
        val tmp = File(target.parentFile, ".${target.name}.part")
        try {
            tmp.bufferedWriter(Charsets.UTF_8, 1 shl 16).use { out ->
                when (format) {
                    ExportFormat.CSV_ALL -> CsvExporter.write(file, out)
                    ExportFormat.CSV_10HZ -> CsvExporter.write(file, out, rateHz = 10.0)
                    ExportFormat.GPX -> GpxExporter.write(file, out)
                    ExportFormat.KML -> KmlExporter.write(file, out, timing)
                }
            }
            if (target.exists() && !target.delete()) error("Cannot replace ${target.name}: is it open in another program?")
            if (!tmp.renameTo(target)) { tmp.copyTo(target, overwrite = true); tmp.delete() }
        } finally {
            tmp.delete()
        }
    }
}
