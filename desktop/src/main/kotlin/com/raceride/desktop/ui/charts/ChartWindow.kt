package com.raceride.desktop.ui.charts

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.setValue

/** The time range all charts show. Scroll zooms around the mouse; it follows playback when zoomed in. */
class ChartWindow(val minNs: Long, val maxNs: Long) {
    var fromNs by mutableLongStateOf(minNs)
        private set
    var toNs by mutableLongStateOf(maxNs)
        private set

    val spanNs: Long get() = toNs - fromNs
    val zoomed: Boolean get() = fromNs > minNs || toNs < maxNs

    fun xOf(tNs: Long, width: Float): Float = ((tNs - fromNs).toDouble() / spanNs * width).toFloat()
    fun timeAt(x: Float, width: Float): Long = fromNs + (spanNs * (x / width).toDouble().coerceIn(0.0, 1.0)).toLong()

    /** [factor] < 1 zooms in. Keeps the time under [anchorNs] in place. Minimum span 5 s. */
    fun zoom(factor: Double, anchorNs: Long) {
        val newSpan = (spanNs * factor).toLong().coerceIn(MIN_SPAN_NS, maxNs - minNs)
        val ratio = (anchorNs - fromNs).toDouble() / spanNs
        set(anchorNs - (newSpan * ratio).toLong(), newSpan)
    }

    fun reset() { fromNs = minNs; toNs = maxNs }

    /** When zoomed in, scroll the window so [tNs] stays visible during playback. */
    fun follow(tNs: Long) {
        if (!zoomed) return
        if (tNs < fromNs || tNs > toNs) set(tNs - spanNs / 10, spanNs)
        else if (tNs > toNs - spanNs / 20) set(tNs - spanNs / 10, spanNs)
    }

    private fun set(from: Long, span: Long) {
        val f = from.coerceIn(minNs, maxNs - span)
        fromNs = f; toNs = f + span
    }

    companion object { const val MIN_SPAN_NS = 5_000_000_000L }
}
