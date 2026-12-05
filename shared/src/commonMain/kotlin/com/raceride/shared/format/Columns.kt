package com.raceride.shared.format

/** One component of a channel (e.g. accel x), as physical values. NaN = missing. */
sealed interface Column {
    val size: Int
    operator fun get(i: Int): Double
    fun toDoubleArray(): DoubleArray = DoubleArray(size) { get(it) }
}

class FloatColumn(val data: FloatArray) : Column {
    override val size get() = data.size
    override fun get(i: Int): Double = data[i].toDouble()
}

class DoubleColumn(val data: DoubleArray) : Column {
    override val size get() = data.size
    override fun get(i: Int): Double = data[i]
    override fun toDoubleArray(): DoubleArray = data
}

/** A decoded event from the `events` channel. [json] is "" when the event has no payload. */
data class RrdfEvent(val timestampNs: Long, val code: Int, val json: String = "") {
    val name: String get() = EventCode.name(code)
}

/** Small-precision types decode to Float storage, everything else to Double. */
internal fun ValueType.decodesToFloat(def: ChannelDef): Boolean = when (this) {
    ValueType.F32 -> true
    ValueType.U8, ValueType.I8, ValueType.U16, ValueType.I16 -> true
    else -> false
}
