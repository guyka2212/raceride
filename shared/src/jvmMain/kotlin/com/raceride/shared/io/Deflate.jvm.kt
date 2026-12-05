package com.raceride.shared.io

import java.io.ByteArrayOutputStream
import java.util.zip.DataFormatException
import java.util.zip.Deflater
import java.util.zip.Inflater

actual object Deflate {
    actual fun compress(data: ByteArray, level: Int): ByteArray {
        val d = Deflater(level, true)
        try {
            d.setInput(data)
            d.finish()
            val out = ByteArrayOutputStream(maxOf(64, data.size / 2))
            val buf = ByteArray(64 * 1024)
            while (!d.finished()) {
                val n = d.deflate(buf)
                out.write(buf, 0, n)
            }
            return out.toByteArray()
        } finally {
            d.end()
        }
    }

    actual fun decompress(data: ByteArray, rawLength: Int): ByteArray {
        val inf = Inflater(true)
        try {
            // nowrap inflater may need one extra dummy byte at the end of input
            val input = data.copyOf(data.size + 1)
            inf.setInput(input)
            val out = ByteArray(rawLength)
            var n = 0
            while (n < rawLength) {
                val r = try { inf.inflate(out, n, rawLength - n) } catch (e: DataFormatException) {
                    throw IllegalStateException("corrupt deflate stream", e)
                }
                if (r == 0) {
                    if (inf.finished() || inf.needsInput() || inf.needsDictionary()) break
                }
                n += r
            }
            check(n == rawLength && (inf.finished() || inf.remaining <= 1)) { "deflate length mismatch ($n != $rawLength)" }
            return out
        } finally {
            inf.end()
        }
    }
}
