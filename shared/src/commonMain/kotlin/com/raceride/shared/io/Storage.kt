package com.raceride.shared.io

/** Random-access read view of a file (or an in-memory buffer). */
interface RandomAccessSource : AutoCloseable {
    val size: Long
    /** Reads up to [len] bytes at [offset]; returns the number read (less only at EOF). */
    fun readAt(offset: Long, dst: ByteArray, dstOff: Int = 0, len: Int = dst.size - dstOff): Int
    override fun close() {}
}

fun RandomAccessSource.readFully(offset: Long, len: Int): ByteArray? {
    if (offset < 0 || offset + len > size) return null
    val b = ByteArray(len)
    var done = 0
    while (done < len) {
        val n = readAt(offset + done, b, done, len - done)
        if (n <= 0) return null
        done += n
    }
    return b
}

/** Append-mostly sink used by the writer. */
interface RandomAccessSink : AutoCloseable {
    val position: Long
    fun append(data: ByteArray, off: Int = 0, len: Int = data.size - off)
    fun writeAt(offset: Long, data: ByteArray)
    fun truncate(size: Long)
    /** Durably persists everything written so far (fsync). */
    fun sync()
    fun asSource(): RandomAccessSource
    override fun close() {}
}

class ByteArraySource(private val data: ByteArray) : RandomAccessSource {
    override val size: Long get() = data.size.toLong()
    override fun readAt(offset: Long, dst: ByteArray, dstOff: Int, len: Int): Int {
        if (offset >= data.size) return -1
        val n = minOf(len.toLong(), data.size - offset).toInt()
        data.copyInto(dst, dstOff, offset.toInt(), offset.toInt() + n)
        return n
    }
}

/** In-memory sink, used by tests and for building files in memory. */
class ByteArraySink : RandomAccessSink {
    private var buf = ByteArray(4096)
    private var len = 0
    override val position: Long get() = len.toLong()

    override fun append(data: ByteArray, off: Int, len: Int) {
        if (this.len + len > buf.size) buf = buf.copyOf(maxOf(this.len + len, buf.size * 2))
        data.copyInto(buf, this.len, off, off + len)
        this.len += len
    }
    override fun writeAt(offset: Long, data: ByteArray) {
        require(offset + data.size <= len) { "writeAt beyond end" }
        data.copyInto(buf, offset.toInt())
    }
    override fun truncate(size: Long) { require(size <= len); len = size.toInt() }
    override fun sync() {}
    override fun asSource(): RandomAccessSource = ByteArraySource(toByteArray())
    fun toByteArray(): ByteArray = buf.copyOf(len)
}
