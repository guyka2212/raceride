package com.raceride.shared.tools

import com.raceride.shared.format.RrdfException
import com.raceride.shared.format.RrdfReader
import com.raceride.shared.io.FileSource
import java.io.File

/** Dev tool: prints metadata, channels, events and diagnostics of .rrdf files. */
fun main(args: Array<String>) {
    for (path in args) {
        println("== $path")
        try {
            val f = FileSource(File(path)).use { RrdfReader.read(it) }
            val m = f.metadata
            println("  format ${f.header.major}.${f.header.minor}  ${if (f.header.simulated) "SIMULATED" else ""}")
            println("  ${m.type}  ${m.startTime}  track='${m.track.name}'  vehicle='${m.vehicle.name}'")
            println("  duration %.1f s".format(f.durationNs / 1e9))
            m.summary?.let { s ->
                println("  distance %.0f m, top %.1f km/h, avg %.1f km/h, maxLat %.2f g, maxBrake %.2f g, maxAccel %.2f g"
                    .format(s.distanceM ?: 0.0, (s.maxSpeedMps ?: 0.0) * 3.6, (s.avgSpeedMps ?: 0.0) * 3.6,
                        s.maxLatG ?: 0.0, s.maxBrakeG ?: 0.0, s.maxAccelG ?: 0.0))
                if (s.laps.isNotEmpty()) println("  laps: " + s.laps.joinToString { "%d:%.3fs".format(it.n, it.lapNs / 1e9) })
                s.jumpCount?.let { println("  jumps: $it, max air %.2f s".format((s.maxAirNs ?: 0) / 1e9)) }
            }
            for (c in f.channels.values) {
                val rate = if (c.size > 1) (c.size - 1) / ((c.timestamps.last() - c.timestamps.first()) / 1e9) else 0.0
                println("  ch %-3d %-18s %-4s %7d samples  %6.1f Hz  [%s]".format(c.def.id, c.def.name, c.def.valueType, c.size, rate, c.def.components.joinToString(",")))
            }
            println("  events: ${f.events.size} (" + f.events.groupingBy { it.name }.eachCount().entries.joinToString { "${it.key}=${it.value}" } + ")")
            val d = f.diagnostics
            println("  diagnostics: finalized=${d.finalized} index=${d.usedIndex} truncated=${d.truncated} corruptedBlocks=${d.corruptedBlocks} " +
                "corruptedRanges=${d.corruptedRanges.size} gaps=${d.sequenceGaps.size} unknownBlocks=${d.skippedUnknownBlocks} unknownChannels=${d.skippedUnknownChannels}")
            d.warnings.forEach { println("  warning: $it") }
        } catch (e: RrdfException) {
            println("  ERROR: ${e.message}")
        }
    }
}
