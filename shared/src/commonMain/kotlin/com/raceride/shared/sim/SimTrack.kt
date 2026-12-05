package com.raceride.shared.sim

import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random

/** A closed track sampled every [step] metres in a local East/North/Up frame (metres). */
class SimTrack(
    val x: DoubleArray,
    val y: DoubleArray,
    val z: DoubleArray,
    /** ENU heading, radians, counter-clockwise from East. */
    val heading: DoubleArray,
    /** Signed curvature 1/m, positive = left turn. */
    val curvature: DoubleArray,
    val step: Double,
) {
    val n get() = x.size
    val length get() = n * step

    class Point(val x: Double, val y: Double, val z: Double, val heading: Double, val curvature: Double, val slope: Double, val zCurv: Double)

    /** Interpolated state at distance [s] (wraps around). */
    fun at(s: Double): Point {
        val u = ((s % length) + length) % length / step
        val i = floor(u).toInt() % n
        val j = (i + 1) % n
        val f = u - floor(u)
        fun lerp(a: DoubleArray) = a[i] + (a[j] - a[i]) * f
        var dh = heading[j] - heading[i]
        if (dh > PI) dh -= 2 * PI
        if (dh < -PI) dh += 2 * PI
        val k = (i - 1 + n) % n
        val slope = (z[j] - z[k]) / (2 * step)
        val zCurv = (z[j] - 2 * z[i] + z[k]) / (step * step)
        return Point(lerp(x), lerp(y), lerp(z), heading[i] + dh * f, lerp(curvature), slope, zCurv)
    }

    companion object {
        /**
         * Smooth, non-self-intersecting closed loop from a perturbed circle.
         * [elevation] gives height (m) as a function of normalized position 0..1.
         */
        fun generate(radius: Double, seed: Int, harmonics: Int = 3, roughness: Double = 0.5,
                     elevation: (Double) -> Double = { 0.0 }, step: Double = 1.0): SimTrack {
            val rnd = Random(seed)
            val amps = DoubleArray(harmonics) { roughness / harmonics * (0.5 + rnd.nextDouble()) }
            val freqs = IntArray(harmonics) { 2 + it + rnd.nextInt(2) * it }
            val phases = DoubleArray(harmonics) { rnd.nextDouble() * 2 * PI }
            val fine = 20_000
            val fx = DoubleArray(fine); val fy = DoubleArray(fine)
            for (i in 0 until fine) {
                val t = 2 * PI * i / fine
                var r = 1.0
                for (h in 0 until harmonics) r += amps[h] * sin(freqs[h] * t + phases[h])
                fx[i] = radius * r * cos(t); fy[i] = radius * r * sin(t)
            }
            // resample at equal arc length
            val cum = DoubleArray(fine + 1)
            for (i in 1..fine) cum[i] = cum[i - 1] + hypot(fx[i % fine] - fx[i - 1], fy[i % fine] - fy[i - 1])
            val total = cum[fine]
            val n = (total / step).toInt()
            val realStep = total / n
            val x = DoubleArray(n); val y = DoubleArray(n)
            var seg = 0
            for (k in 0 until n) {
                val s = k * realStep
                while (cum[seg + 1] < s) seg++
                val f = (s - cum[seg]) / (cum[seg + 1] - cum[seg])
                val a = seg; val b = (seg + 1) % fine
                x[k] = fx[a] + (fx[b] - fx[a]) * f; y[k] = fy[a] + (fy[b] - fy[a]) * f
            }
            val heading = DoubleArray(n) { k ->
                val a = (k - 1 + n) % n; val b = (k + 1) % n
                atan2(y[b] - y[a], x[b] - x[a])
            }
            val rawK = DoubleArray(n) { k ->
                var d = heading[(k + 1) % n] - heading[(k - 1 + n) % n]
                while (d > PI) d -= 2 * PI
                while (d < -PI) d += 2 * PI
                d / (2 * realStep)
            }
            val w = 5
            val curvature = DoubleArray(n) { k -> (-w..w).sumOf { rawK[(k + it + n) % n] } / (2 * w + 1) }
            val z = DoubleArray(n) { elevation(it.toDouble() / n) }
            return SimTrack(x, y, z, heading, curvature, realStep)
        }
    }
}

/** Speed limits per track point from curvature plus acceleration/braking passes. */
internal fun speedProfile(track: SimTrack, vTop: Double, aLat: Double, aAcc: Double, aBrake: Double,
                          cap: (Int) -> Double = { Double.MAX_VALUE }): DoubleArray {
    val n = track.n
    val ds = track.step
    val v = DoubleArray(n) { i ->
        // look at neighbours too, so the 1 m discretization cannot hide a curvature peak
        val k = (-2..2).maxOf { abs(track.curvature[(i + it + n) % n]) }
        minOf(vTop, if (k < 1e-6) vTop else kotlin.math.sqrt(aLat / k), cap(i))
    }
    repeat(2) {
        for (j in 0 until 2 * n) { // forward: acceleration limit, fades as speed rises
            val i = j % n; val nx = (i + 1) % n
            val a = aAcc * (1 - v[i] / (vTop * 1.05))
            v[nx] = minOf(v[nx], kotlin.math.sqrt(v[i] * v[i] + 2 * maxOf(a, 0.2) * ds))
        }
        for (j in 2 * n - 1 downTo 0) { // backward: braking limit
            val i = j % n; val nx = (i + 1) % n
            v[i] = minOf(v[i], kotlin.math.sqrt(v[nx] * v[nx] + 2 * aBrake * ds))
        }
    }
    return v
}
