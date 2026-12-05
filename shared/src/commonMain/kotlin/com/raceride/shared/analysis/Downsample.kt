package com.raceride.shared.analysis

import kotlin.math.abs

/**
 * Display downsampling, so charts stay smooth with hundreds of thousands of samples:
 * draw about two points per pixel instead of every sample.
 */
object Downsample {

    /**
     * Largest-Triangle-Three-Buckets over indices `from until to`. Returns the chosen indices in order;
     * keeps the first and last point and the visually important peaks. [x] and [y] must be finite in the range.
     */
    inline fun lttb(from: Int, to: Int, threshold: Int, x: (Int) -> Double, y: (Int) -> Double): IntArray {
        val count = to - from
        if (count <= 0) return IntArray(0)
        if (threshold >= count || threshold < 3) return IntArray(count) { from + it }
        val out = IntArray(threshold)
        out[0] = from
        val bucket = (count - 2).toDouble() / (threshold - 2)
        var a = from
        for (b in 0 until threshold - 2) {
            // average of the next bucket
            val nextStart = from + 1 + ((b + 1) * bucket).toInt()
            val nextEnd = minOf(from + 1 + ((b + 2) * bucket).toInt(), to)
            var avgX = 0.0; var avgY = 0.0
            val nextCount = nextEnd - nextStart
            if (nextCount > 0) {
                for (k in nextStart until nextEnd) { avgX += x(k); avgY += y(k) }
                avgX /= nextCount; avgY /= nextCount
            } else { avgX = x(to - 1); avgY = y(to - 1) }
            // point of the current bucket forming the largest triangle with a and the average
            val start = from + 1 + (b * bucket).toInt()
            val end = minOf(from + 1 + ((b + 1) * bucket).toInt(), to - 1)
            val ax = x(a); val ay = y(a)
            var best = start; var bestArea = -1.0
            for (k in start until end) {
                val area = abs((ax - avgX) * (y(k) - ay) - (ax - x(k)) * (avgY - ay))
                if (area > bestArea) { bestArea = area; best = k }
            }
            out[b + 1] = best
            a = best
        }
        out[threshold - 1] = to - 1
        return out
    }

    /** Runs of consecutive finite values in `from until to`, so a chart can break its line at gaps. */
    fun finiteRuns(y: FloatArray, from: Int = 0, to: Int = y.size): List<IntRange> {
        val runs = ArrayList<IntRange>()
        var start = -1
        for (i in from until to) {
            val ok = !y[i].isNaN()
            if (ok && start < 0) start = i
            if (!ok && start >= 0) { runs += start until i; start = -1 }
        }
        if (start >= 0) runs += start until to
        return runs
    }

    /** LTTB applied per finite run, sharing [pointBudget] between runs by length. */
    fun forChart(y: FloatArray, from: Int, to: Int, pointBudget: Int): List<IntArray> {
        val runs = finiteRuns(y, from, to)
        val total = runs.sumOf { it.last - it.first + 1 }.coerceAtLeast(1)
        return runs.map { r ->
            val len = r.last - r.first + 1
            val budget = maxOf(3, (pointBudget.toLong() * len / total).toInt())
            lttb(r.first, r.last + 1, budget, { it.toDouble() }, { y[it].toDouble() })
        }
    }
}
