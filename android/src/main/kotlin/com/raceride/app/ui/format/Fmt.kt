package com.raceride.app.ui.format

import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.roundToInt

/** Display formatting (metric). */
object Fmt {
    fun speedValue(mps: Double): String = (mps * 3.6).roundToInt().toString()
    fun speed(mps: Double): String = "${speedValue(mps)} km/h"

    fun duration(ns: Long): String {
        val total = ns / 1_000_000_000L
        val h = total / 3600; val m = (total % 3600) / 60; val s = total % 60
        return if (h > 0) String.format(Locale.US, "%d:%02d:%02d", h, m, s) else String.format(Locale.US, "%d:%02d", m, s)
    }

    fun lap(ns: Long): String {
        val ms = ns / 1_000_000L
        val m = ms / 60_000; val s = (ms % 60_000) / 1000; val milli = ms % 1000
        return if (m > 0) String.format(Locale.US, "%d:%02d.%03d", m, s, milli) else String.format(Locale.US, "%d.%03d", s, milli)
    }

    fun distance(m: Double): String = if (m >= 1000) String.format(Locale.US, "%.2f km", m / 1000) else "${m.roundToInt()} m"

    fun gForce(g: Double): String = String.format(Locale.US, "%.2f g", g)

    fun bytes(b: Long): String = when {
        b >= 1_000_000 -> String.format(Locale.US, "%.1f MB", b / 1e6)
        b >= 1_000 -> String.format(Locale.US, "%.0f kB", b / 1e3)
        else -> "$b B"
    }

    private val dateTime = DateTimeFormatter.ofPattern("EEE d MMM yyyy · HH:mm")
    fun dateTime(epochMs: Long, zone: String?): String =
        Instant.ofEpochMilli(epochMs).atZone(runCatching { ZoneId.of(zone) }.getOrDefault(ZoneId.systemDefault())).format(dateTime)
}
