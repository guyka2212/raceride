package com.raceride.shared.format

import com.raceride.shared.io.ByteReader
import com.raceride.shared.io.ByteWriter

/** Decoded DATA chunk. Exactly one of [columns] / [events] is non-null. */
class DataChunk(
    val channelId: Int,
    val flags: Int,
    val sequence: Long,
    val timestamps: LongArray,
    val columns: List<Column>?,
    val events: List<RrdfEvent>?,
) {
    val sampleCount get() = timestamps.size
}

/** Peeked fixed part of a DATA payload. */
data class ChunkHeader(val channelId: Int, val flags: Int, val sequence: Long, val sampleCount: Int, val firstTimestamp: Long)

/** Encodes / decodes the raw (uncompressed) payload of DATA blocks (spec §6). */
object ChunkCodec {

    fun peekHeader(raw: ByteArray): ChunkHeader {
        val r = ByteReader(raw)
        return ChunkHeader(r.u16(), r.u16(), r.u32(), r.i32(), r.i64())
    }

    /** Timestamp of the last sample, decoding only the timestamp section. */
    fun lastTimestamp(raw: ByteArray): Long {
        val r = ByteReader(raw)
        r.u16(); r.u16(); r.u32()
        val count = r.i32()
        check(count in 1..Rrdf.MAX_CHUNK_SAMPLES) { "bad sample count $count" }
        var t = r.i64()
        repeat(count - 1) { t += r.varint() }
        return t
    }

    /**
     * @param values sample-major physical values: values[i * components + c]. NaN = missing.
     */
    fun encodeNumeric(
        def: ChannelDef,
        sequence: Long,
        timestamps: LongArray,
        count: Int,
        values: DoubleArray,
        shuffle: Boolean,
    ): ByteArray {
        val type = requireNotNull(def.type) { "unknown value type ${def.valueType}" }
        require(type != ValueType.EVENT)
        require(count in 1..Rrdf.MAX_CHUNK_SAMPLES)
        val comps = def.componentCount
        val w = ByteWriter(32 + count * (2 + comps * type.byteSize))
        writeFixed(w, def.id, if (shuffle) Rrdf.CHUNK_FLAG_SHUFFLED else 0, sequence, count, timestamps)

        val valueBytes = ByteWriter(count * comps * type.byteSize)
        for (c in 0 until comps) {
            for (i in 0 until count) writeValue(valueBytes, type, def, values[i * comps + c])
        }
        val vb = valueBytes.toByteArray()
        w.bytes(if (shuffle) shuffle(vb, type.byteSize) else vb)
        return w.toByteArray()
    }

    fun encodeEvents(channelId: Int, sequence: Long, events: List<RrdfEvent>): ByteArray {
        require(events.size in 1..Rrdf.MAX_CHUNK_SAMPLES)
        val w = ByteWriter(64 + events.size * 16)
        val ts = LongArray(events.size) { events[it].timestampNs }
        writeFixed(w, channelId, 0, sequence, events.size, ts)
        for (e in events) {
            w.u16(e.code)
            val bytes = e.json.encodeToByteArray()
            w.varint(bytes.size.toLong())
            w.bytes(bytes)
        }
        return w.toByteArray()
    }

    private fun writeFixed(w: ByteWriter, channelId: Int, flags: Int, sequence: Long, count: Int, ts: LongArray) {
        w.u16(channelId)
        w.u16(flags)
        w.i32(sequence.toInt())
        w.i32(count)
        w.i64(ts[0])
        for (i in 1 until count) {
            val d = ts[i] - ts[i - 1]
            require(d >= 0) { "timestamps must be non-decreasing" }
            w.varint(d)
        }
    }

