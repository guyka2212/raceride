package com.raceride.shared.format

import com.raceride.shared.io.ByteReader
import com.raceride.shared.io.ByteWriter
import com.raceride.shared.io.Crc32
import com.raceride.shared.io.Deflate
import kotlinx.serialization.json.Json
import kotlin.random.Random
import kotlin.test.Test
import kotlin.test.assertContentEquals
import kotlin.test.assertEquals

class PrimitivesTest {
    @Test fun varintRoundTrip() {
        val values = listOf(0L, 1L, 127L, 128L, 300L, 10_000_000L, Int.MAX_VALUE.toLong(), Long.MAX_VALUE)
        val w = ByteWriter()
        values.forEach { w.varint(it) }
        val r = ByteReader(w.toByteArray())
        values.forEach { assertEquals(it, r.varint()) }
        assertEquals(0, r.remaining)
    }

    @Test fun crc32MatchesKnownVector() {
        // CRC32("123456789") = 0xCBF43926 (standard check value)
        assertEquals(0xCBF43926.toInt(), Crc32.of("123456789".encodeToByteArray()))
    }

    @Test fun deflateRoundTrip() {
        val data = ByteArray(100_000) { (it % 251 + Random(1).nextInt(3)).toByte() }
        assertContentEquals(data, Deflate.decompress(Deflate.compress(data), data.size))
    }

    @Test fun shuffleRoundTrip() {
        val data = ByteArray(4 * 37) { it.toByte() }
        assertContentEquals(data, ChunkCodec.unshuffle(ChunkCodec.shuffle(data, 4), 4))
    }

    @Test fun mergePatchFollowsRfc7386() {
        val target = Json.parseToJsonElement("""{"a":"b","c":{"d":"e","f":"g"}}""")
        val patch = Json.parseToJsonElement("""{"a":"z","c":{"f":null}}""")
        assertEquals(Json.parseToJsonElement("""{"a":"z","c":{"d":"e"}}"""), MergePatch.apply(target, patch))
    }
}
