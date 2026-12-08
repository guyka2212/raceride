package com.raceride.app.data.storage

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import com.raceride.shared.format.RrdfReader
import com.raceride.shared.format.SessionType
import com.raceride.shared.io.ByteArraySink
import com.raceride.shared.io.ByteArraySource
import com.raceride.shared.sim.GpxReader
import com.raceride.shared.sim.GpxReplay
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import java.io.File

/**
 * Ride simulator input (debug builds): a recorded .rrdf or a .gpx track picked by the user is stored in
 * app storage as a .rrdf the simulator replays. GPX tracks are converted with [GpxReplay] (IMU data derived
 * from the path). The simulator source is then "file:<path>".
 */
class SimulatorImporter(private val context: Context) {
    private val dir get() = File(context.filesDir, "simulator").apply { mkdirs() }

    data class Imported(val source: String, val label: String, val note: String)

    suspend fun import(uri: Uri): Imported = withContext(Dispatchers.IO) {
        val name = displayName(uri) ?: "picked file"
        val bytes = context.contentResolver.openInputStream(uri)?.use { it.readBytes() } ?: error("Cannot read $name")
        require(bytes.size <= MAX_BYTES) { "$name is larger than ${MAX_BYTES / 1_000_000} MB." }
        val base = name.substringBeforeLast('.').replace(Regex("[^A-Za-z0-9 _.-]"), "_").take(60).ifBlank { "track" }
        val target = File(dir, "$base.rrdf")
        val note = if (bytes.size >= 4 && String(bytes, 0, 4, Charsets.US_ASCII) == "RRDF") {
            val f = RrdfReader.read(ByteArraySource(bytes)) // refuses files that are not readable
            target.writeBytes(bytes)
            "Replays ${name}: ${f.channels.size} channels, ${f.durationNs / 1_000_000_000} s."
        } else {
            val track = GpxReader.parse(bytes.toString(Charsets.UTF_8))
            require(track.points.size >= 2) { "$name is neither a .rrdf file nor a GPX track with points." }
            val sink = ByteArraySink()
            val r = GpxReplay.generate(track, sink, SessionType.KARTING)
            target.writeBytes(sink.toByteArray())
            "Converted GPX ${name}: ${r.gpsFixes} points, ${"%.1f".format(r.distanceM / 1000)} km, " +
                "${r.durationNs / 1_000_000_000} s. Motion sensors are derived from GPS (smooth, no bumps or lean)."
        }
        Imported("$FILE_PREFIX${target.absolutePath}", name, note)
    }

    private fun displayName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) c.getString(0) else null
        }
    }.getOrNull()

    companion object {
        const val FILE_PREFIX = "file:"
        private const val MAX_BYTES = 200_000_000

        /** Chip label for a simulator source. */
        fun label(source: String): String =
            if (source.startsWith(FILE_PREFIX)) File(source.removePrefix(FILE_PREFIX)).nameWithoutExtension
            else if (source.startsWith("kart")) "Kart sample" else "Dirt sample"
    }
}
