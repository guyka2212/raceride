package com.raceride.shared.analysis

import com.raceride.shared.analysis.corners.CornerDetector
import com.raceride.shared.analysis.jumps.JumpDetector
import com.raceride.shared.analysis.jumps.MotionAnalysis
import com.raceride.shared.analysis.timing.LocalFrame
import com.raceride.shared.format.RrdfFile
import com.raceride.shared.format.RrdfReader
import com.raceride.shared.io.ByteArraySink
import com.raceride.shared.io.ByteArraySource
import com.raceride.shared.sim.SessionSimulator
import com.raceride.shared.sim.SimResult
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertNotNull
import kotlin.test.assertTrue

class MotionAndCornersTest {
    private fun sim(kart: Boolean, seconds: Double = 180.0): Pair<RrdfFile, SimResult> {
        val sink = ByteArraySink()
        val cfg = if (kart) SessionSimulator.karting(seconds) else SessionSimulator.dirtbike(seconds)
        val truth = SessionSimulator.generate(sink, cfg)
        return RrdfReader.read(ByteArraySource(sink.toByteArray())) to truth
    }

    /**
     * A rounded square driven anticlockwise: four 100 m straights joined by quarter circles of radius [r],
     * at [v] m/s, 10 samples a second, [laps] times round.
     */
    private fun roundedSquare(r: Double = 20.0, v: Double = 15.0, laps: Int = 2): SessionTimeline {
        val frame = LocalFrame(45.0, 7.0)
        val side = 100.0
        val lap = 4 * side + 4 * (PI / 2 * r)
        val n = (laps * lap / v * 10).toInt()
        val lat = DoubleArray(n); val lon = DoubleArray(n); val gLat = FloatArray(n)
        for (i in 0 until n) {
            var s = (i * v / 10) % lap
            var x = 0.0; var y = 0.0; var heading = 0.0 // heading: angle of travel from +x, anticlockwise
            var turning = false
            for (k in 0 until 4) {
                if (s < side) { x += s * cos(heading); y += s * sin(heading); s = -1.0; break }
                x += side * cos(heading); y += side * sin(heading); s -= side
                val arc = PI / 2 * r
                if (s < arc) {
                    val a = s / r
                    // centre of the turn is to the left of travel
                    val cx = x - r * sin(heading); val cy = y + r * cos(heading)
                    x = cx + r * sin(heading + a); y = cy - r * cos(heading + a)
                    turning = true; s = -1.0; break
                }
                val cx = x - r * sin(heading); val cy = y + r * cos(heading)
                heading += PI / 2
                x = cx + r * sin(heading); y = cy - r * cos(heading)
                s -= arc
            }
            lat[i] = frame.lat(y); lon[i] = frame.lon(x)
            gLat[i] = if (turning) (v * v / r / Geo.G).toFloat() else 0f
        }
        fun nanF() = FloatArray(n) { Float.NaN }
        return SessionTimeline(
            startNs = 0, stepNs = 100_000_000L, lat = lat, lon = lon,
            speedMps = FloatArray(n) { v.toFloat() }, altitudeM = nanF(),
            distanceM = DoubleArray(n) { it * v / 10 }, gLong = FloatArray(n), gLat = gLat,
            leanDeg = nanF(), pitchDeg = nanF(), hAccM = FloatArray(n) { 3f },
        )
    }

    @Test fun findsTheFourCornersOfARoundedSquare() {
        val tl = roundedSquare()
        val lapM = 400 + 4 * (PI / 2 * 20.0)
        val corners = CornerDetector.detect(tl, 0, ((lapM + 60) / 1.5).toInt()) // one lap plus a bit of straight
        assertEquals(4, corners.size, "corners: ${corners.map { it.angleDeg }}")
        for (c in corners) {
            assertTrue(c.left, "corner ${c.n} should turn left")
            assertEquals(90.0, abs(c.angleDeg), 15.0)
            assertEquals(20.0, c.minRadiusM, 8.0)
            assertEquals(15.0 * 15.0 / 20.0 / Geo.G, c.stats.maxLatG, 0.05)
            assertEquals(15.0, c.stats.minMps, 0.01)
        }
        assertEquals((1..4).toList(), corners.map { it.n })
    }

    @Test fun straightLineHasNoCorners() {
        val frame = LocalFrame(45.0, 7.0)
        val n = 600
        fun nanF() = FloatArray(n) { Float.NaN }
        val tl = SessionTimeline(0, 100_000_000L, DoubleArray(n) { frame.lat(0.0) }, DoubleArray(n) { frame.lon(it * 1.5) },
            FloatArray(n) { 15f }, nanF(), DoubleArray(n) { it * 1.5 }, FloatArray(n), FloatArray(n), nanF(), nanF(), FloatArray(n) { 3f })
        assertTrue(CornerDetector.detect(tl).isEmpty())
    }

