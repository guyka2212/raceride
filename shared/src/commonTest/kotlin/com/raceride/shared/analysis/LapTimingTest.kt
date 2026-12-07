package com.raceride.shared.analysis

import com.raceride.shared.analysis.timing.LapDetector
import com.raceride.shared.analysis.timing.LapTimer
import com.raceride.shared.analysis.timing.LocalFrame
import com.raceride.shared.analysis.timing.TimingEvent
import com.raceride.shared.analysis.timing.TimingLines
import com.raceride.shared.analysis.timing.SavedTrack
import com.raceride.shared.analysis.timing.TrackMatcher
import com.raceride.shared.format.LapSummary
import com.raceride.shared.format.RrdfReader
import com.raceride.shared.format.Timing
import com.raceride.shared.io.ByteArraySink
import com.raceride.shared.io.ByteArraySource
import com.raceride.shared.sim.SessionSimulator
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertNull
import kotlin.test.assertTrue

class LapTimingTest {
    private val lat0 = 45.0; private val lon0 = 7.0
    private val frame = LocalFrame(lat0, lon0)

    /** A circle of radius [r] m driven anticlockwise at [v] m/s, sampled at [rateHz], starting at angle -90° (bottom). */
    private fun circle(r: Double, v: Double, rateHz: Double, seconds: Double, phase: Double = 0.0): Triple<List<Long>, List<Double>, List<Double>> {
        val t = ArrayList<Long>(); val la = ArrayList<Double>(); val lo = ArrayList<Double>()
        var s = phase / rateHz
        while (s <= seconds) {
            val a = -PI / 2 + v * s / r
            t += (s * 1e9).toLong(); lo += frame.lon(r * cos(a)); la += frame.lat(r * sin(a))
            s += 1 / rateHz
        }
        return Triple(t, la, lo)
    }

    /** Line across the bottom of the circle; anticlockwise there means driving east. */
    private fun lineAtAngle(r: Double, angleRad: Double): com.raceride.shared.format.TimingLine {
        val x = r * cos(angleRad); val y = r * sin(angleRad)
        val bearing = (90 - (angleRad + PI / 2) * 180 / PI)
        return TimingLines.across(frame.lat(y), frame.lon(x), bearing, 20.0)
    }

    @Test fun interpolatesCrossingBetweenSlowFixes() {
        val r = 50.0; val v = 20.0 // lap = 2πr/v = 15.708 s
        val (t, la, lo) = circle(r, v, rateHz = 1.0, seconds = 70.0, phase = 0.37)
        val d = LapDetector.detect(t, la, lo, Timing(lineAtAngle(r, -PI / 2)))
        assertTrue(d.laps.size >= 3, "laps ${d.laps.size}")
        for (l in d.laps) assertEquals(2 * PI * r / v, l.lapNs / 1e9, 0.08) // chord vs arc at 1 Hz
        // First crossing at t = 2πr/v (the run starts just after the line).
        assertEquals(2 * PI * r / v, d.laps.first().startNs / 1e9, 0.08)
    }

    @Test fun ignoresCrossingsTheWrongWay() {
        val r = 50.0
        val (t, la, lo) = circle(r, 20.0, 10.0, 60.0, phase = 0.5)
        val reversed = TimingLines.reversed(lineAtAngle(r, -PI / 2))
        val timer = LapTimer(Timing(reversed))
        for (i in t.indices) timer.onFix(t[i], la[i], lo[i])
        assertTrue(timer.laps.isEmpty())
        // The offline detector accepts lines drawn the other way round and says so.
        val d = LapDetector.detect(t, la, lo, Timing(reversed))
        assertTrue(d.reversed && d.laps.isNotEmpty())
    }

