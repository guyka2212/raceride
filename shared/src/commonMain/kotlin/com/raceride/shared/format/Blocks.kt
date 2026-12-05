package com.raceride.shared.format

import com.raceride.shared.io.ByteReader
import com.raceride.shared.io.ByteWriter
import com.raceride.shared.io.Crc32
import com.raceride.shared.io.Deflate
import com.raceride.shared.io.getIntLE
import com.raceride.shared.io.putIntLE

data class FileHeader(val major: Int, val minor: Int, val flags: Int, val crcOk: Boolean) {
    val finalized get() = flags and Rrdf.FLAG_FINALIZED != 0
    val simulated get() = flags and Rrdf.FLAG_SIMULATED != 0

    companion object {
        fun encode(flags: Int, version: Int = Rrdf.VERSION): ByteArray {
            val w = ByteWriter(Rrdf.HEADER_SIZE)
            w.u8(Rrdf.MAGIC_0.toInt()); w.u8(Rrdf.MAGIC_1.toInt()); w.u8(Rrdf.MAGIC_2.toInt()); w.u8(Rrdf.MAGIC_3.toInt())
            w.u16(version)
            w.u16(flags)
            w.i32(0)
            val b = w.toByteArray().copyOf(Rrdf.HEADER_SIZE)
            b.putIntLE(12, Crc32.of(b, 0, 12))
            return b
        }

        fun decode(b: ByteArray): FileHeader {
            if (b.size < Rrdf.HEADER_SIZE || b[0] != Rrdf.MAGIC_0 || b[1] != Rrdf.MAGIC_1 ||
                b[2] != Rrdf.MAGIC_2 || b[3] != Rrdf.MAGIC_3
            ) throw NotRrdfException("Not an RRDF file (bad magic)")
            val r = ByteReader(b, 4)
            val version = r.u16()
            val flags = r.u16()
            val crcOk = b.getIntLE(12) == Crc32.of(b, 0, 12)
            return FileHeader(version ushr 8, version and 0xFF, flags, crcOk)
        }
    }
}

/** Parsed 20-byte block envelope located at [offset]. */
data class BlockEnvelope(
    val offset: Long,
    val type: Int,
    val codec: Int,
    val flags: Int,
    val storedLength: Int,
    val rawLength: Int,
    val crc: Int,
) {
    val payloadOffset get() = offset + Rrdf.ENVELOPE_SIZE
    val end get() = payloadOffset + storedLength
}

object BlockCodec {

    /** Builds envelope + stored payload. Falls back to codec NONE when compression does not help. */
    fun encode(type: Int, raw: ByteArray, codec: Int = Codec.DEFLATE, level: Int = 6): ByteArray {
        require(raw.size <= Rrdf.MAX_BLOCK_BYTES) { "block too large: ${raw.size}" }
        var usedCodec = Codec.NONE
        var stored = raw
        if (codec == Codec.DEFLATE && raw.size >= 64) {
            val c = Deflate.compress(raw, level)
            if (c.size < raw.size) { stored = c; usedCodec = Codec.DEFLATE }
        }
        val out = ByteArray(Rrdf.ENVELOPE_SIZE + stored.size)
        Rrdf.SYNC.copyInto(out, 0)
        out[4] = type.toByte()
        out[5] = usedCodec.toByte()
        out[6] = 0; out[7] = 0
        out.putIntLE(8, stored.size)
        out.putIntLE(12, raw.size)
        stored.copyInto(out, Rrdf.ENVELOPE_SIZE)
        var crc = Crc32.update(0, out, 4, 12)
        crc = Crc32.update(crc, stored)
        out.putIntLE(16, crc)
        return out
    }

    /** Parses an envelope; null if the sync marker or the lengths are invalid. CRC is not checked here. */
    fun parseEnvelope(offset: Long, b: ByteArray, off: Int = 0): BlockEnvelope? {
        for (i in 0 until 4) if (b[off + i] != Rrdf.SYNC[i]) return null
        val stored = b.getIntLE(off + 8)
        val raw = b.getIntLE(off + 12)
        if (stored < 0 || stored > Rrdf.MAX_BLOCK_BYTES || raw < 0 || raw > Rrdf.MAX_BLOCK_BYTES) return null
        return BlockEnvelope(
            offset, b[off + 4].toInt() and 0xFF, b[off + 5].toInt() and 0xFF,
            (b[off + 6].toInt() and 0xFF) or ((b[off + 7].toInt() and 0xFF) shl 8),
            stored, raw, b.getIntLE(off + 16),
        )
    }

    fun crcMatches(envelopeBytes: ByteArray, envOff: Int, env: BlockEnvelope, stored: ByteArray): Boolean {
        var crc = Crc32.update(0, envelopeBytes, envOff + 4, 12)
        crc = Crc32.update(crc, stored)
        return crc == env.crc
    }

    /** Decompresses a stored payload. @throws IllegalStateException on unknown codec or bad data. */
    fun unpack(env: BlockEnvelope, stored: ByteArray): ByteArray = when (env.codec) {
        Codec.NONE -> stored.also { check(it.size == env.rawLength) { "raw length mismatch" } }
        Codec.DEFLATE -> Deflate.decompress(stored, env.rawLength)
        else -> error("unsupported codec ${env.codec}")
    }
}

/** One INDEX entry (spec §8). channelId/sequence/timestamps/sampleCount are 0 for non-DATA blocks. */
data class IndexEntry(
    val blockType: Int,
    val channelId: Int,
    val sequence: Long,
    val firstTs: Long,
    val lastTs: Long,
    val offset: Long,
    val sampleCount: Int,
)

object IndexCodec {
    fun encode(entries: List<IndexEntry>): ByteArray {
        val w = ByteWriter(4 + entries.size * Rrdf.INDEX_ENTRY_SIZE)
        w.i32(entries.size)
        for (e in entries) {
            w.u8(e.blockType); w.u8(0); w.u16(e.channelId); w.i32(e.sequence.toInt())
            w.i64(e.firstTs); w.i64(e.lastTs); w.i64(e.offset); w.i32(e.sampleCount)
        }
        return w.toByteArray()
    }

    fun decode(raw: ByteArray): List<IndexEntry> {
        val r = ByteReader(raw)
        val n = r.i32()
        check(n >= 0 && n.toLong() * Rrdf.INDEX_ENTRY_SIZE <= r.remaining) { "bad index count" }
        return List(n) {
            val type = r.u8(); r.u8()
            IndexEntry(type, r.u16(), r.u32(), r.i64(), r.i64(), r.i64(), r.i32())
        }
    }
}

data class Trailer(val indexOffset: Long, val lastTimestamp: Long, val blockCount: Int) {
    fun encode(): ByteArray {
        val w = ByteWriter(Rrdf.TRAILER_SIZE)
        w.i64(indexOffset); w.i64(lastTimestamp); w.i32(blockCount); w.i32(0)
        val b = w.toByteArray()
        val out = b.copyOf(Rrdf.TRAILER_SIZE)
        out.putIntLE(24, Crc32.of(b, 0, 24))
        Rrdf.TRAILER_MAGIC.copyInto(out, 28)
        return out
    }

    companion object {
        fun decode(b: ByteArray): Trailer? {
            if (b.size != Rrdf.TRAILER_SIZE) return null
            for (i in 0 until 4) if (b[28 + i] != Rrdf.TRAILER_MAGIC[i]) return null
            if (b.getIntLE(24) != Crc32.of(b, 0, 24)) return null
            val r = ByteReader(b)
            return Trailer(r.i64(), r.i64(), r.i32())
        }
    }
}
