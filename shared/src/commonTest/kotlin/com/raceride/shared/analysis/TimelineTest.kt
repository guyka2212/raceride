package com.raceride.shared.analysis

import com.raceride.shared.format.RrdfFile
import com.raceride.shared.format.RrdfReader
import com.raceride.shared.format.StandardChannels
import com.raceride.shared.io.ByteArraySource
import com.raceride.shared.sim.SampleFiles
import kotlin.math.abs
import kotlin.math.sin
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class TimelineTest {
    private val kart: RrdfFile by lazy { RrdfReader.read(ByteArraySource(SampleFiles.karting())) }
    private val dirt: RrdfFile by lazy { RrdfReader.read(ByteArraySource(SampleFiles.dirtbike())) }
    private val kartTl by lazy { SessionTimeline.from(kart) }

    @Test fun gridCoversTheSessionAt50Hz() {
        val tl = kartTl
        assertEquals(20_000_000L, tl.stepNs)
        assertEquals(kart.durationNs / tl.stepNs + 1, tl.size.toLong())
        assertTrue(tl.hasPosition && tl.hasAccel && tl.hasAttitude && tl.hasAltitude)
    }

    @Test fun gpsValuesMatchAtFixTimes() {
        val tl = kartTl
        val gps = kart.channel(StandardChannels.GPS_FIX)!!
        val lat = gps.column("lat")!!; val speed = gps.column("speed")!!
        var checked = 0
        for (k in 0 until gps.size step 37) {
            val t = gps.timestamps[k]
            if (t < 0) continue
            assertEquals(lat[k], tl.interpolate(tl.lat, t), 1e-7)
            assertEquals(speed[k], tl.interpolate(tl.speedMps, t), 0.01)
            checked++
        }
        assertTrue(checked > 20)
    }

    @Test fun distanceAgreesWithSessionStats() {
        val tl = kartTl
        val stats = SessionStats.fromFile(kart)
        val d = tl.distanceM.last()
        assertTrue(abs(d - stats.distanceM!!) / stats.distanceM!! < 0.02, "timeline $d vs stats ${stats.distanceM}")
    }

    @Test fun smoothedAccelerationMatchesSummaryMaxima() {
        val tl = kartTl
        val stats = SessionStats.fromFile(kart)
        val maxLat = tl.gLat.maxOf { if (it.isNaN()) 0f else abs(it) }
        assertEquals(stats.maxLatG!!, maxLat.toDouble(), 0.1)
    }

    @Test fun dirtBikeLeanIsInDegrees() {
        val tl = SessionTimeline.from(dirt)
        val maxLean = tl.leanDeg.maxOf { if (it.isNaN()) 0f else abs(it) }
        assertTrue(maxLean in 15f..70f, "max lean $maxLean")
    }

    @Test fun gapsBecomeNaN() {
        val ts = longArrayOf(0, 1_000_000_000, 6_000_000_000, 7_000_000_000)
        val col = com.raceride.shared.format.DoubleColumn(doubleArrayOf(0.0, 1.0, 6.0, 7.0))
        val out = Resample.linear(ts, col, 0, 500_000_000, 15, 3_000_000_000)
        assertEquals(0.5, out[1], 1e-9)
        assertTrue(out[6].isNaN()) // t = 3 s, inside the 5 s gap
        assertEquals(6.5, out[13], 1e-9)
    }

    @Test fun lttbKeepsEndsAndPeaks() {
        val n = 100_000
        val y = DoubleArray(n) { sin(it / 500.0) }
        y[54_321] = 50.0
        val idx = Downsample.lttb(0, n, 1000, { it.toDouble() }, { y[it] })
        assertEquals(1000, idx.size)
        assertEquals(0, idx.first()); assertEquals(n - 1, idx.last())
        assertTrue(54_321 in idx)
        assertTrue(idx.toList().zipWithNext().all { (a, b) -> a < b })
    }

    @Test fun chartDownsamplingSplitsAtGaps() {
        val y = FloatArray(1000) { if (it in 400..499) Float.NaN else it.toFloat() }
        val runs = Downsample.forChart(y, 0, y.size, 100)
        assertEquals(2, runs.size)
        assertTrue(runs.all { r -> r.all { !y[it].isNaN() } })
    }

    @Test fun speedBandsAddUpToMovingTime() {
        val tl = kartTl
        val bands = Distribution.speedBands(tl)
        val moving = tl.speedMps.count { it > SessionStats.MOVING_MPS } * tl.stepNs
        assertEquals(moving, bands.totalNs)
        assertTrue(bands.edges.size >= 3)
    }
}
