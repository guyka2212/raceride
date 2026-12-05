package com.raceride.shared.io

/** Growable little-endian byte buffer. */
class ByteWriter(initialCapacity: Int = 256) {
    private var buf = ByteArray(initialCapacity)
    var size = 0
        private set

    private fun ensure(extra: Int) {
        val need = size + extra
        if (need > buf.size) buf = buf.copyOf(maxOf(need, buf.size * 2))
    }

    fun u8(v: Int) { ensure(1); buf[size++] = v.toByte() }
    fun u16(v: Int) { ensure(2); buf[size++] = v.toByte(); buf[size++] = (v ushr 8).toByte() }
    fun i32(v: Int) {
        ensure(4)
        buf[size++] = v.toByte(); buf[size++] = (v ushr 8).toByte()
        buf[size++] = (v ushr 16).toByte(); buf[size++] = (v ushr 24).toByte()
    }
    fun i64(v: Long) { i32(v.toInt()); i32((v ushr 32).toInt()) }
    fun f32(v: Float) = i32(v.toRawBits())
    fun f64(v: Double) = i64(v.toRawBits())
    fun bytes(b: ByteArray, off: Int = 0, len: Int = b.size - off) {
        ensure(len); b.copyInto(buf, size, off, off + len); size += len
    }
    fun varint(value: Long) {
        var v = value
        while (true) {
            if (v and 0x7FL.inv() == 0L) { u8(v.toInt()); return }
            u8(((v and 0x7F) or 0x80).toInt())
            v = v ushr 7
        }
    }
    fun toByteArray(): ByteArray = buf.copyOf(size)
}

/** Cursor over a byte array, little-endian. Throws [IndexOutOfBoundsException] past the end. */
class ByteReader(val buf: ByteArray, var pos: Int = 0, val limit: Int = buf.size) {
    val remaining get() = limit - pos

    private fun need(n: Int) {
        if (pos + n > limit) throw IndexOutOfBoundsException("need $n bytes at $pos, limit $limit")
    }
    fun u8(): Int { need(1); return buf[pos++].toInt() and 0xFF }
    fun u16(): Int { need(2); val v = (buf[pos].toInt() and 0xFF) or ((buf[pos + 1].toInt() and 0xFF) shl 8); pos += 2; return v }
    fun i32(): Int {
        need(4)
        val v = (buf[pos].toInt() and 0xFF) or ((buf[pos + 1].toInt() and 0xFF) shl 8) or
            ((buf[pos + 2].toInt() and 0xFF) shl 16) or ((buf[pos + 3].toInt() and 0xFF) shl 24)
        pos += 4; return v
    }
    fun u32(): Long = i32().toLong() and 0xFFFFFFFFL
    fun i64(): Long { val lo = i32().toLong() and 0xFFFFFFFFL; val hi = i32().toLong(); return lo or (hi shl 32) }
    fun f32(): Float = Float.fromBits(i32())
    fun f64(): Double = Double.fromBits(i64())
    fun bytes(n: Int): ByteArray { need(n); val r = buf.copyOfRange(pos, pos + n); pos += n; return r }
    fun varint(): Long {
        var result = 0L
        var shift = 0
        while (true) {
            val b = u8()
            result = result or ((b and 0x7F).toLong() shl shift)
            if (b and 0x80 == 0) return result
            shift += 7
            if (shift > 63) throw IllegalStateException("varint too long")
        }
    }
}

fun ByteArray.getIntLE(off: Int): Int =
    (this[off].toInt() and 0xFF) or ((this[off + 1].toInt() and 0xFF) shl 8) or
        ((this[off + 2].toInt() and 0xFF) shl 16) or ((this[off + 3].toInt() and 0xFF) shl 24)

fun ByteArray.putIntLE(off: Int, v: Int) {
    this[off] = v.toByte(); this[off + 1] = (v ushr 8).toByte()
    this[off + 2] = (v ushr 16).toByte(); this[off + 3] = (v ushr 24).toByte()
}

fun zigzag(v: Long): Long = (v shl 1) xor (v shr 63)
fun unzigzag(v: Long): Long = (v ushr 1) xor -(v and 1)
