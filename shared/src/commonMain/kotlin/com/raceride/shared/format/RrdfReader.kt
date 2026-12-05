package com.raceride.shared.format

import com.raceride.shared.io.RandomAccessSource
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.jsonObject

/** All samples of one channel, concatenated in time order. */
class ChannelSeries(val def: ChannelDef, val timestamps: LongArray, val columns: List<Column>) {
    val size get() = timestamps.size
    fun column(name: String): Column? = def.components.indexOf(name).takeIf { it >= 0 }?.let { columns[it] }
}

data class SequenceGap(val channelId: Int, val expected: Long, val actual: Long)

data class Diagnostics(
    val finalized: Boolean,
    val usedIndex: Boolean,
    val truncated: Boolean,
    val headerCrcOk: Boolean,
    val corruptedRanges: List<LongRange>,
    val corruptedBlocks: Int,
    val sequenceGaps: List<SequenceGap>,
    val skippedUnknownBlocks: Int,
    val skippedUnknownChannels: Set<Int>,
    val warnings: List<String>,
) {
    /** True if anything was lost or skipped because of damage (unknown-but-valid data does not count). */
    val damaged get() = truncated || corruptedRanges.isNotEmpty() || corruptedBlocks > 0 || sequenceGaps.isNotEmpty()
}

class RrdfFile(
    val header: FileHeader,
    /** Merged metadata JSON, including keys this version does not know. */
    val metadataJson: JsonObject,
    val metadata: SessionMetadata,
    val channels: Map<Int, ChannelSeries>,
    val events: List<RrdfEvent>,
    val diagnostics: Diagnostics,
) {
    fun channel(name: String): ChannelSeries? = channels.values.firstOrNull { it.def.name == name }

    val lastTimestampNs: Long
        get() = maxOf(channels.values.maxOfOrNull { it.timestamps.lastOrNull() ?: 0L } ?: 0L, events.lastOrNull()?.timestampNs ?: 0L)

    /** Duration from metadata if the session ended cleanly, else derived from the data. */
    val durationNs: Long get() = metadata.durationNs ?: metadata.summary?.durationNs ?: lastTimestampNs
}

object RrdfReader {

    /** Reads the whole file, recovering from truncation and corruption where possible. */
    fun read(src: RandomAccessSource): RrdfFile = readInternal(src, loadData = true)

    /** Reads only header + metadata (+ patches). Fast on finalized files thanks to the index. */
    fun readMetadata(src: RandomAccessSource): RrdfFile = readInternal(src, loadData = false)

