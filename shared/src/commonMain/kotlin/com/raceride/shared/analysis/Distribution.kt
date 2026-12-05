package com.raceride.shared.analysis

/** Time spent in each band `[edges[k], edges[k+1])`; the last band is open-ended (`>= edges.last()`). */
data class Bands(val edges: DoubleArray, val timeNs: LongArray) {
    val totalNs: Long get() = timeNs.sum()
    fun fraction(k: Int): Double = if (totalNs == 0L) 0.0 else timeNs[k].toDouble() / totalNs
}

object Distribution {

    /**
     * Time per band for a regularly sampled series. Samples where [include] is false or the value is NaN
     * are left out. Values below the first edge are counted in the first band.
     */
    fun timeInBands(values: FloatArray, stepNs: Long, edges: DoubleArray, include: (Int) -> Boolean = { true }): Bands {
        require(edges.isNotEmpty())
        val time = LongArray(edges.size)
        for (i in values.indices) {
            val v = values[i]
            if (v.isNaN() || !include(i)) continue
            var k = edges.size - 1
            while (k > 0 && v < edges[k]) k--
            time[k] += stepNs
        }
        return Bands(edges, time)
    }

    /** Speed bands in km/h: 20 km/h wide for fast sessions, 10 km/h for slow ones, starting at the moving threshold. */
    fun speedBands(tl: SessionTimeline): Bands {
        val maxKmh = tl.speedMps.maxOfOrNull { if (it.isNaN()) 0f else it }?.times(3.6) ?: 0.0
        val width = if (maxKmh > 80) 20.0 else 10.0
        val count = (maxKmh / width).toInt().coerceIn(1, 12) + 1
        val edges = DoubleArray(count) { it * width }
        val kmh = FloatArray(tl.size) { tl.speedMps[it] * 3.6f }
        return timeInBands(kmh, tl.stepNs, edges) { tl.speedMps[it] > SessionStats.MOVING_MPS }
    }

    /** Lean angle bands in degrees (absolute value), while moving. */
    fun leanBands(tl: SessionTimeline, width: Double = 10.0): Bands {
        val edges = DoubleArray(7) { it * width } // 0..60+
        val abs = FloatArray(tl.size) { kotlin.math.abs(tl.leanDeg[it]) }
        return timeInBands(abs, tl.stepNs, edges) { tl.speedMps[it] > SessionStats.MOVING_MPS }
    }
}
