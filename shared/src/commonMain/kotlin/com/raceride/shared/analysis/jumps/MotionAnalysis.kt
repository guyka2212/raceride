package com.raceride.shared.analysis.jumps

import com.raceride.shared.analysis.Geo
import com.raceride.shared.analysis.SessionStats
import com.raceride.shared.analysis.SessionTimeline
import com.raceride.shared.format.RrdfFile
import com.raceride.shared.format.StandardChannels
import kotlin.math.sqrt

/** Vertical vibration per time window, in g (standard deviation). NaN where the vehicle was not moving. */
class Roughness(val stepNs: Long, val values: FloatArray) {
    /** Average over moving windows: one number for the whole session. */
    val score: Double get() = values.filter { !it.isNaN() }.let { v -> if (v.isEmpty()) Double.NaN else v.average() }
}

/** Jumps and roughness from the accelerometer of a recorded session. */
object MotionAnalysis {
    /** Total acceleration (gravity included) in g, for t >= 0. Uses the raw accelerometer, else the vehicle-frame one. */
    fun accelMagnitude(file: RrdfFile): Pair<LongArray, DoubleArray>? {
        file.channel(StandardChannels.IMU_ACCEL)?.let { a ->
            val idx = (0 until a.size).filter { a.timestamps[it] >= 0 }
            val x = a.columns[0]; val y = a.columns[1]; val z = a.columns[2]
            return LongArray(idx.size) { a.timestamps[idx[it]] } to
                DoubleArray(idx.size) { val i = idx[it]; sqrt(x[i] * x[i] + y[i] * y[i] + z[i] * z[i]) / Geo.G }
        }
        file.channel(StandardChannels.VEH_ACCEL)?.let { a ->
            val idx = (0 until a.size).filter { a.timestamps[it] >= 0 }
            val x = a.columns[0]; val y = a.columns[1]; val z = a.columns[2]
            return LongArray(idx.size) { a.timestamps[idx[it]] } to
                DoubleArray(idx.size) { val i = idx[it]; val v = z[i] + Geo.G; sqrt(x[i] * x[i] + y[i] * y[i] + v * v) / Geo.G }
        }
        return null
    }

    fun jumps(file: RrdfFile): List<Jump> {
        val (t, mag) = accelMagnitude(file) ?: return emptyList()
        val gps = file.channel(StandardChannels.GPS_FIX)
        val speed = gps?.column("speed")
        val det = JumpDetector()
        var g = 0
        for (i in t.indices) {
            if (gps != null && speed != null) {
                while (g < gps.size && gps.timestamps[g] <= t[i]) { det.onSpeed(speed[g]); g++ }
            }
            det.onAccel(t[i], mag[i])
        }
        return det.jumps
    }

    /**
     * Roughness: standard deviation of the vertical acceleration in each [windowNs], while moving and
     * outside jumps. Uses the vehicle-frame vertical axis when the mount was calibrated, else the total.
     */
    fun roughness(file: RrdfFile, tl: SessionTimeline, jumps: List<Jump>, windowNs: Long = 1_000_000_000L): Roughness? {
        val veh = file.channel(StandardChannels.VEH_ACCEL)
        val (t, v) = if (veh != null) {
            val idx = (0 until veh.size).filter { veh.timestamps[it] >= 0 }
            LongArray(idx.size) { veh.timestamps[idx[it]] } to DoubleArray(idx.size) { veh.columns[2][idx[it]] / Geo.G }
        } else accelMagnitude(file) ?: return null
        if (t.isEmpty()) return null
        val n = (maxOf(tl.endNs, t.last()) / windowNs).toInt() + 1
        val sum = DoubleArray(n); val sq = DoubleArray(n); val cnt = IntArray(n)
        for (i in t.indices) {
            val w = (t[i] / windowNs).toInt()
            if (w !in 0 until n) continue
            sum[w] += v[i]; sq[w] += v[i] * v[i]; cnt[w]++
        }
        val out = FloatArray(n) { w ->
            val mid = w * windowNs + windowNs / 2
            val moving = tl.interpolate(tl.speedMps, mid).let { !it.isNaN() && it > SessionStats.MOVING_MPS * 3 }
            val airborne = jumps.any { mid in (it.takeoffNs - windowNs)..(it.landingNs + windowNs) }
            if (cnt[w] < 10 || !moving || airborne) Float.NaN
            else {
                val m = sum[w] / cnt[w]
                sqrt((sq[w] / cnt[w] - m * m).coerceAtLeast(0.0)).toFloat()
            }
        }
        return Roughness(windowNs, out)
    }
}