    private fun readInternal(src: RandomAccessSource, loadData: Boolean): RrdfFile {
        val header = RrdfScanner.readHeader(src)
        val warnings = ArrayList<String>()
        if (!header.crcOk) warnings += "Header checksum mismatch (ignored)"

        val metaBlocks = ArrayList<VerifiedBlock>()
        val dataBlocks = ArrayList<VerifiedBlock>()
        var unknownBlocks = 0
        var corruptedBlocks = 0
        var truncated = false
        var corruptedRanges: List<LongRange> = emptyList()
        var usedIndex = false

        fun accept(b: VerifiedBlock) {
            when (b.env.type) {
                BlockType.METADATA, BlockType.METADATA_PATCH -> metaBlocks += b
                BlockType.DATA -> if (loadData) dataBlocks += b
                BlockType.INDEX -> Unit
                else -> unknownBlocks++
            }
        }

        val index = RrdfScanner.readIndex(src)
        if (index != null) {
            usedIndex = true
            for (e in index.second) {
                if (!loadData && e.blockType == BlockType.DATA) continue
                val b = RrdfScanner.readBlockAt(src, e.offset)
                if (b == null || b.env.type != e.blockType) corruptedBlocks++ else accept(b)
            }
        } else {
            if (header.finalized) warnings += "File is marked finalized but its index is missing or damaged; scanned sequentially"
            val walk = RrdfScanner.walk(src) { accept(it) }
            truncated = walk.truncated
            corruptedRanges = walk.corruptedRanges
        }

        // --- metadata --------------------------------------------------------------------------
        val first = metaBlocks.firstOrNull()
        if (first == null || first.env.type != BlockType.METADATA || first.env.offset != Rrdf.HEADER_SIZE.toLong()) {
            throw UnrecoverableFileException("The metadata block is missing or damaged; channels cannot be interpreted")
        }
        var merged: JsonElement = parseJson(first) ?: throw UnrecoverableFileException("Metadata JSON is invalid")
        for (p in metaBlocks.drop(1).sortedBy { it.env.offset }) {
            if (p.env.type != BlockType.METADATA_PATCH) { warnings += "Extra METADATA block at ${p.env.offset} ignored"; continue }
            val patch = parseJson(p)
            if (patch == null) corruptedBlocks++ else merged = MergePatch.apply(merged, patch)
        }
        val metaJson = merged.jsonObject
        val metadata = runCatching { SessionMetadata.fromJson(metaJson) }
            .getOrElse { throw UnrecoverableFileException("Metadata is incomplete: ${it.message}") }

        // --- data ------------------------------------------------------------------------------
        val defs = metadata.channels.associateBy { it.id }
        val chunksByChannel = LinkedHashMap<Int, MutableList<DataChunk>>()
        val unknownChannels = LinkedHashSet<Int>()
        val gaps = ArrayList<SequenceGap>()
        val nextSeq = HashMap<Int, Long>()
        for (b in dataBlocks.sortedBy { it.env.offset }) {
            val raw = runCatching { b.raw() }.getOrNull()
            if (raw == null) { corruptedBlocks++; continue }
            val ch = runCatching { ChunkCodec.peekHeader(raw) }.getOrNull()
            if (ch == null) { corruptedBlocks++; continue }
            val def = defs[ch.channelId]
            if (def?.type == null) { unknownChannels += ch.channelId; continue }
            val chunk = runCatching { ChunkCodec.decode(raw, def) }.getOrNull()
            if (chunk == null) { corruptedBlocks++; continue }
            val expected = nextSeq[ch.channelId] ?: 0L
            if (chunk.sequence != expected) gaps += SequenceGap(ch.channelId, expected, chunk.sequence)
            nextSeq[ch.channelId] = chunk.sequence + 1
            chunksByChannel.getOrPut(ch.channelId) { ArrayList() } += chunk
        }

        val channels = LinkedHashMap<Int, ChannelSeries>()
        val events = ArrayList<RrdfEvent>()
        for ((id, chunks) in chunksByChannel) {
            val def = defs.getValue(id)
            if (def.type == ValueType.EVENT) {
                chunks.forEach { events += it.events!! }
            } else {
                channels[id] = concat(def, chunks)
            }
        }
        // Channels declared but without data still show up (empty) so the UI can say "no data".
        for (def in metadata.channels) {
            if (def.type != null && def.type != ValueType.EVENT && id(def) !in channels) {
                channels[def.id] = ChannelSeries(def, LongArray(0), List(def.componentCount) { DoubleColumn(DoubleArray(0)) })
            }
        }
        events.sortBy { it.timestampNs }

        val diagnostics = Diagnostics(
            finalized = header.finalized && usedIndex,
            usedIndex = usedIndex,
            truncated = truncated,
            headerCrcOk = header.crcOk,
            corruptedRanges = corruptedRanges,
            corruptedBlocks = corruptedBlocks,
            sequenceGaps = gaps,
            skippedUnknownBlocks = unknownBlocks,
            skippedUnknownChannels = unknownChannels,
            warnings = warnings,
        )
        return RrdfFile(header, metaJson, metadata, channels, events, diagnostics)
    }

    private fun id(def: ChannelDef) = def.id

    private fun parseJson(b: VerifiedBlock): JsonElement? = runCatching {
        RrdfJson.parseToJsonElement(b.raw().decodeToString())
    }.getOrNull()

    private fun concat(def: ChannelDef, chunks: List<DataChunk>): ChannelSeries {
        val total = chunks.sumOf { it.sampleCount }
        val ts = LongArray(total)
        var p = 0
        for (c in chunks) { c.timestamps.copyInto(ts, p); p += c.sampleCount }
        val comps = def.componentCount
        val columns = List(comps) { ci ->
            val firstCol = chunks.first().columns!![ci]
            if (firstCol is FloatColumn) {
                val out = FloatArray(total); var q = 0
                for (c in chunks) { val d = (c.columns!![ci] as FloatColumn).data; d.copyInto(out, q); q += d.size }
                FloatColumn(out)
            } else {
                val out = DoubleArray(total); var q = 0
                for (c in chunks) { val d = (c.columns!![ci] as DoubleColumn).data; d.copyInto(out, q); q += d.size }
                DoubleColumn(out)
            }
        }
        return ChannelSeries(def, ts, columns)
    }
}
