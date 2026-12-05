package com.raceride.shared.io

import java.io.File
import java.io.RandomAccessFile
import java.nio.ByteBuffer
import java.nio.channels.FileChannel
import java.nio.file.StandardOpenOption

/** Read-only file source using positional reads (safe to share across readers). */
class FileSource(file: File) : RandomAccessSource {
    private val channel: FileChannel = FileChannel.open(file.toPath(), StandardOpenOption.READ)
    override val size: Long get() = channel.size()

    override fun readAt(offset: Long, dst: ByteArray, dstOff: Int, len: Int): Int =
        channel.read(ByteBuffer.wrap(dst, dstOff, len), offset)

    override fun close() = channel.close()
}

/**
 * Append sink over a file. [sync] calls FileChannel.force(false), i.e. fsync of the data,
 * which is what makes the chunked writer crash-safe.
 */
class FileSink(private val file: File) : RandomAccessSink {
    private val raf = RandomAccessFile(file, "rw")
    private val channel: FileChannel = raf.channel
    override var position: Long = channel.size()
        private set

    override fun append(data: ByteArray, off: Int, len: Int) {
        val buf = ByteBuffer.wrap(data, off, len)
        var p = position
        while (buf.hasRemaining()) p += channel.write(buf, p)
        position = p
    }

    override fun writeAt(offset: Long, data: ByteArray) {
        require(offset + data.size <= position) { "writeAt beyond end" }
        val buf = ByteBuffer.wrap(data)
        var p = offset
        while (buf.hasRemaining()) p += channel.write(buf, p)
    }

    override fun truncate(size: Long) {
        channel.truncate(size)
        position = size
    }

    override fun sync() = channel.force(false)

    /** A source view over the same file (a separate read channel; sees all appended data). */
    override fun asSource(): RandomAccessSource = FileSource(file)

    override fun close() = raf.close()
}
