package com.raceride.shared.io

/** Raw Deflate (RFC 1951, no zlib header). Implemented per platform. */
expect object Deflate {
    fun compress(data: ByteArray, level: Int = 6): ByteArray
    /** @throws IllegalStateException if the stream is invalid or does not inflate to [rawLength]. */
    fun decompress(data: ByteArray, rawLength: Int): ByteArray
}
