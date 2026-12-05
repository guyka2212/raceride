package com.raceride.shared.sim

import com.raceride.shared.format.EventCode
import com.raceride.shared.format.RrdfReader
import com.raceride.shared.format.StandardChannels
import com.raceride.shared.io.ByteArraySink
import com.raceride.shared.io.ByteArraySource
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class SimulatorTest {
    @Test fun kartingSessionIsPlausible() {
        val sink = ByteArraySink()
        val r = SessionSimulator.generate(sink, SessionSimulator.karting(120.0))
        val f = RrdfReader.read(ByteArraySource(sink.toByteArray()))
        assertTrue(f.header.simulated && f.diagnostics.finalized && !f.diagnostics.damaged)
        assertTrue(r.laps.size >= 2, "laps: ${r.laps.size}")
        r.laps.forEach { assertTrue(it.lapNs in 25_000_000_000L..70_000_000_000L, "lap ${it.lapNs}") }
        assertEquals(r.laps.size, f.events.count { it.code == EventCode.LAP })
        val maxKmh = r.summary.maxSpeedMps!! * 3.6
        assertTrue(maxKmh in 60.0..100.0, "max $maxKmh km/h")
        assertTrue(r.summary.maxLatG!! in 1.0..2.5, "maxLat ${r.summary.maxLatG}")
        // ~100 Hz accel including 3 s calibration
        assertEquals(12_301, f.channel(StandardChannels.IMU_ACCEL)!!.size)
        // accelerometer magnitude at rest ~ 1 g during calibration
        val acc = f.channel(StandardChannels.IMU_ACCEL)!!
        val m = hypot(hypot(acc.columns[0][10], acc.columns[1][10]), acc.columns[2][10])
        assertTrue(abs(m - 9.81) < 0.5, "rest magnitude $m")
    }

    @Test fun dirtbikeHasJumpsAndGpsDropout() {
        val sink = ByteArraySink()
        val r = SessionSimulator.generate(sink, SessionSimulator.dirtbike(150.0))
        val f = RrdfReader.read(ByteArraySource(sink.toByteArray()))
        assertTrue(r.jumps.isNotEmpty())
        r.jumps.forEach { assertTrue(it.airNs in 300_000_000L..2_500_000_000L && it.landingG > 2.0) }
        assertEquals(1, f.events.count { it.code == EventCode.GPS_LOST })
        assertEquals(1, f.events.count { it.code == EventCode.GPS_REGAINED })
        assertTrue(f.metadata.timing.startFinish == null)
    }

    @Test fun simulatorIsDeterministic() {
        val a = SampleFiles.karting(20.0)
        val b = SampleFiles.karting(20.0)
        assertTrue(a.contentEquals(b))
    }
}
