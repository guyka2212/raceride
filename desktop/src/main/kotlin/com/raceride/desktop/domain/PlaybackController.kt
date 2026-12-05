package com.raceride.desktop.domain

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableDoubleStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * The replay's virtual clock. The UI calls [advance] once per frame with the real time that passed;
 * everything on screen reads [positionNs], so the map, gauges and charts always show the same moment.
 */
class PlaybackController(val startNs: Long, val endNs: Long) {
    var positionNs by mutableLongStateOf(startNs)
        private set
    var playing by mutableStateOf(false)
        private set
    var rate by mutableDoubleStateOf(1.0)
        private set

    val durationNs: Long get() = endNs - startNs
    val fraction: Float get() = if (durationNs <= 0) 0f else ((positionNs - startNs).toDouble() / durationNs).toFloat()

    fun togglePlay() {
        if (!playing && positionNs >= endNs) positionNs = startNs // replay from the start
        playing = !playing
    }

    fun pause() { playing = false }

    fun seek(tNs: Long) { positionNs = tNs.coerceIn(startNs, endNs) }
    fun seekBy(deltaNs: Long) = seek(positionNs + deltaNs)
    fun seekFraction(f: Float) = seek(startNs + (durationNs * f.coerceIn(0f, 1f).toDouble()).toLong())

    fun selectRate(r: Double) { rate = r.coerceIn(RATES.first(), RATES.last()) }
    fun faster() { RATES.firstOrNull { it > rate }?.let { rate = it } }
    fun slower() { RATES.lastOrNull { it < rate }?.let { rate = it } }

    /** Moves the clock forward by [realDeltaNs] × rate while playing; stops at the end. */
    fun advance(realDeltaNs: Long) {
        if (!playing) return
        val next = positionNs + (realDeltaNs * rate).toLong()
        if (next >= endNs) { positionNs = endNs; playing = false } else positionNs = next
    }

    companion object {
        val RATES = listOf(0.25, 0.5, 1.0, 2.0, 4.0, 8.0, 16.0)
    }
}