    /** @throws IllegalStateException / IndexOutOfBoundsException on malformed payloads. */
    fun decode(raw: ByteArray, def: ChannelDef): DataChunk {
        val type = requireNotNull(def.type) { "unknown value type ${def.valueType}" }
        val r = ByteReader(raw)
        val channelId = r.u16()
        val flags = r.u16()
        val sequence = r.u32()
        val count = r.i32()
        check(count in 1..Rrdf.MAX_CHUNK_SAMPLES) { "bad sample count $count" }
        val ts = LongArray(count)
        ts[0] = r.i64()
        for (i in 1 until count) {
            val d = r.varint()
            check(d >= 0) { "negative delta" }
            ts[i] = ts[i - 1] + d
        }

        if (type == ValueType.EVENT) {
            val events = ArrayList<RrdfEvent>(count)
            for (i in 0 until count) {
                val code = r.u16()
                val len = r.varint()
                check(len in 0..r.remaining.toLong()) { "bad event length" }
                events += RrdfEvent(ts[i], code, r.bytes(len.toInt()).decodeToString())
            }
            return DataChunk(channelId, flags, sequence, ts, null, events)
        }

        val comps = def.componentCount
        val size = type.byteSize
        val total = count * comps * size
        var vb = r.bytes(total)
        if (flags and Rrdf.CHUNK_FLAG_SHUFFLED != 0) vb = unshuffle(vb, size)
        val vr = ByteReader(vb)
        val asFloat = type.decodesToFloat(def)
        val columns = List(comps) {
            if (asFloat) FloatColumn(FloatArray(count) { readValue(vr, type, def).toFloat() })
            else DoubleColumn(DoubleArray(count) { readValue(vr, type, def) })
        }
        return DataChunk(channelId, flags, sequence, ts, columns, null)
    }

    // --- value conversion ---------------------------------------------------------------------

    private fun writeValue(w: ByteWriter, type: ValueType, def: ChannelDef, v: Double) {
        when (type) {
            ValueType.F32 -> w.f32(v.toFloat())
            ValueType.F64 -> w.f64(v)
            else -> {
                val raw: Long = if (v.isNaN()) missingSentinel(type) else {
                    val scaled = kotlin.math.round((v - def.offset) / def.scale)
                    clamp(scaled, type)
                }
                when (type) {
                    ValueType.U8, ValueType.I8 -> w.u8(raw.toInt())
                    ValueType.U16, ValueType.I16 -> w.u16(raw.toInt())
                    ValueType.U32, ValueType.I32 -> w.i32(raw.toInt())
                    ValueType.I64 -> w.i64(raw)
                    else -> error("unreachable")
                }
            }
        }
    }

    private fun readValue(r: ByteReader, type: ValueType, def: ChannelDef): Double {
        val raw: Long = when (type) {
            ValueType.F32 -> return r.f32().toDouble()
            ValueType.F64 -> return r.f64()
            ValueType.U8 -> r.u8().toLong()
            ValueType.I8 -> r.u8().toByte().toLong()
            ValueType.U16 -> r.u16().toLong()
            ValueType.I16 -> r.u16().toShort().toLong()
            ValueType.U32 -> r.u32()
            ValueType.I32 -> r.i32().toLong()
            ValueType.I64 -> r.i64()
            ValueType.EVENT -> error("unreachable")
        }
        if (raw == missingSentinel(type)) return Double.NaN
        return raw * def.scale + def.offset
    }

    /** Signed ints: type minimum. Unsigned ints: type maximum. */
    internal fun missingSentinel(type: ValueType): Long = when (type) {
        ValueType.U8 -> 0xFF
        ValueType.I8 -> Byte.MIN_VALUE.toLong()
        ValueType.U16 -> 0xFFFF
        ValueType.I16 -> Short.MIN_VALUE.toLong()
        ValueType.U32 -> 0xFFFFFFFFL
        ValueType.I32 -> Int.MIN_VALUE.toLong()
        ValueType.I64 -> Long.MIN_VALUE
        else -> 0
    }

    /** Clamps into the type's range, excluding the missing sentinel. */
    private fun clamp(v: Double, type: ValueType): Long {
        val (lo, hi) = when (type) {
            ValueType.U8 -> 0.0 to 254.0
            ValueType.I8 -> -127.0 to 127.0
            ValueType.U16 -> 0.0 to 65534.0
            ValueType.I16 -> -32767.0 to 32767.0
            ValueType.U32 -> 0.0 to 4294967294.0
            ValueType.I32 -> -2147483647.0 to 2147483647.0
            else -> -9.2e18 to 9.2e18
        }
        return v.coerceIn(lo, hi).toLong()
    }

    // --- byte shuffle -------------------------------------------------------------------------

    /** Groups byte k of every element together (improves Deflate ratio on floats). */
    fun shuffle(src: ByteArray, elementSize: Int): ByteArray {
        if (elementSize <= 1) return src
        val n = src.size / elementSize
        val out = ByteArray(src.size)
        for (i in 0 until n) for (k in 0 until elementSize) out[k * n + i] = src[i * elementSize + k]
        return out
    }

    fun unshuffle(src: ByteArray, elementSize: Int): ByteArray {
        if (elementSize <= 1) return src
        val n = src.size / elementSize
        val out = ByteArray(src.size)
        for (i in 0 until n) for (k in 0 until elementSize) out[i * elementSize + k] = src[k * n + i]
        return out
    }
}
