package com.raceride.shared.analysis

import com.raceride.shared.format.RrdfFile
import com.raceride.shared.format.StandardChannels
import kotlin.math.PI

/**
 * Every channel the replay and charts need, resampled onto one regular time grid
 * (`timeNs(i) = startNs + i * stepNs`). Seeking is O(1) and all series line up exactly.
 *
 * Missing data is NaN (no GPS yet, a GPS gap, a sensor the phone does not have).
 * Units: degrees for lat/lon/lean/pitch, m/s for speed, m for altitude and distance, g for accelerations.
 */
class SessionTimeline(
    val startNs: Long,
    val stepNs: Long,
    val lat: DoubleArray,
    val lon: DoubleArray,
    val speedMps: FloatArray,
    val altitudeM: FloatArray,
    /** Distance travelled since the start, integrated from GPS speed (same method as [SessionStats]). */
    val distanceM: DoubleArray,
    val gLong: FloatArray,
    val gLat: FloatArray,
    val leanDeg: FloatArray,
    val pitchDeg: FloatArray,
    val hAccM: FloatArray,
) {
    val size: Int get() = lat.size
    val endNs: Long get() = startNs + (size - 1).coerceAtLeast(0) * stepNs
    val hasPosition: Boolean = lat.any { !it.isNaN() }
    val hasAttitude: Boolean = leanDeg.any { !it.isNaN() }
    val hasAltitude: Boolean = altitudeM.any { !it.isNaN() }
    val hasAccel: Boolean = gLong.any { !it.isNaN() }

    fun timeNs(i: Int): Long = startNs + i * stepNs

    /** Nearest grid index for a time, clamped to the session. */
    fun indexAt(tNs: Long): Int {
        if (size == 0) return 0
        val i = ((tNs - startNs + stepNs / 2) / stepNs).toInt()
        return i.coerceIn(0, size - 1)
    }

    /** Value at an arbitrary time, interpolated between grid points (for smooth marker motion). */
    fun interpolate(series: FloatArray, tNs: Long): Double = interpolate(tNs) { series[it].toDouble() }
    fun interpolate(series: DoubleArray, tNs: Long): Double = interpolate(tNs) { series[it] }

    private inline fun interpolate(tNs: Long, get: (Int) -> Double): Double {
        if (size == 0) return Double.NaN
        val x = (tNs - startNs).toDouble() / stepNs
        if (x <= 0) return get(0)
        if (x >= size - 1) return get(size - 1)
        val i = x.toInt(); val f = x - i
        val a = get(i); val b = get(i + 1)
        return if (a.isNaN() || b.isNaN()) (if (f < 0.5) a else b) else a + (b - a) * f
    }

    companion object {
        const val DEFAULT_RATE_HZ = 50
        private const val GPS_MAX_GAP_NS = 3_000_000_000L
        private const val IMU_MAX_GAP_NS = 500_000_000L
        private const val BARO_MAX_GAP_NS = 2_000_000_000L
        private const val G_SMOOTH_TAU_S = SessionStats.SMOOTH_TAU_S

        /** Builds the timeline from the recorded part of a session (t >= 0; calibration samples are left out). */
        fun from(f: RrdfFile, rateHz: Int = DEFAULT_RATE_HZ): SessionTimeline {
            val step = 1_000_000_000L / rateHz
            val end = maxOf(f.durationNs, 0L)
            val n = (end / step).toInt() + 1

            val gps = f.channel(StandardChannels.GPS_FIX)
            fun gpsCol(name: String) = gps?.column(name)?.let { Resample.linear(gps.timestamps, it, 0, step, n, GPS_MAX_GAP_NS) } ?: nan(n)
            val lat = gpsCol("lat")
            val lon = gpsCol("lon")
            val speed = gpsCol("speed")
            val hAcc = gpsCol("hAcc")
            val gpsAlt = gpsCol("altMsl").takeIf { a -> a.any { !it.isNaN() } } ?: gpsCol("altEllipsoid")

            val altitude = f.channel(StandardChannels.ENV_PRESSURE)?.let { p ->
                val baro = Resample.averaged(p.timestamps, p.columns[0], 0, step, n, BARO_MAX_GAP_NS)
                for (i in baro.indices) if (!baro[i].isNaN()) baro[i] = Geo.pressureAltitudeM(baro[i])
                anchorToGps(baro, gpsAlt)
            }.let { Resample.boxFilter(it ?: gpsAlt, half = rateHz) } // ±1 s: altitude sensors are noisy

            val veh = f.channel(StandardChannels.VEH_ACCEL)
            fun accel(name: String): DoubleArray = veh?.column(name)?.let {
                val avg = Resample.averaged(veh.timestamps, it, 0, step, n, IMU_MAX_GAP_NS)
                for (i in avg.indices) avg[i] /= Geo.G
                Resample.smooth(avg, step, G_SMOOTH_TAU_S)
            } ?: nan(n)

            val att = f.channel(StandardChannels.VEH_ATTITUDE)
            fun angle(name: String): DoubleArray = att?.column(name)?.let {
                val a = Resample.averaged(att.timestamps, it, 0, step, n, IMU_MAX_GAP_NS)
                for (i in a.indices) a[i] = a[i] * 180 / PI
                a
            } ?: nan(n)

            return SessionTimeline(
                startNs = 0, stepNs = step, lat = lat, lon = lon,
                speedMps = speed.toFloats(), altitudeM = altitude.toFloats(),
                distanceM = integrate(speed, step),
                gLong = accel("long").toFloats(), gLat = accel("lat").toFloats(),
                leanDeg = angle("roll").toFloats(), pitchDeg = angle("pitch").toFloats(),
                hAccM = hAcc.toFloats(),
            )
        }

        private fun nan(n: Int) = DoubleArray(n) { Double.NaN }
        private fun DoubleArray.toFloats() = FloatArray(size) { this[it].toFloat() }

        private fun integrate(speed: DoubleArray, step: Long): DoubleArray {
            val dt = step / 1e9
            val out = DoubleArray(speed.size)
            var d = 0.0
            for (i in speed.indices) {
                if (i > 0) {
                    val a = speed[i - 1]; val b = speed[i]
                    if (!a.isNaN() && !b.isNaN()) d += (a + b) / 2 * dt
                }
                out[i] = d
            }
            return out
        }

        /**
         * Barometric altitude is smooth but only relative (weather moves it); GPS altitude is absolute but noisy.
         * Shift the barometric curve so its median matches the GPS median: smooth shape, plausible level.
         */
        private fun anchorToGps(baro: DoubleArray, gps: DoubleArray): DoubleArray {
            val diffs = baro.indices.filter { !baro[it].isNaN() && !gps[it].isNaN() }.map { gps[it] - baro[it] }
            if (diffs.isEmpty()) return baro
            val offset = diffs.sorted()[diffs.size / 2]
            return DoubleArray(baro.size) { baro[it] + offset }
        }
    }
}
