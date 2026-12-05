package com.raceride.shared.format

/** Storage type of a channel's values. Ints use [ChannelDef.scale]/[ChannelDef.offset]. */
enum class ValueType(val id: String, val byteSize: Int) {
    U8("u8", 1), I8("i8", 1), U16("u16", 2), I16("i16", 2), U32("u32", 4), I32("i32", 4),
    I64("i64", 8), F32("f32", 4), F64("f64", 8),
    /** Variable-length event records: u16 code + varint len + UTF-8 JSON. */
    EVENT("event", 0);

    val isFloat get() = this == F32 || this == F64

    companion object {
        fun fromId(id: String): ValueType? = entries.firstOrNull { it.id == id }
    }
}