    @Test fun kartCornersAreNumberedTheSameOnEveryLap() {
        val (f, truth) = sim(kart = true)
        val tl = SessionTimeline.from(f)
        val a = SessionAnalysis.of(f, tl)
        assertEquals(truth.laps.size, a.laps.size)
        assertTrue(a.corners.size >= 3, "corners ${a.corners.size}")
        assertNotNull(a.referenceLap)
        for (lap in a.laps) {
            assertEquals(a.corners.size, lap.corners.size)
            val found = lap.corners.count { it != null }
            assertTrue(found >= a.corners.size - 1, "lap ${lap.lap.n}: $found of ${a.corners.size}")
            for (c in lap.corners.filterNotNull()) {
                assertTrue(c.minMps <= c.entryMps + 0.01 && c.minMps <= c.exitMps + 0.01)
                assertTrue(c.maxLatG in 0.3..3.0, "lat g ${c.maxLatG}")
            }
            assertTrue(lap.minCornerMps < lap.topSpeedMps)
        }
        // The theoretical best is never slower than the best lap.
        assertTrue(a.theoreticalBestNs == null || a.theoreticalBestNs!! <= a.bestLap!!.lap.lapNs)
    }

    @Test fun dirtBikeJumpsMatchTheSimulator() {
        val (f, truth) = sim(kart = false)
        val jumps = MotionAnalysis.jumps(f)
        assertEquals(truth.jumps.size, jumps.size, "found ${jumps.map { it.takeoffNs / 1e9 }} truth ${truth.jumps.map { it.takeoffNs / 1e9 }}")
        for ((t, j) in truth.jumps.zip(jumps)) {
            assertEquals(t.takeoffNs / 1e9, j.takeoffNs / 1e9, 0.1)
            assertEquals(t.airNs / 1e9, j.airNs / 1e9, 0.1)
            assertEquals(t.heightM, j.heightM, maxOf(0.3, t.heightM * 0.35))
            assertEquals(t.landingG, j.landingG, maxOf(0.5, t.landingG * 0.3))
        }
    }

    @Test fun kartHasNoJumps() {
        val (f, _) = sim(kart = true, seconds = 90.0)
        assertTrue(MotionAnalysis.jumps(f).isEmpty())
    }

    @Test fun droppedPhoneIsNotAJump() {
        val det = JumpDetector()
        det.onSpeed(0.0)
        var t = 0L
        repeat(100) { det.onAccel(t, 1.0); t += 10_000_000 }
        repeat(40) { det.onAccel(t, 0.02); t += 10_000_000 } // 0.4 s free fall
        repeat(10) { det.onAccel(t, 4.0); t += 10_000_000 }
        repeat(100) { det.onAccel(t, 1.0); t += 10_000_000 }
        assertTrue(det.jumps.isEmpty())
    }

    @Test fun shortBlipsAndShortDipsAreHandled() {
        val det = JumpDetector()
        det.onSpeed(12.0)
        var t = 0L
        fun feed(g: Double, ms: Int) = repeat(ms / 10) { det.onAccel(t, g); t += 10_000_000 }
        feed(1.0, 500)
        feed(0.1, 100) // too short to be a jump
        feed(1.0, 500)
        assertTrue(det.jumps.isEmpty())
        feed(0.05, 400); feed(0.9, 30); feed(0.05, 400) // one 0.83 s flight with a 30 ms bump inside
        feed(3.5, 50); feed(1.0, 600)
        assertEquals(1, det.jumps.size)
        val j = det.jumps.single()
        assertEquals(0.83, j.airNs / 1e9, 0.05)
        assertEquals(3.5, j.landingG, 0.3)
        assertEquals(Geo.G * 0.83 * 0.83 / 8, j.heightM, 0.15)
    }

    @Test fun dirtIsRougherThanTarmac() {
        val (dirt, _) = sim(kart = false, seconds = 120.0)
        val (kart, _) = sim(kart = true, seconds = 120.0)
        val rd = MotionAnalysis.roughness(dirt, SessionTimeline.from(dirt), MotionAnalysis.jumps(dirt))!!.score
        val rk = MotionAnalysis.roughness(kart, SessionTimeline.from(kart), emptyList())!!.score
        assertTrue(!rd.isNaN() && !rk.isNaN())
        assertTrue(rd > rk, "dirt $rd vs kart $rk")
    }

    @Test fun analysisFillsTheSummary() {
        val (f, truth) = sim(kart = false)
        val tl = SessionTimeline.from(f)
        val a = SessionAnalysis.of(f, tl)
        val s = a.applyTo(f.metadata.summary ?: return, isKarting = false)
        assertEquals(truth.jumps.size, s.jumpCount)
        assertTrue(a.roughness != null && a.lapAccuracyS > 0)
    }
}
