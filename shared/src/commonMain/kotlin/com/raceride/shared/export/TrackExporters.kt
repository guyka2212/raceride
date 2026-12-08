package com.raceride.shared.export

import com.raceride.shared.format.RrdfFile
import com.raceride.shared.format.StandardChannels
import com.raceride.shared.format.Timing
import com.raceride.shared.format.TimingLine
import kotlin.time.Duration.Companion.nanoseconds
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** One GPS fix of the driving line. [altM] and [speedMps] are NaN when unknown. */
data class TrackPoint(val tNs: Long, val lat: Double, val lon: Double, val altM: Double, val speedMps: Double)

/** The driving line of a session, split where GPS was lost for more than [gapNs]. */
object TrackPoints {
    const val DEFAULT_GAP_NS = 5_000_000_000L

    fun segments(file: RrdfFile, gapNs: Long = DEFAULT_GAP_NS): List<List<TrackPoint>> {
        val gps = file.channel(StandardChannels.GPS_FIX) ?: return emptyList()
        val lat = gps.column("lat") ?: return emptyList()
        val lon = gps.column("lon") ?: return emptyList()
        val alt = gps.column("altMsl")
        val altE = gps.column("altEllipsoid")
        val speed = gps.column("speed")
        val segs = mutableListOf<MutableList<TrackPoint>>()
        var last = Long.MIN_VALUE
        for (i in 0 until gps.size) {
            val t = gps.timestamps[i]
            if (t < 0) continue // calibration: standing still before the start
            val la = lat[i]; val lo = lon[i]
            if (la.isNaN() || lo.isNaN()) continue
            if (segs.isEmpty() || t - last > gapNs) segs.add(mutableListOf())
            val a = alt?.get(i)?.takeUnless { it.isNaN() } ?: altE?.get(i) ?: Double.NaN
            segs.last() += TrackPoint(t, la, lo, a, speed?.get(i) ?: Double.NaN)
            last = t
        }
        return segs
    }

    /** UTC time of [tNs] as ISO-8601 ("2026-12-05T12:03:21.512Z"), or null if the start time cannot be read. */
    @OptIn(ExperimentalTime::class)
    fun utc(file: RrdfFile, tNs: Long): String? =
        runCatching { (Instant.parse(file.metadata.startTime) + tNs.nanoseconds).toString() }.getOrNull()

    fun title(file: RrdfFile): String = file.metadata.user.title ?: file.metadata.track.name
        ?: (if (file.metadata.type == "dirtbike") "Dirt bike session" else "Karting session")
}

/** GPX 1.1: one track (one segment per GPS-continuous stretch), times in UTC, elevation above sea level. */
object GpxExporter {
    fun write(file: RrdfFile, out: Appendable) {
        val name = Num.xml(TrackPoints.title(file))
        out.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        out.append("""<gpx version="1.1" creator="RaceRide" xmlns="http://www.topografix.com/GPX/1/1">""").append('\n')
        out.append("  <metadata><name>").append(name).append("</name>")
        TrackPoints.utc(file, 0)?.let { out.append("<time>").append(it).append("</time>") }
        out.append("</metadata>\n")
        out.append("  <trk>\n    <name>").append(name).append("</name>\n")
        out.append("    <type>").append(Num.xml(file.metadata.type)).append("</type>\n")
        for (seg in TrackPoints.segments(file)) {
            out.append("    <trkseg>\n")
            for (p in seg) {
                out.append("      <trkpt lat=\"").append(Num.fixed(p.lat, 7)).append("\" lon=\"").append(Num.fixed(p.lon, 7)).append("\">")
                if (!p.altM.isNaN()) out.append("<ele>").append(Num.fixed(p.altM, 1)).append("</ele>")
                TrackPoints.utc(file, p.tNs)?.let { out.append("<time>").append(it).append("</time>") }
                out.append("</trkpt>\n")
            }
            out.append("    </trkseg>\n")
        }
        out.append("  </trk>\n</gpx>\n")
    }
}

/**
 * KML for Google Earth and similar: the driving line split into speed bands (each band its own colour,
 * like the app's map), plus the start/finish and sector lines when they are set.
 */
object KmlExporter {
    /** Upper speed limit of each band in km/h, and its colour as KML aabbggrr. */
    private val bands = listOf(
        40.0 to "ffff8c2e",   // blue-ish
        60.0 to "ff8ce02e",   // green
        80.0 to "ff2ee0e0",   // yellow
        100.0 to "ff2e8cff",  // orange
        Double.MAX_VALUE to "ff3c3cff", // red
    )

    private fun band(speedMps: Double): Int {
        if (speedMps.isNaN()) return 0
        val kmh = speedMps * 3.6
        return bands.indexOfFirst { kmh < it.first }.coerceAtLeast(0)
    }

    private fun bandName(i: Int): String {
        val lo = if (i == 0) 0 else bands[i - 1].first.toInt()
        val hi = bands[i].first
        return if (hi == Double.MAX_VALUE) "$lo+ km/h" else "$lo–${hi.toInt()} km/h"
    }

    /** [timing] defaults to the lines saved in the file; pass the ones on screen to include unsaved edits. */
    fun write(file: RrdfFile, out: Appendable, timing: Timing = file.metadata.timing) {
        val name = Num.xml(TrackPoints.title(file))
        out.append("""<?xml version="1.0" encoding="UTF-8"?>""").append('\n')
        out.append("""<kml xmlns="http://www.opengis.net/kml/2.2">""").append("\n<Document>\n")
        out.append("  <name>").append(name).append("</name>\n")
        bands.forEachIndexed { i, (_, color) ->
            out.append("  <Style id=\"b$i\"><LineStyle><color>").append(color).append("</color><width>4</width></LineStyle></Style>\n")
        }
        out.append("  <Style id=\"line\"><LineStyle><color>ffffffff</color><width>3</width></LineStyle></Style>\n")
        out.append("  <Folder><name>Driving line</name>\n")
        for (seg in TrackPoints.segments(file)) {
            // Runs of consecutive points in the same band; neighbouring runs share their end point so the line is continuous.
            var start = 0
            while (start < seg.size - 1) {
                val b = band(seg[start].speedMps)
                var end = start + 1
                while (end < seg.size - 1 && band(seg[end].speedMps) == b) end++
                out.append("    <Placemark><name>").append(bandName(b)).append("</name><styleUrl>#b").append(b.toString())
                    .append("</styleUrl><LineString><tessellate>1</tessellate><coordinates>")
                for (k in start..end) coord(out, seg[k].lat, seg[k].lon).append(' ')
                out.append("</coordinates></LineString></Placemark>\n")
                start = end
            }
        }
        out.append("  </Folder>\n")
        val t = timing
        if (t.startFinish != null || t.sectors.isNotEmpty()) {
            out.append("  <Folder><name>Timing lines</name>\n")
            t.startFinish?.let { line(out, "Start/finish", it) }
            t.sectors.forEachIndexed { i, s -> line(out, "Sector line ${i + 1}", s) }
            out.append("  </Folder>\n")
        }
        out.append("</Document>\n</kml>\n")
    }

    private fun coord(out: Appendable, lat: Double, lon: Double): Appendable =
        out.append(Num.fixed(lon, 7)).append(',').append(Num.fixed(lat, 7))

    private fun line(out: Appendable, name: String, l: TimingLine) {
        out.append("    <Placemark><name>").append(name).append("</name><styleUrl>#line</styleUrl><LineString><coordinates>")
        coord(out, l.a.lat, l.a.lon).append(' ')
        coord(out, l.b.lat, l.b.lon)
        out.append("</coordinates></LineString></Placemark>\n")
    }
}
