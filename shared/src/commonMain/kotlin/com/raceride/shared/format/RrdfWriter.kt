package com.raceride.shared.format

import com.raceride.shared.io.RandomAccessSink
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put

data class WriterOptions(
    /** Pending samples are written and fsync'd at least this often (see [RrdfWriter.flushIfDue]). */
    val flushIntervalNs: Long = 2_000_000_000L,
    /** A channel's chunk is written as soon as it reaches this many samples. */
    val maxSamplesPerChunk: Int = 4096,
    val codec: Int = Codec.DEFLATE,
    val deflateLevel: Int = 6,
    val shuffleFloats: Boolean = true,
)

class RrdfWriteException(message: String, cause: Throwable?) : RrdfException(message, cause)

/**
 * Streaming, crash-safe RRDF writer (spec §10).
 *
 * Not thread-safe: drive it from a single thread / coroutine. Every block is self-validating,
 * so a crash at any point leaves a file that reads back up to the last complete block.
 */
class RrdfWriter private constructor(
    private val sink: RandomAccessSink,
    private var metadataJson: JsonObject,
    private var headerFlags: Int,
    private val options: WriterOptions,
    private val index: MutableList<IndexEntry>,
    nextSequences: Map<Int, Long>,
    private var lastFlushNs: Long?,
) {
    private val channelsById = HashMap<Int, ChannelDef>()
    private val buffers = HashMap<Int, ChannelBuffer>()
    private var lastTimestamp: Long = index.maxOfOrNull { it.lastTs } ?: Long.MIN_VALUE
    var finished = false
        private set
    /** Set once a write fails (e.g. disk full). The file stays readable up to the last good block. */
    var failure: Throwable? = null
        private set

    init {
        loadChannels()
        for ((id, seq) in nextSequences) buffers[id]?.sequence = seq
    }

    val metadata: SessionMetadata get() = SessionMetadata.fromJson(metadataJson)

    /** Latest timestamp written (or buffered and flushed) so far, or null if no data yet. */
    val lastTimestampNs: Long? get() = lastTimestamp.takeIf { it != Long.MIN_VALUE }
    val bytesWritten: Long get() = sink.position

    fun channel(name: String): ChannelDef? = channelsById.values.firstOrNull { it.name == name }
    fun channelId(name: String): Int = requireNotNull(channel(name)) { "no channel '$name'" }.id

    // --- appending ------------------------------------------------------------------------------

    fun append(channelId: Int, timestampNs: Long, v0: Double) = buf(channelId).let { it.add1(timestampNs, v0); afterAppend(it) }
    fun append(channelId: Int, timestampNs: Long, v0: Double, v1: Double, v2: Double) =
        buf(channelId).let { it.add3(timestampNs, v0, v1, v2); afterAppend(it) }
    fun append(channelId: Int, timestampNs: Long, values: DoubleArray) = buf(channelId).let { it.addN(timestampNs, values); afterAppend(it) }
    fun append(channelId: Int, timestampNs: Long, values: FloatArray) = buf(channelId).let { it.addF(timestampNs, values); afterAppend(it) }

    fun event(channelId: Int, timestampNs: Long, code: Int, json: String = "") {
        val b = buf(channelId)
        check(b.def.type == ValueType.EVENT) { "channel $channelId is not an event channel" }
        b.addEvent(RrdfEvent(b.clampTs(timestampNs), code, json))
        afterAppend(b)
    }

    /** Convenience for the standard `events` channel. */
    fun event(timestampNs: Long, code: Int, json: String = "") = event(channelId(StandardChannels.EVENTS), timestampNs, code, json)

    private fun buf(id: Int): ChannelBuffer {
        check(!finished) { "writer is finished" }
        failure?.let { throw RrdfWriteException("writer failed earlier", it) }
        return buffers[id] ?: throw IllegalArgumentException("unknown channel id $id")
    }

    private fun afterAppend(b: ChannelBuffer) {
        if (b.count >= options.maxSamplesPerChunk) writeChunk(b)
    }

    // --- flushing -------------------------------------------------------------------------------

    /** Flushes if [flushIntervalNs][WriterOptions.flushIntervalNs] passed since the last flush. */
    fun flushIfDue(nowNs: Long): Boolean {
        val last = lastFlushNs
        if (last == null) { lastFlushNs = nowNs; return false }
        if (nowNs - last < options.flushIntervalNs) return false
        flush()
        lastFlushNs = nowNs
        return true
    }

    /** Writes every pending chunk, then fsyncs. */
    fun flush() {
        check(!finished) { "writer is finished" }
        for (b in buffers.values.sortedBy { it.def.id }) if (b.count > 0) writeChunk(b)
        guarded { sink.sync() }
    }

    /** Appends a JSON Merge Patch to the metadata (e.g. rename, calibration refinement), then fsyncs. */
    fun patchMetadata(patch: JsonObject) {
        check(!finished) { "writer is finished" }
        writeBlock(BlockType.METADATA_PATCH, RrdfJson.encodeToString(JsonElement.serializer(), patch).encodeToByteArray(), null)
        metadataJson = MergePatch.apply(metadataJson, patch).jsonObject
        loadChannels()
        guarded { sink.sync() }
    }

    /** Clean stop: flush, optional final patch (summary), INDEX, trailer, FINALIZED flag. */
    fun finish(finalPatch: JsonObject? = null) {
        check(!finished) { "writer is finished" }
        flush()
        val patch = finalPatch ?: buildJsonObject {}
        val withDuration = if ("durationNs" in patch || lastTimestamp == Long.MIN_VALUE) patch
        else JsonObject(patch + buildJsonObject { put("durationNs", maxOf(0L, lastTimestamp)) })
        if (withDuration.isNotEmpty()) patchMetadata(withDuration)

        val indexOffset = sink.position
        val entries = index.toList()
        guarded { sink.append(BlockCodec.encode(BlockType.INDEX, IndexCodec.encode(entries), options.codec, options.deflateLevel)) }
        guarded { sink.append(Trailer(indexOffset, maxOf(0L, lastTimestamp), entries.size + 1).encode()) }
        guarded { sink.sync() }
        headerFlags = headerFlags or Rrdf.FLAG_FINALIZED
        guarded { sink.writeAt(0, FileHeader.encode(headerFlags)) }
        guarded { sink.sync() }
        finished = true
    }

    /** Closes the sink. Does NOT finish the file: an unfinished file is still valid. */
    fun close() = sink.close()

    // --- internals ------------------------------------------------------------------------------

    private fun writeChunk(b: ChannelBuffer) {
        val raw = if (b.def.type == ValueType.EVENT) ChunkCodec.encodeEvents(b.def.id, b.sequence, b.events)
        else ChunkCodec.encodeNumeric(b.def, b.sequence, b.ts, b.count, b.values, options.shuffleFloats && b.def.type!!.byteSize > 1)
        val entry = IndexEntry(BlockType.DATA, b.def.id, b.sequence, b.ts[0], b.ts[b.count - 1], 0, b.count)
        writeBlock(BlockType.DATA, raw, entry)
        lastTimestamp = maxOf(lastTimestamp, b.ts[b.count - 1])
        b.sequence++
        b.clear()
    }

    private fun writeBlock(type: Int, raw: ByteArray, entry: IndexEntry?) {
        val offset = sink.position
        val bytes = BlockCodec.encode(type, raw, options.codec, options.deflateLevel)
        guarded { sink.append(bytes) }
        index += (entry ?: IndexEntry(type, 0, 0, 0, 0, 0, 0)).copy(offset = offset)
    }

    private inline fun guarded(block: () -> Unit) {
        try { block() } catch (t: Throwable) {
            failure = t
            throw RrdfWriteException("write failed: ${t.message}", t)
        }
    }

    private fun loadChannels() {
        val meta = SessionMetadata.fromJson(metadataJson)
        for (def in meta.channels) {
            require(def.id in 1..0xFFFF) { "channel id out of range: ${def.id}" }
            requireNotNull(def.type) { "unknown value type ${def.valueType} for ${def.name}" }
            channelsById[def.id] = def
            val existing = buffers[def.id]
            if (existing == null) buffers[def.id] = ChannelBuffer(def)
        }
    }

    private class ChannelBuffer(val def: ChannelDef) {
        val comps = def.componentCount
        var sequence = 0L
        var count = 0
        var ts = LongArray(256)
        var values = DoubleArray(256 * maxOf(1, comps))
        val events = ArrayList<RrdfEvent>()
        private var lastTs = Long.MIN_VALUE

        /** Timestamps must be non-decreasing; small backwards jitter is clamped. */
        fun clampTs(t: Long): Long { val v = if (t < lastTs) lastTs else t; lastTs = v; return v }

        private fun grow() {
            if (count == ts.size) {
                ts = ts.copyOf(ts.size * 2)
                values = values.copyOf(ts.size * maxOf(1, comps))
            }
        }
        fun add1(t: Long, v0: Double) {
            require(comps == 1) { "${def.name} has $comps components" }
            grow(); ts[count] = clampTs(t); values[count] = v0; count++
        }
        fun add3(t: Long, a: Double, b: Double, c: Double) {
            require(comps == 3) { "${def.name} has $comps components" }
            grow(); ts[count] = clampTs(t); val o = count * 3
            values[o] = a; values[o + 1] = b; values[o + 2] = c; count++
        }
        fun addN(t: Long, v: DoubleArray) {
            require(v.size == comps) { "${def.name} expects $comps values, got ${v.size}" }
            grow(); ts[count] = clampTs(t); v.copyInto(values, count * comps); count++
        }
        fun addF(t: Long, v: FloatArray) {
            require(v.size >= comps) { "${def.name} expects $comps values, got ${v.size}" }
            grow(); ts[count] = clampTs(t); val o = count * comps
            for (i in 0 until comps) values[o + i] = v[i].toDouble()
            count++
        }
        fun addEvent(e: RrdfEvent) {
            grow(); ts[count] = e.timestampNs; events += e; count++
        }
        fun clear() { count = 0; events.clear() }
    }

    companion object {
        /** Creates a new file: header + METADATA, fsync'd immediately. [sink] must be empty. */
        fun create(
            sink: RandomAccessSink,
            metadata: SessionMetadata,
            simulated: Boolean = false,
            options: WriterOptions = WriterOptions(),
        ): RrdfWriter = create(sink, metadata.toJson(), simulated, options)

        fun create(
            sink: RandomAccessSink,
            metadataJson: JsonObject,
            simulated: Boolean = false,
            options: WriterOptions = WriterOptions(),
        ): RrdfWriter {
            require(sink.position == 0L) { "sink must be empty" }
            SessionMetadata.fromJson(metadataJson) // validate
            val flags = if (simulated) Rrdf.FLAG_SIMULATED else 0
            sink.append(FileHeader.encode(flags))
            val metaRaw = RrdfJson.encodeToString(JsonElement.serializer(), metadataJson).encodeToByteArray()
            val index = mutableListOf(IndexEntry(BlockType.METADATA, 0, 0, 0, 0, sink.position, 0))
            sink.append(BlockCodec.encode(BlockType.METADATA, metaRaw, options.codec, options.deflateLevel))
            sink.sync()
            return RrdfWriter(sink, metadataJson, flags, options, index, emptyMap(), null)
        }

        /**
         * Reopens an existing file for appending: after a crash (cut-off tail is truncated away) or to
         * edit a finalized file (index + trailer are removed and rewritten by [finish]).
         * No RECORDING_RESUMED event is written automatically: the caller knows the current time.
         */
        fun resume(sink: RandomAccessSink, options: WriterOptions = WriterOptions()): RrdfWriter {
            val src = sink.asSource()
            val header = RrdfScanner.readHeader(src)
            val metaBlocks = ArrayList<VerifiedBlock>()
            val index = ArrayList<IndexEntry>()
            val nextSeq = HashMap<Int, Long>()
            var keepEnd = Rrdf.HEADER_SIZE.toLong()

            RrdfScanner.walk(src) { b ->
                if (b.env.type != BlockType.INDEX) keepEnd = b.env.end
                when (b.env.type) {
                    BlockType.INDEX -> Unit // dropped: rewritten on finish
                    BlockType.METADATA, BlockType.METADATA_PATCH -> {
                        metaBlocks += b
                        index += IndexEntry(b.env.type, 0, 0, 0, 0, b.env.offset, 0)
                    }
                    BlockType.DATA -> {
                        val raw = runCatching { b.raw() }.getOrNull()
                        val h = raw?.let { runCatching { ChunkCodec.peekHeader(it) }.getOrNull() }
                        val lastTs = raw?.let { runCatching { ChunkCodec.lastTimestamp(it) }.getOrNull() }
                        if (h != null && lastTs != null) {
                            index += IndexEntry(BlockType.DATA, h.channelId, h.sequence, h.firstTimestamp, lastTs, b.env.offset, h.sampleCount)
                            nextSeq[h.channelId] = maxOf(nextSeq[h.channelId] ?: 0L, h.sequence + 1)
                        }
                    }
                    else -> index += IndexEntry(b.env.type, 0, 0, 0, 0, b.env.offset, 0)
                }
            }
            src.close()

            val first = metaBlocks.firstOrNull()
            if (first == null || first.env.type != BlockType.METADATA || first.env.offset != Rrdf.HEADER_SIZE.toLong()) {
                throw UnrecoverableFileException("Cannot resume: metadata block missing or damaged")
            }
            var merged: JsonElement = RrdfJson.parseToJsonElement(first.raw().decodeToString())
            for (p in metaBlocks.drop(1)) {
                merged = MergePatch.apply(merged, RrdfJson.parseToJsonElement(p.raw().decodeToString()))
            }

            // Cut everything after the last valid non-INDEX block (partial write, index, trailer).
            sink.truncate(keepEnd)
            val flags = header.flags and Rrdf.FLAG_FINALIZED.inv()
            sink.writeAt(0, FileHeader.encode(flags))
            sink.sync()
            return RrdfWriter(sink, merged.jsonObject, flags, options, index, nextSeq, null)
        }
    }
}
