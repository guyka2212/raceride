package com.raceride.shared.export

import kotlin.math.abs
import kotlin.math.pow
import kotlin.math.roundToLong

/** Locale-independent fixed-point formatting for text exports (no exponent notation, '.' as decimal point). */
internal object Num {
    fun fixed(v: Double, decimals: Int): String {
        if (v.isNaN() || v.isInfinite()) return ""
        val scale = 10.0.pow(decimals)
        val scaled = (abs(v) * scale).roundToLong()
        val intPart = scaled / scale.toLong()
        val frac = scaled % scale.toLong()
        val sign = if (v < 0 && scaled != 0L) "-" else ""
        if (decimals == 0) return "$sign$intPart"
        return "$sign$intPart." + frac.toString().padStart(decimals, '0')
    }

    /** Like [fixed] but without trailing zeros ("1.5" rather than "1.500000"). */
    fun compact(v: Double, decimals: Int): String {
        val s = fixed(v, decimals)
        if ('.' !in s) return s
        return s.trimEnd('0').trimEnd('.').let { if (it == "-0") "0" else it }
    }

    /** Seconds from nanoseconds, to the microsecond. */
    fun seconds(ns: Long): String = fixed(ns / 1e9, 6)

    /** XML text/attribute escaping. */
    fun xml(s: String): String = buildString(s.length) {
        for (c in s) when (c) {
            '&' -> append("&amp;"); '<' -> append("&lt;"); '>' -> append("&gt;")
            '"' -> append("&quot;"); '\'' -> append("&apos;")
            else -> if (c.code >= 0x20 || c == '\n' || c == '\t') append(c)
        }
    }

    /** CSV field quoting (RFC 4180). */
    fun csv(s: String): String =
        if (s.any { it == ',' || it == '"' || it == '\n' || it == '\r' }) "\"" + s.replace("\"", "\"\"") + "\"" else s
}
