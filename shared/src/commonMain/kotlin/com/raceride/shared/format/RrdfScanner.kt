package com.raceride.shared.format

import com.raceride.shared.io.RandomAccessSource
import com.raceride.shared.io.readFully

/** A CRC-verified block: envelope plus its stored (possibly compressed) payload. */
class VerifiedBlock(val env: BlockEnvelope, val stored: ByteArray) {
    fun raw(): ByteArray = BlockCodec.unpack(env, stored)
}

class WalkResult(
    /** Bytes after the last valid block that do not form a valid block (a cut-off write). */
    val truncated: Boolean,
    /** Byte ranges skipped because they failed validation, followed by valid data. */
    val corruptedRanges: List<LongRange>,
    /** End offset of the last valid block (where an append may resume). */
    val validEnd: Long,
    val trailerAtEnd: Boolean,
)

/** Low-level block access: header, trailer/index fast path, and the recovering sequential walk. */
object RrdfScanner {

    fun readHeader(src: RandomAccessSource): FileHeader {
        val b = src.readFully(0, Rrdf.HEADER_SIZE) ?: throw NotRrdfException("File too short to be RRDF")
        val h = FileHeader.decode(b)
        if (h.major != Rrdf.VERSION_MAJOR) throw UnsupportedVersionException(h.major, h.minor)
        return h
    }

    /** Reads and CRC-checks the block at [offset]; null if invalid or cut off by EOF. */
    fun readBlockAt(src: RandomAccessSource, offset: Long): VerifiedBlock? {
        val envBytes = src.readFully(offset, Rrdf.ENVELOPE_SIZE) ?: return null
        val env = BlockCodec.parseEnvelope(offset, envBytes) ?: return null
        if (env.end > src.size) return null
        val stored = src.readFully(env.payloadOffset, env.storedLength) ?: return null
        if (!BlockCodec.crcMatches(envBytes, 0, env, stored)) return null
        return VerifiedBlock(env, stored)
    }

    /** Fast path: a valid trailer pointing at a valid INDEX block that ends right before it. */
    fun readIndex(src: RandomAccessSource): Pair<Trailer, List<IndexEntry>>? {
        if (src.size < Rrdf.HEADER_SIZE + Rrdf.ENVELOPE_SIZE + Rrdf.TRAILER_SIZE) return null
        val trailerOffset = src.size - Rrdf.TRAILER_SIZE
        val trailer = Trailer.decode(src.readFully(trailerOffset, Rrdf.TRAILER_SIZE) ?: return null) ?: return null
        if (trailer.indexOffset < Rrdf.HEADER_SIZE || trailer.indexOffset >= trailerOffset) return null
        val block = readBlockAt(src, trailer.indexOffset) ?: return null
        if (block.env.type != BlockType.INDEX || block.env.end != trailerOffset) return null
        val entries = runCatching { IndexCodec.decode(block.raw()) }.getOrNull() ?: return null
        return trailer to entries
    }

    /**
     * Walks every block from [start], calling [visitor] for each valid one in file order.
     * Invalid regions are skipped by searching for the next valid sync marker.
     */
    fun walk(src: RandomAccessSource, start: Long = Rrdf.HEADER_SIZE.toLong(), visitor: (VerifiedBlock) -> Unit): WalkResult {
        val size = src.size
        var pos = start
        var validEnd = start
        var truncated = false
        var trailerAtEnd = false
        val corrupted = ArrayList<LongRange>()
        while (pos < size) {
            if (size - pos == Rrdf.TRAILER_SIZE.toLong()) {
                val t = src.readFully(pos, Rrdf.TRAILER_SIZE)?.let { Trailer.decode(it) }
                if (t != null) { trailerAtEnd = true; break }
            }
            val block = readBlockAt(src, pos)
            if (block != null) {
                visitor(block)
                pos = block.env.end
                validEnd = pos
                continue
            }
            val next = findNextBlock(src, pos + 1)
            if (next == null) {
                truncated = true
                break
            }
            corrupted += pos until next
            pos = next
        }
        return WalkResult(truncated, corrupted, validEnd, trailerAtEnd)
    }

    /** Offset of the next CRC-valid block at or after [from], or null. */
    fun findNextBlock(src: RandomAccessSource, from: Long): Long? {
        val window = 1 shl 20
        var base = from
        val size = src.size
        while (base < size - Rrdf.ENVELOPE_SIZE + 1) {
            val len = minOf(window.toLong(), size - base).toInt()
            val buf = src.readFully(base, len) ?: return null
            for (i in 0..len - 4) {
                if (buf[i] == Rrdf.SYNC[0] && buf[i + 1] == Rrdf.SYNC[1] &&
                    buf[i + 2] == Rrdf.SYNC[2] && buf[i + 3] == Rrdf.SYNC[3]
                ) {
                    if (readBlockAt(src, base + i) != null) return base + i
                }
            }
            if (len < window) return null
            base += len - 3
        }
        return null
    }
}
