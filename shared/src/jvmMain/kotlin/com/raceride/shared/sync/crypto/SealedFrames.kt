package com.raceride.shared.sync.crypto

import java.io.DataInputStream
import java.io.EOFException
import java.io.IOException
import java.io.InputStream
import java.io.OutputStream
import java.nio.ByteBuffer
import javax.crypto.AEADBadTagException
import javax.crypto.Cipher
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.SecretKeySpec

/**
 * Encrypted response bodies (docs/SYNC_PROTOCOL.md §5): AES-256-GCM frames of up to 64 KiB, each
 * authenticated together with the request's nonce, its index and a final flag.
 */
object SealedFrames {
    const val CONTENT_TYPE = "application/x-rrdf-sealed"
    const val HEADER_IV = "X-RR-IV"
    const val MAX_FRAME = 64 * 1024
    const val IV_PREFIX_BYTES = 8
    private const val TAG_BITS = 128
    private const val FINAL_BIT = 0x80000000.toInt()
    private val LABEL = "rrdf-v1".toByteArray()

    internal fun nonce(ivPrefix: ByteArray, index: Int) = ByteBuffer.allocate(12).put(ivPrefix).putInt(index).array()

    internal fun aad(requestNonce: ByteArray, index: Int, final: Boolean) =
        ByteBuffer.allocate(LABEL.size + requestNonce.size + 5).put(LABEL).put(requestNonce).putInt(index)
            .put(if (final) 1 else 0).array()

    internal fun cipher(mode: Int, key: ByteArray, ivPrefix: ByteArray, index: Int, aad: ByteArray): Cipher =
        Cipher.getInstance("AES/GCM/NoPadding").apply {
            init(mode, SecretKeySpec(key, "AES"), GCMParameterSpec(TAG_BITS, nonce(ivPrefix, index)))
            updateAAD(aad)
        }

    internal const val FINAL = FINAL_BIT
}

/**
 * Writes plaintext as sealed frames. [close] writes the final frame and must be called; it flushes
 * but does not close the underlying stream (the HTTP server owns that).
 */
class SealingOutputStream(
    private val out: OutputStream,
    private val key: ByteArray,
    private val requestNonce: ByteArray,
    val ivPrefix: ByteArray = SyncRandom.bytes(SealedFrames.IV_PREFIX_BYTES),
) : OutputStream() {
    private val buf = ByteArray(SealedFrames.MAX_FRAME)
    private var fill = 0
    private var index = 0
    private var closed = false

    override fun write(b: Int) { if (fill == buf.size) emit(false); buf[fill++] = b.toByte() }

    override fun write(b: ByteArray, off: Int, len: Int) {
        var o = off; var left = len
        while (left > 0) {
            if (fill == buf.size) emit(false)
            val n = minOf(left, buf.size - fill)
            System.arraycopy(b, o, buf, fill, n)
            fill += n; o += n; left -= n
        }
    }

    private fun emit(final: Boolean) {
        val c = SealedFrames.cipher(Cipher.ENCRYPT_MODE, key, ivPrefix, index, SealedFrames.aad(requestNonce, index, final))
        val sealed = c.doFinal(buf, 0, fill)
        val header = (if (final) SealedFrames.FINAL else 0) or fill
        out.write(ByteBuffer.allocate(4).putInt(header).array())
        out.write(sealed)
        index++
        fill = 0
    }

    override fun flush() = out.flush()

    override fun close() {
        if (closed) return
        closed = true
        emit(true)
        out.flush()
    }
}

/** Thrown when a sealed body was tampered with, belongs to another request, or was cut short. */
class SealedBodyException(message: String) : IOException(message)

/** Reads sealed frames and yields the plaintext. Throws [SealedBodyException] on any problem. */
class OpeningInputStream(
    input: InputStream,
    private val key: ByteArray,
    private val ivPrefix: ByteArray,
    private val requestNonce: ByteArray,
) : InputStream() {
    private val inp = DataInputStream(input)
    private var frame = ByteArray(0)
    private var pos = 0
    private var index = 0
    private var finished = false

    init { require(ivPrefix.size == SealedFrames.IV_PREFIX_BYTES) { "bad IV" } }

    private fun nextFrame(): Boolean {
        if (finished) return false
        val header = try { inp.readInt() } catch (e: EOFException) { throw SealedBodyException("Response ended early") }
        val final = header and SealedFrames.FINAL != 0
        val len = header and SealedFrames.FINAL.inv()
        if (len > SealedFrames.MAX_FRAME) throw SealedBodyException("Frame too large")
        val sealed = ByteArray(len + 16)
        try { inp.readFully(sealed) } catch (e: EOFException) { throw SealedBodyException("Response ended early") }
        frame = try {
            SealedFrames.cipher(Cipher.DECRYPT_MODE, key, ivPrefix, index, SealedFrames.aad(requestNonce, index, final)).doFinal(sealed)
        } catch (e: AEADBadTagException) {
            throw SealedBodyException("Response failed authentication")
        }
        pos = 0
        index++
        finished = final
        return true
    }

    override fun read(): Int {
        while (pos >= frame.size) if (!nextFrame()) return -1
        return frame[pos++].toInt() and 0xFF
    }

    override fun read(b: ByteArray, off: Int, len: Int): Int {
        if (len == 0) return 0
        while (pos >= frame.size) if (!nextFrame()) return -1
        val n = minOf(len, frame.size - pos)
        System.arraycopy(frame, pos, b, off, n)
        pos += n
        return n
    }

    override fun close() = inp.close()
}
