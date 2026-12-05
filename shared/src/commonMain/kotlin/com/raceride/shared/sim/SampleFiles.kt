package com.raceride.shared.sim

import com.raceride.shared.format.BlockCodec
import com.raceride.shared.format.BlockType
import com.raceride.shared.format.FileHeader
import com.raceride.shared.format.RrdfReader
import com.raceride.shared.format.RrdfScanner
import com.raceride.shared.io.ByteArraySink
import com.raceride.shared.io.ByteArraySource
import com.raceride.shared.io.ByteWriter

/** Builds the sample files committed in /testdata (and used directly by tests). */
object SampleFiles {
    fun karting(durationS: Double = 180.0): ByteArray =
        ByteArraySink().also { SessionSimulator.generate(it, SessionSimulator.karting(durationS)) }.toByteArray()

    fun dirtbike(durationS: Double = 180.0): ByteArray =
        ByteArraySink().also { SessionSimulator.generate(it, SessionSimulator.dirtbike(durationS)) }.toByteArray()

    /** Simulates a battery death: the file is cut mid-block at [fraction] of its length. */
    fun truncated(file: ByteArray, fraction: Double = 0.6): ByteArray {
        var cut = (file.size * fraction).toInt()
        // make sure the cut lands inside a block, not on a boundary
        val src = ByteArraySource(file)
        val next = RrdfScanner.findNextBlock(src, cut.toLong())
        if (next != null && next == cut.toLong()) cut += 7
        // A crashed recording never got its FINALIZED flag.
        return file.copyOf(cut).also { FileHeader.encode(com.raceride.shared.format.Rrdf.FLAG_SIMULATED).copyInto(it) }
    }

    /** Flips bytes inside the payload of the DATA block nearest the middle of the file. */
    fun corrupted(file: ByteArray): ByteArray {
        val out = file.copyOf()
        val src = ByteArraySource(file)
        val off = RrdfScanner.findNextBlock(src, file.size / 2L) ?: error("no block found")
        val b = RrdfScanner.readBlockAt(src, off)!!
        val mid = (b.env.payloadOffset + b.env.storedLength / 2).toInt()
        for (i in 0 until 4) out[mid + i] = (out[mid + i].toInt() xor 0x5A).toByte()
        return out
    }

    /**
     * A file as a future v1.9 writer might produce it: higher minor version, an unknown block type,
     * an unknown metadata key, and a channel with an unknown value type (plus a chunk for it).
     * A v1.0 reader must open it and simply skip the unknown parts.
     */
    fun futureMinor(): ByteArray {
        val sink = ByteArraySink()
        SessionSimulator.generate(sink, SessionSimulator.karting(20.0, seed = 3))
        val base = sink.toByteArray()
        // Remove index + trailer so more blocks can be appended (the result is read by scanning).
        val (trailer, _) = RrdfScanner.readIndex(ByteArraySource(base))!!
        val out = ByteArraySink()
        out.append(base, 0, trailer.indexOffset.toInt())
        out.writeAt(0, FileHeader.encode(0, version = (1 shl 8) or 9))

        val channels = RrdfReader.readMetadata(ByteArraySource(base)).metadataJson["channels"].toString()
        val withExtra = channels.dropLast(1) +
            """,{"id":40,"name":"ext.future_sensor","components":["a"],"valueType":"q16","unit":"?"}]"""
        val patch = """{"futureField":{"hello":"from v1.9"},"channels":$withExtra}"""
        out.append(BlockCodec.encode(BlockType.METADATA_PATCH, patch.encodeToByteArray()))

        out.append(BlockCodec.encode(0x55, "unknown block type payload".encodeToByteArray()))

        val chunk = ByteWriter()
        chunk.u16(40); chunk.u16(0); chunk.i32(0); chunk.i32(2); chunk.i64(1_000_000_000L); chunk.varint(10_000_000L)
        chunk.u16(0x1234); chunk.u16(0x5678)
        out.append(BlockCodec.encode(BlockType.DATA, chunk.toByteArray()))
        return out.toByteArray()
    }

}
