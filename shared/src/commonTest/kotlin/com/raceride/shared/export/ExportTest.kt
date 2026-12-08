package com.raceride.shared.export

import com.raceride.shared.analysis.timing.LapDetector
import com.raceride.shared.format.EventCode
import com.raceride.shared.format.RrdfFile
import com.raceride.shared.format.RrdfReader
import com.raceride.shared.format.SessionType
import com.raceride.shared.format.StandardChannels
import com.raceride.shared.io.ByteArraySink
import com.raceride.shared.io.ByteArraySource
import com.raceride.shared.sim.GpxReader
import com.raceride.shared.sim.GpxReplay
import com.raceride.shared.sim.SessionSimulator
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ExportTest {
    private val kart: RrdfFile by lazy { sim { SessionSimulator.generate(it, SessionSimulator.karting(100.0)) } }

    private fun sim(gen: (ByteArraySink) -> Unit): RrdfFile {
        val sink = ByteArraySink(); gen(sink)
        return RrdfReader.read(ByteArraySource(sink.toByteArray()))
    }

    private fun csvRows(text: String) = text.split("\r\n").filter { it.isNotEmpty() }

    @Test fun numbersAreFixedPointAndLocaleFree() {
        assertEquals("-0.000012", Num.fixed(-0.0000123, 6))
        assertEquals("0.000000", Num.fixed(-0.0000001, 6))
        assertEquals("45.0705000", Num.fixed(45.0705, 7))
        assertEquals("1.5", Num.compact(1.5, 6))
        assertEquals("0", Num.compact(-0.0000001, 6))
        assertEquals("12", Num.compact(12.0, 3))
        assertEquals("\"a,b\"", Num.csv("a,b"))
        assertEquals("\"say \"\"hi\"\"\"", Num.csv("say \"hi\""))
    }

    @Test fun csvWithAllSamplesKeepsEveryValue() {
        val out = StringBuilder()
        CsvExporter.write(kart, out)
        val rows = csvRows(out.toString())
        val header = rows.first().split(',')
        assertEquals("time_s", header.first())
        assertEquals("event", header.last())
        assertTrue("gps.fix.lat [deg]" in header && "imu.accel.x [m/s^2]" in header, header.toString())
        // one row per distinct timestamp over all channels and events
        val stamps = kart.channels.values.filter { it.def.name != StandardChannels.EVENTS }.flatMap { it.timestamps.toList() } +
            kart.events.map { it.timestampNs }
        assertEquals(stamps.toSet().size, rows.size - 1)
        // the accel x column holds exactly the recorded values
        val ax = header.indexOf("imu.accel.x [m/s^2]")
        val acc = kart.channel(StandardChannels.IMU_ACCEL)!!
        val values = rows.drop(1).mapNotNull { r -> r.split(',').getOrNull(ax)?.takeIf { it.isNotEmpty() }?.toDouble() }
        assertEquals(acc.size, values.size)
        for (i in 0 until acc.size step 997) assertTrue(abs(values[i] - acc.columns[0][i]) < 1e-6)
        assertEquals(kart.events.count { it.code == EventCode.LAP }, rows.count { "LAP {" in it })
    }

    @Test fun resampledCsvHasOneRowPerSlot() {
        val out = StringBuilder()
        CsvExporter.write(kart, out, rateHz = 10.0)
        val rows = csvRows(out.toString())
        val expected = (kart.lastTimestampNs / 100_000_000L + 1).toInt()
        assertEquals(expected, rows.size - 1)
        val header = rows.first().split(',')
        val speed = header.indexOf("gps.fix.speed [m/s]")
        val mid = rows[rows.size / 2].split(',')
        assertEquals("${(rows.size / 2 - 1) / 10}.${(rows.size / 2 - 1) % 10}00000", mid[0])
        assertTrue(mid[speed].toDouble() > 3.0, "speed mid-session: ${mid[speed]}")
        assertTrue(rows.any { "LAP {" in it })
    }

    @Test fun gpxHasTheDrivingLineInUtc() {
        val out = StringBuilder()
        GpxExporter.write(kart, out)
        val text = out.toString()
        assertTrue(text.startsWith("<?xml") && text.trimEnd().endsWith("</gpx>"))
        val fixes = kart.channel(StandardChannels.GPS_FIX)!!.timestamps.count { it >= 0 }
        assertEquals(fixes, Regex("<trkpt ").findAll(text).count())
        // karting sample starts 2026-12-05T10:00:00+01:00 -> 09:00 UTC
        assertTrue("<time>2026-12-05T09:00:00" in text, text.take(400))
        assertTrue("<name>Sim Kart Circuit</name>" in text)
    }

    @Test fun kmlHasSpeedBandsAndTimingLines() {
        val out = StringBuilder()
        KmlExporter.write(kart, out)
        val text = out.toString()
        assertTrue("<name>Start/finish</name>" in text)
        assertTrue(Regex("<styleUrl>#b[0-4]</styleUrl>").findAll(text).count() > 3)
        assertTrue(text.trimEnd().endsWith("</kml>"))
    }

    @Test fun gpxReaderReadsWhatTheExporterWrites() {
        val out = StringBuilder()
        GpxExporter.write(kart, out)
        val track = GpxReader.parse(out.toString())
        val seg = TrackPoints.segments(kart).flatten()
        assertEquals("Sim Kart Circuit", track.name)
        assertEquals(seg.size, track.points.size)
        for (i in seg.indices step 50) {
            assertTrue(abs(seg[i].lat - track.points[i].lat) < 1e-6 && abs(seg[i].lon - track.points[i].lon) < 1e-6)
            val dt = track.points[i].timeNs!! - track.points[0].timeNs!!
            assertTrue(abs(dt - (seg[i].tNs - seg[0].tNs)) < 1_000_000L, "time $i")
        }
    }

    @Test fun gpxReplayGivesTheSameLaps() {
        val out = StringBuilder()
        GpxExporter.write(kart, out)
        val replay = sim { GpxReplay.generate(GpxReader.parse(out.toString()), it, SessionType.KARTING) }
        assertTrue(replay.header.simulated && replay.diagnostics.finalized)
        // calibration segment: 3 s of 1 g before t0
        val acc = replay.channel(StandardChannels.IMU_ACCEL)!!
        assertTrue(acc.timestamps.first() == -3_000_000_000L && abs(acc.columns[2][0] - 9.80665) < 0.2)
        val original = LapDetector.detect(kart).laps
        val replayed = LapDetector.detect(replay, kart.metadata.timing).laps
        assertEquals(original.size, replayed.size)
        original.zip(replayed).forEach { (a, b) -> assertTrue(abs(a.lapNs - b.lapNs) < 50_000_000L, "${a.lapNs} vs ${b.lapNs}") }
        // cornering shows up as lateral force on the phone's x axis
        val maxLat = (0 until acc.size).filter { acc.timestamps[it] > 0 }.maxOf { abs(acc.columns[0][it]) }
        assertTrue(maxLat in 8.0..25.0, "max lateral $maxLat m/s²")
    }

    @Test fun gpxWithoutTimesStillReplays() {
        val gpx = """<gpx><trk><name>No &amp; times</name><trkseg>
            <trkpt lat="45.0" lon="7.0"><ele>100</ele></trkpt>
            <trkpt lon="7.001" lat="45.0"/>
            <trkpt lat="45.001" lon="7.001"></trkpt>
            </trkseg></trk></gpx>"""
        val track = GpxReader.parse(gpx)
        assertEquals("No & times", track.name)
        assertEquals(3, track.points.size)
        val f = sim { GpxReplay.generate(track, it, SessionType.DIRTBIKE, assumedSpeedMps = 10.0) }
        // ~79 m + ~111 m at 10 m/s
        assertTrue(f.lastTimestampNs in 18_000_000_000L..20_000_000_000L, "${f.lastTimestampNs}")
        assertEquals(3 + 3, f.channel(StandardChannels.GPS_FIX)!!.size) // 3 calibration fixes + 3 points
    }
}
