package com.raceride.shared.format

import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class ChunkCodecTest {
    private fun roundTrip(type: ValueType, values: DoubleArray, scale: Double = 1.0, offset: Double = 0.0, shuffle: Boolean = true): DataChunk {
        val def = ChannelDef(7, "test", listOf("a", "b"), type.id, scale = scale, offset = offset)
        val n = values.size / 2
        val ts = LongArray(n) { 1_000L + it * 10_000_000L }
        val raw = ChunkCodec.encodeNumeric(def, 5, ts, n, values, shuffle)
        val chunk = ChunkCodec.decode(raw, def)
        assertEquals(5, chunk.sequence)
        assertEquals(ts.toList(), chunk.timestamps.toList())
        return chunk
    }

    @Test fun everyValueTypeRoundTrips() {
        val values = doubleArrayOf(0.0, 1.0, 2.0, 100.0, 3.0, Double.NaN, 4.0, 7.0)
        for (type in ValueType.entries.filter { it != ValueType.EVENT }) {
            val chunk = roundTrip(type, values)
            val a = chunk.columns!![0]; val b = chunk.columns!![1]
            for (i in 0 until 4) {
                assertEquals(values[i * 2], a[i], 1e-6, "$type comp a[$i]")
                val expected = values[i * 2 + 1]
                if (expected.isNaN()) assertTrue(b[i].isNaN(), "$type missing value") else assertEquals(expected, b[i], 1e-6, "$type comp b[$i]")
            }
        }
    }

    @Test fun scaledIntsKeepCentimetrePrecision() {
        val lat = 45.0705123
        val chunk = roundTrip(ValueType.I32, doubleArrayOf(lat, -7.6050987, lat + 1e-7, 0.0), scale = 1e-7)
        assertEquals(lat, chunk.columns!![0][0], 1e-7)
        assertEquals(-7.6050987, chunk.columns!![1][0], 1e-7)
    }

    @Test fun eventsRoundTrip() {
        val def = StandardChannels.events(9)
        val events = listOf(RrdfEvent(0, EventCode.CALIB_END), RrdfEvent(5, EventCode.LAP, """{"lap":1,"name":"ü"}"""))
        val chunk = ChunkCodec.decode(ChunkCodec.encodeEvents(9, 0, events), def)
        assertEquals(events, chunk.events)
    }
}
