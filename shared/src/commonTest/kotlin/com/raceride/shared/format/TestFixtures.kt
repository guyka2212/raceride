package com.raceride.shared.format

import com.raceride.shared.io.ByteArraySink

object Fixtures {
    fun metadata(channels: List<ChannelDef>) = SessionMetadata(
        sessionId = "11111111-2222-4333-8444-555555555555",
        type = SessionType.KARTING,
        startTime = "2026-12-05T10:00:00.000+01:00",
        timeZone = "Europe/Rome",
        t0ElapsedRealtimeNs = 123_456_789L,
        track = TrackRef("Test Track"),
        vehicle = VehicleRef("Test Kart"),
        channels = channels,
    )

    val standardChannels = listOf(
        StandardChannels.gpsFix(1, 10.0),
        StandardChannels.accel(2),
        StandardChannels.pressure(3),
        StandardChannels.events(4),
    )

    /** Small deterministic session: 10 Hz GPS, 100 Hz accel, 10 Hz baro, a few events. */
    fun writeSmall(sink: ByteArraySink = ByteArraySink(), seconds: Int = 30, finish: Boolean = true,
                   options: WriterOptions = WriterOptions(maxSamplesPerChunk = 256)): ByteArraySink {
        val w = RrdfWriter.create(sink, metadata(standardChannels), options = options)
        for (i in 0 until seconds * 100) {
            val t = i * 10_000_000L
            w.append(2, t, accelX(i), accelY(i), 9.81)
            if (i % 10 == 0) {
                w.append(1, t, gps(i))
                w.append(3, t, 1013.0 - i * 0.001)
            }
            if (i % 500 == 0) w.event(4, t, EventCode.USER_MARKER, """{"i":$i}""")
            w.flushIfDue(t)
        }
        if (finish) w.finish() else w.flush()
        return sink
    }

    fun accelX(i: Int) = kotlin.math.sin(i / 50.0) * 3
    fun accelY(i: Int) = kotlin.math.cos(i / 70.0) * 2
    fun gps(i: Int) = doubleArrayOf(45.0 + i * 1e-6, 7.6 + i * 2e-6, 240.0, 192.0, 2.0, 3.0, 12.5, 0.3,
        if (i == 0) Double.NaN else 90.0, 2.0)
}
