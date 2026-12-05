package com.raceride.shared.format

import com.raceride.shared.io.ByteArraySink
import com.raceride.shared.io.ByteArraySource
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertTrue

class RecoveryTest {
    /** Unfinished (crashed) recording: no index, no trailer, still fully readable. */
    @Test fun unfinishedFileReadsCompletely() {
        val bytes = Fixtures.writeSmall(finish = false).toByteArray()
        val f = RrdfReader.read(ByteArraySource(bytes))
        assertTrue(!f.diagnostics.finalized && !f.diagnostics.truncated)
        assertEquals(3000, f.channel(StandardChannels.IMU_ACCEL)!!.size)
        assertEquals(29_990_000_000L, f.durationNs) // derived from data
    }

    /** Cut the file at many points: it must always open and keep every complete chunk before the cut. */
    @Test fun truncatedAnywhereStillOpens() {
        val bytes = Fixtures.writeSmall(finish = false).toByteArray()
        val metaEnd = RrdfScanner.readBlockAt(ByteArraySource(bytes), Rrdf.HEADER_SIZE.toLong())!!.env.end.toInt()
        var previous = -1
        var cut = metaEnd
        while (cut <= bytes.size) {
            val f = RrdfReader.read(ByteArraySource(bytes.copyOf(cut)))
            val n = f.channel(StandardChannels.IMU_ACCEL)!!.size
            assertTrue(n >= previous, "samples must not decrease as the cut moves later (cut=$cut)")
            if (cut < bytes.size) assertTrue(f.diagnostics.truncated || n == 3000 || f.diagnostics.corruptedRanges.isEmpty())
            previous = n
            cut += 997
        }
        assertEquals(3000, RrdfReader.read(ByteArraySource(bytes)).channel(StandardChannels.IMU_ACCEL)!!.size)
    }

    @Test fun cutInsideMetadataIsUnrecoverable() {
        val bytes = Fixtures.writeSmall(finish = false).toByteArray()
        assertFailsWith<UnrecoverableFileException> { RrdfReader.read(ByteArraySource(bytes.copyOf(30))) }
        assertFailsWith<NotRrdfException> { RrdfReader.read(ByteArraySource(bytes.copyOf(10))) }
    }

    @Test fun corruptedChunkIsSkippedAndReported() {
        val bytes = Fixtures.writeSmall().toByteArray()
        val src = ByteArraySource(bytes)
        // corrupt the payload of a DATA block in the middle
        val off = RrdfScanner.findNextBlock(src, bytes.size / 2L)!!
        val b = RrdfScanner.readBlockAt(src, off)!!
        val damaged = bytes.copyOf()
        val mid = (b.env.payloadOffset + b.env.storedLength / 2).toInt()
        damaged[mid] = (damaged[mid].toInt() xor 0xFF).toByte()

        val f = RrdfReader.read(ByteArraySource(damaged))
        assertTrue(f.diagnostics.damaged)
        assertTrue(f.diagnostics.corruptedBlocks == 1 || f.diagnostics.corruptedRanges.size == 1)
        val total = f.channels.values.sumOf { it.size } + f.events.size
        val original = RrdfReader.read(src)
        val originalTotal = original.channels.values.sumOf { it.size } + original.events.size
        assertTrue(total in (originalTotal - 256) until originalTotal, "exactly one chunk lost")
        assertTrue(f.diagnostics.sequenceGaps.isNotEmpty())
    }

    @Test fun corruptedEnvelopeResyncsToNextBlock() {
        val bytes = Fixtures.writeSmall(finish = false).toByteArray()
        val src = ByteArraySource(bytes)
        val off = RrdfScanner.findNextBlock(src, bytes.size / 3L)!!.toInt()
        val damaged = bytes.copyOf()
        damaged[off + 9] = 0x7F // storedLength becomes absurd
        val f = RrdfReader.read(ByteArraySource(damaged))
        assertEquals(1, f.diagnostics.corruptedRanges.size)
        assertTrue(!f.diagnostics.truncated)
        assertTrue(f.channel(StandardChannels.IMU_ACCEL)!!.size >= 3000 - 256)
    }

    @Test fun resumeAfterCrashContinuesTheSameFile() {
        val sink = ByteArraySink()
        Fixtures.writeSmall(sink, seconds = 10, finish = false)
        // simulate a half-written block at the end
        sink.append(byteArrayOf(0xAA.toByte(), 0x52, 0x42, 0x4B, 0x10, 1, 0))

        val w = RrdfWriter.resume(sink)
        val resumeAt = 15_000_000_000L
        w.event(resumeAt, EventCode.RECORDING_RESUMED, """{"gapNs":5000000000}""")
        for (i in 0 until 100) w.append(2, resumeAt + i * 10_000_000L, 1.0, 2.0, 3.0)
        w.finish()

        val f = RrdfReader.read(ByteArraySource(sink.toByteArray()))
        assertTrue(f.diagnostics.finalized)
        assertTrue(!f.diagnostics.damaged, "sequences continue without gaps: ${f.diagnostics}")
        assertEquals(1100, f.channel(StandardChannels.IMU_ACCEL)!!.size)
        assertEquals(EventCode.RECORDING_RESUMED, f.events.last().code)
    }

    @Test fun editingFinalizedFileRewritesIndex() {
        val sink = Fixtures.writeSmall(seconds = 5)
        val w = RrdfWriter.resume(sink)
        w.patchMetadata(kotlinx.serialization.json.buildJsonObject {
            put("track", kotlinx.serialization.json.buildJsonObject { put("name", kotlinx.serialization.json.JsonPrimitive("Renamed")) })
        })
        w.finish()
        val f = RrdfReader.read(ByteArraySource(sink.toByteArray()))
        assertTrue(f.diagnostics.usedIndex && f.diagnostics.finalized && !f.diagnostics.damaged)
        assertEquals("Renamed", f.metadata.track.name)
        assertEquals(500, f.channel(StandardChannels.IMU_ACCEL)!!.size)
    }
}
