package com.raceride.shared.format

/** Binary constants of the RRDF container. See docs/RRDF_SPEC.md. */
object Rrdf {
    const val MAGIC_0: Byte = 0x52 // R
    const val MAGIC_1: Byte = 0x52 // R
    const val MAGIC_2: Byte = 0x44 // D
    const val MAGIC_3: Byte = 0x46 // F

    const val VERSION_MAJOR = 1
    const val VERSION_MINOR = 0
    const val VERSION: Int = (VERSION_MAJOR shl 8) or VERSION_MINOR

    const val HEADER_SIZE = 16
    const val ENVELOPE_SIZE = 20
    const val TRAILER_SIZE = 32
    const val INDEX_ENTRY_SIZE = 36

    /** Sync marker that starts every block: AA 52 42 4B. */
    val SYNC = byteArrayOf(0xAA.toByte(), 0x52, 0x42, 0x4B)

    /** Trailer magic "RRDE". */
    val TRAILER_MAGIC = byteArrayOf(0x52, 0x52, 0x44, 0x45)

    const val MAX_BLOCK_BYTES = 16 * 1024 * 1024
    const val MAX_CHUNK_SAMPLES = 65_536

    // Header flags
    const val FLAG_FINALIZED = 1 shl 0
    const val FLAG_SIMULATED = 1 shl 1

    // Chunk flags
    const val CHUNK_FLAG_SHUFFLED = 1 shl 0
}

object BlockType {
    const val METADATA = 0x01
    const val METADATA_PATCH = 0x02
    const val DATA = 0x10
    const val INDEX = 0x20
}

object Codec {
    const val NONE = 0
    const val DEFLATE = 1
    const val ZSTD = 2 // reserved, not supported in v1
}