    @Test fun sectorsAddUpAndTheoreticalBestUsesBestSectors() {
        val r = 50.0
        val (t, la, lo) = circle(r, 20.0, 10.0, 80.0, phase = 0.5)
        val timing = Timing(lineAtAngle(r, -PI / 2), listOf(lineAtAngle(r, 0.0), lineAtAngle(r, PI / 2)))
        val timer = LapTimer(timing)
        val events = t.indices.flatMap { timer.onFix(t[it], la[it], lo[it]) }
        assertTrue(timer.laps.isNotEmpty())
        for (l in timer.laps) {
            assertEquals(3, l.sectorsNs.size)
            assertEquals(l.lapNs, l.sectorsNs.sum())
            assertEquals(l.lapNs / 4.0, l.sectorsNs[0].toDouble(), 2e7) // quarter circle
        }
        assertEquals(timer.laps.size * 2, events.count { it is TimingEvent.SectorCompleted && it.lapN <= timer.laps.size })
        val laps = listOf(LapSummary(1, 0, 30, listOf(10, 10, 10)), LapSummary(2, 30, 29, listOf(12, 8, 9)))
        assertEquals(27L, LapTimer.theoreticalBest(laps))
        assertNull(LapTimer.theoreticalBest(listOf(LapSummary(1, 0, 30))))
    }

    @Test fun jitterOnTheLineDoesNotMakeShortLaps() {
        // Stand still on the line with GPS wandering across it.
        val line = TimingLines.across(lat0, lon0, 90.0, 20.0)
        val timer = LapTimer(Timing(line))
        for (i in 0 until 40) {
            val x = if (i % 2 == 0) -1.5 else 1.5
            timer.onFix(i * 500_000_000L, lat0, frame.lon(x))
        }
        assertTrue(timer.laps.isEmpty(), "laps ${timer.laps}")
    }

    @Test fun liveDeltaComparesWithBestLap() {
        val r = 50.0
        val timing = Timing(lineAtAngle(r, -PI / 2))
        val timer = LapTimer(timing)
        // Two laps at 20 m/s, then a slower lap at 18 m/s: half way round the delta is about +0.87 s.
        val fast = circle(r, 20.0, 10.0, 2 * 2 * PI * r / 20.0 + 0.05, phase = 0.5)
        for (i in fast.first.indices) timer.onFix(fast.first[i], fast.second[i], fast.third[i])
        assertNotNull(timer.bestLap)
        val tStart = fast.first.last()
        val lapStart = timer.lapStartNs!!
        var i = 1
        var delta: Long? = null
        while (true) {
            val s = i / 10.0
            val a = -PI / 2 + (20.0 * (tStart - lapStart) / 1e9 + 18.0 * s) / r
            timer.onFix(tStart + (s * 1e9).toLong(), frame.lat(r * sin(a)), frame.lon(r * cos(a)))
            if (a > -PI / 2 + PI) { delta = timer.lastDeltaNs; break }
            i++
        }
        val expected = PI * r / 18.0 - PI * r / 20.0
        assertEquals(expected, delta!! / 1e9, 0.1)
    }

    @Test fun simulatedKartLapsMatchTruth() {
        for (rate in listOf(10, 1)) {
            val sink = ByteArraySink()
            val truth = SessionSimulator.generate(sink, SessionSimulator.karting(180.0).copy(gpsRateHz = rate))
            val f = RrdfReader.read(ByteArraySource(sink.toByteArray()))
            val d = LapDetector.detect(f)
            assertEquals(truth.laps.size, d.laps.size, "laps at $rate Hz")
            val tol = if (rate >= 10) 0.1 else 0.4
            for ((a, b) in truth.laps.zip(d.laps)) assertTrue(abs(a.lapNs - b.lapNs) / 1e9 < tol, "lap ${a.n} at $rate Hz: ${a.lapNs} vs ${b.lapNs}")
        }
    }

    @Test fun acrossPutsPointAOnTheLeft() {
        val line = TimingLines.across(lat0, lon0, 0.0, 20.0) // driving north: left is west
        assertTrue(line.a.lon < lon0 && line.b.lon > lon0)
        assertEquals(0.0, TimingLines.bearingDeg(lat0, lon0, lat0 + 0.001, lon0), 1e-6)
        assertEquals(90.0, TimingLines.bearingDeg(lat0, lon0, lat0, lon0 + 0.001), 1e-6)
    }

    @Test fun savedTrackIsMatchedNearby() {
        val t = SavedTrack("1", "Home", Timing(TimingLines.across(lat0, lon0, 90.0)))
        assertEquals("Home", TrackMatcher.nearest(listOf(t), lat0 + 0.005, lon0)?.name) // ~550 m
        assertNull(TrackMatcher.nearest(listOf(t), lat0 + 0.05, lon0)) // ~5.5 km
    }
}
