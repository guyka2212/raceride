package com.raceride.desktop.ui.format

import java.time.OffsetDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Display formatting (metric). */
object Fmt {
    fun speedValue(mps: Double): String = if (mps.isNaN()) "--" else (mps * 3.6).roundToInt().toString()
    fun speed(mps: Double?): String = if (mps == null || mps.isNaN()) "--" else "${speedValue(mps)} km/h"

    fun duration(ns: Long): String {
        val total = ns / 1_000_000_000L
        val h = total / 3600; val m = (total % 3600) / 60; val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }

    /** Playback clock with tenths: 1:23.4 */
    fun clock(ns: Long): String {
        val tenths = maxOf(ns, 0) / 100_000_000L
        val h = tenths / 36_000; val m = (tenths % 36_000) / 600; val s = (tenths % 600) / 10; val t = tenths % 10
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d.%d", h, m, s, t) else String.format(Locale.US, "%d:%02d.%d", m, s, t)
    }

    fun distance(m: Double?): String = when {
        m == null || m.isNaN() -> "--"
        m >= 1000 -> String.format(Locale.US, "%.2f km", m / 1000)
        else -> "${m.roundToInt()} m"
    }

    fun gForce(g: Double?): String = if (g == null || g.isNaN()) "--" else String.format(Locale.US, "%.2f g", g)
    fun signedG(g: Double): String = if (g.isNaN()) "--" else String.format(Locale.US, "%+.2f", g)

    fun meters(m: Double?): String = if (m == null || m.isNaN()) "--" else "${m.roundToInt()} m"

    /** Lean as side + degrees: "R 32°" (right side down), "L 18°". */
    fun lean(deg: Double): String = when {
        deg.isNaN() -> "--"
        abs(deg) < 0.5 -> "0°"
        deg > 0 -> "R ${abs(deg).roundToInt()}°"
        else -> "L ${abs(deg).roundToInt()}°"
    }

    fun bytes(b: Long): String = when {
        b >= 1_000_000 -> String.format(Locale.US, "%.1f MB", b / 1e6)
        b >= 1_000 -> String.format(Locale.US, "%.0f kB", b / 1e3)
        else -> "$b B"
    }

    private val dateTimeFmt = DateTimeFormatter.ofPattern("EEE d MMM yyyy · HH:mm", Locale.ENGLISH)
    private val dateFmt = DateTimeFormatter.ofPattern("d MMM yyyy", Locale.ENGLISH)
    private val timeFmt = DateTimeFormatter.ofPattern("HH:mm", Locale.ENGLISH)

    /** Shown in the local time of where the session was recorded. */
    fun dateTime(t: OffsetDateTime?): String = t?.format(dateTimeFmt) ?: "--"
    fun date(t: OffsetDateTime?): String = t?.format(dateFmt) ?: "--"
    fun time(t: OffsetDateTime?): String = t?.format(timeFmt) ?: "--"
}
