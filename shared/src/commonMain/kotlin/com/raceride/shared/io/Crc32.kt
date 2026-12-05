package com.raceride.shared.io

/** IEEE 802.3 CRC32 (same polynomial as zlib / java.util.zip.CRC32), pure Kotlin. */
object Crc32 {
    private val table = IntArray(256) { n ->
        var c = n
        repeat(8) { c = if (c and 1 != 0) (c ushr 1) xor 0xEDB88320.toInt() else c ushr 1 }
        c
    }

    fun update(crc: Int, data: ByteArray, off: Int = 0, len: Int = data.size - off): Int {
        var c = crc.inv()
        for (i in off until off + len) c = table[(c xor data[i].toInt()) and 0xFF] xor (c ushr 8)
        return c.inv()
    }

    fun of(data: ByteArray, off: Int = 0, len: Int = data.size - off): Int = update(0, data, off, len)
}
