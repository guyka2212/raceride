package com.raceride.shared.analysis

import com.raceride.shared.format.Column
import kotlin.math.exp

/** Puts irregularly timed samples onto a regular grid `start + i * step` (i in 0 until n). */
internal object Resample {

    /**
     * Linear interpolation between neighbouring samples. Grid points that fall in a gap longer than
     * [maxGapNs], or further than [maxGapNs] / 2 outside the recorded range, are NaN.
     */
    fun linear(ts: LongArray, col: Column, start: Long, step: Long, n: Int, maxGapNs: Long): DoubleArray {
        val out = DoubleArray(n) { Double.NaN }
        if (ts.isEmpty()) return out
        var j = 0
        for (i in 0 until n) {
            val t = start + i * step
            while (j + 1 < ts.size && ts[j + 1] <= t) j++
            val t0 = ts[j]
            if (t < t0) { // before the first sample
                if (t0 - t <= maxGapNs / 2) out[i] = col[j]
                continue
            }
            if (j + 1 >= ts.size) { // at or after the last sample
                if (t - t0 <= maxGapNs / 2) out[i] = col[j]
                continue
            }
            val t1 = ts[j + 1]
            if (t1 - t0 > maxGapNs) continue
            val a = col[j]; val b = col[j + 1]
            out[i] = if (t1 == t0) b else a + (b - a) * ((t - t0).toDouble() / (t1 - t0))
        }
        return out
    }

    /**
     * Mean of the samples in each grid cell `[t - step/2, t + step/2)`, so a 100 Hz channel on a 50 Hz
     * grid averages pairs instead of dropping every second sample. Empty cells fall back to [linear].
     */
    fun averaged(ts: LongArray, col: Column, start: Long, step: Long, n: Int, maxGapNs: Long): DoubleArray {
        val out = linear(ts, col, start, step, n, maxGapNs)
        var j = 0
        for (i in 0 until n) {
            val lo = start + i * step - step / 2
            val hi = lo + step
            while (j < ts.size && ts[j] < lo) j++
            var k = j; var sum = 0.0; var count = 0
            while (k < ts.size && ts[k] < hi) { val v = col[k]; if (!v.isNaN()) { sum += v; count++ }; k++ }
            if (count > 0) out[i] = sum / count
        }
        return out
    }

    /** Causal exponential smoothing with time constant [tauS], the same filter [SessionStats] uses for g maxima. */
    fun smooth(values: DoubleArray, stepNs: Long, tauS: Double): DoubleArray {
        val a = 1 - exp(-(stepNs / 1e9) / tauS)
        val out = DoubleArray(values.size)
        var f = Double.NaN
        for (i in values.indices) {
            val v = values[i]
            f = when {
                v.isNaN() -> Double.NaN
                f.isNaN() -> v
                else -> f + (v - f) * a
            }
            out[i] = f
        }
        return out
    }

    /** Centred moving average over ±[half] samples, ignoring NaN; NaN stays NaN. Used to calm altitude noise. */
    fun boxFilter(values: DoubleArray, half: Int): DoubleArray {
        val out = DoubleArray(values.size) { Double.NaN }
        var sum = 0.0; var count = 0
        var lo = 0; var hi = -1 // current window [lo, hi]
        for (i in values.indices) {
            while (hi < minOf(values.size - 1, i + half)) { hi++; if (!values[hi].isNaN()) { sum += values[hi]; count++ } }
            while (lo < i - half) { if (!values[lo].isNaN()) { sum -= values[lo]; count-- }; lo++ }
            if (!values[i].isNaN() && count > 0) out[i] = sum / count
        }
        return out
    }
}
