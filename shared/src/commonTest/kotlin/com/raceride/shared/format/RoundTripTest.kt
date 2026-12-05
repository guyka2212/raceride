package com.raceride.shared.format

import com.raceride.shared.io.ByteArraySource
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFalse
import kotlin.test.assertTrue

class RoundTripTest {
    @Test fun writeThenReadGivesBackEverySample() {
        val bytes = Fixtures.writeSmall().toByteArray()
        val f = RrdfReader.read(ByteArraySource(bytes))

        assertTrue(f.diagnostics.finalized)
        assertTrue(f.diagnostics.usedIndex)
        assertFalse(f.diagnostics.damaged)
        assertEquals("Test Track", f.metadata.track.name)
        assertEquals(SessionType.KARTING, f.metadata.type)

        val accel = f.channel(StandardChannels.IMU_ACCEL)!!
        assertEquals(3000, accel.size)
        for (i in 0 until 3000) {
            assertEquals(i * 10_000_000L, accel.timestamps[i])
            assertEquals(Fixtures.accelX(i), accel.columns[0][i], 1e-5)
            assertEquals(Fixtures.accelY(i), accel.columns[1][i], 1e-5)
        }
        val gps = f.channel(StandardChannels.GPS_FIX)!!
        assertEquals(300, gps.size)
        assertEquals(45.0 + 290 * 1e-6, gps.column("lat")!![29], 1e-12) // f64 is exact
        assertTrue(gps.column("bearing")!![0].isNaN())
        assertEquals(6, f.events.size)
        assertEquals("""{"i":500}""", f.events[1].json)
        assertEquals(29_990_000_000L, f.durationNs)
    }

    @Test fun sequentialScanGivesSameResultAsIndex() {
        val bytes = Fixtures.writeSmall().toByteArray()
        val indexed = RrdfReader.read(ByteArraySource(bytes))
        // Damage only the trailer: reader must fall back to scanning and still find everything.
        val noTrailer = bytes.copyOf().also { it[it.size - 1] = 0 }
        val scanned = RrdfReader.read(ByteArraySource(noTrailer))
        assertFalse(scanned.diagnostics.usedIndex)
        assertEquals(indexed.channels.mapValues { it.value.size }, scanned.channels.mapValues { it.value.size })
        assertEquals(indexed.events, scanned.events)
    }

    @Test fun metadataOnlyReadIsFastPathAndIncludesPatches() {
        val sink = com.raceride.shared.io.ByteArraySink()
        val w = RrdfWriter.create(sink, Fixtures.metadata(Fixtures.standardChannels))
        w.append(2, 0, 1.0, 2.0, 3.0)
        w.patchMetadata(buildJsonObject { put("user", buildJsonObject { put("title", "Morning run") }) })
        w.finish()
        val f = RrdfReader.readMetadata(ByteArraySource(sink.toByteArray()))
        assertEquals("Morning run", f.metadata.user.title)
        assertEquals(0L, f.metadata.durationNs)
        assertTrue(f.channels.values.all { it.size == 0 }) // data not loaded
    }

    @Test fun simulatedFlagIsStored() {
        val sink = com.raceride.shared.io.ByteArraySink()
        RrdfWriter.create(sink, Fixtures.metadata(Fixtures.standardChannels), simulated = true).finish()
        assertTrue(RrdfReader.read(ByteArraySource(sink.toByteArray())).header.simulated)
    }
}
