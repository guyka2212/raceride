package com.raceride.shared.analysis

import com.raceride.shared.format.ComputedBy
import com.raceride.shared.format.LapSummary
import com.raceride.shared.format.RrdfFile
import com.raceride.shared.format.SessionSummary
import com.raceride.shared.format.StandardChannels
import kotlin.math.abs
import kotlin.math.exp

/**
 * Online session statistics, fed while recording (and by [fromFile] for files without a summary).
 * Distance integrates GPS Doppler speed, which is more accurate than summing position jumps.
 */
class SessionStats {
    var distanceM = 0.0; private set
    var maxSpeedMps = 0.0; private set
    var maxAccelG = 0.0; private set
    var maxBrakeG = 0.0; private set
    var maxLatG = 0.0; private set
    var elevGainM = 0.0; private set
    var elevLossM = 0.0; private set
    var lastSpeedMps = Double.NaN; private set

    private var movingTimeS = 0.0
    private var movingDistM = 0.0
    private var lastGpsNs = Long.MIN_VALUE

    private var fLong = 0.0; private var fLat = 0.0; private var lastAccNs = Long.MIN_VALUE

    private var altRef = Double.NaN
    private var altSource = 0 // 0 none, 1 gps, 2 baro (baro wins once seen)

    fun onGps(tNs: Long, speedMps: Double, hAccM: Double, altM: Double) {
        if (!speedMps.isNaN()) {
            if (lastGpsNs != Long.MIN_VALUE && !lastSpeedMps.isNaN()) {
                val dt = (tNs - lastGpsNs) / 1e9
                if (dt in 0.0..3.0) {
                    val v = (speedMps + lastSpeedMps) / 2
                    val d = v * dt
                    distanceM += d
                    if (v > MOVING_MPS) { movingTimeS += dt; movingDistM += d }
                }
            }
            if (hAccM.isNaN() || hAccM < 25) maxSpeedMps = maxOf(maxSpeedMps, speedMps)
            lastSpeedMps = speedMps
            lastGpsNs = tNs
        }
        if (altSource < 2 && !altM.isNaN()) { altSource = 1; onAltitude(altM, GPS_HYSTERESIS_M) }
    }

    fun onPressure(hPa: Double) {
        if (hPa.isNaN()) return
        if (altSource < 2) { altSource = 2; altRef = Double.NaN; elevGainM = 0.0; elevLossM = 0.0 }
        onAltitude(Geo.pressureAltitudeM(hPa), BARO_HYSTERESIS_M)
    }

    private fun onAltitude(alt: Double, hysteresis: Double) {
        if (altRef.isNaN()) { altRef = alt; return }
        val d = alt - altRef
        if (d > hysteresis) { elevGainM += d; altRef = alt } else if (d < -hysteresis) { elevLossM -= d; altRef = alt }
    }

    /** Vehicle-frame horizontal acceleration (m/s², gravity removed). Smoothed (~0.1 s) before taking maxima. */
    fun onVehicleAccel(tNs: Long, long: Double, lat: Double) {
        val dt = if (lastAccNs == Long.MIN_VALUE) 0.0 else (tNs - lastAccNs) / 1e9
        lastAccNs = tNs
        val a = 1 - exp(-dt / SMOOTH_TAU_S)
        fLong += (long - fLong) * a; fLat += (lat - fLat) * a
        maxAccelG = maxOf(maxAccelG, fLong / Geo.G)
        maxBrakeG = maxOf(maxBrakeG, -fLong / Geo.G)
        maxLatG = maxOf(maxLatG, abs(fLat) / Geo.G)
    }

    val avgMovingSpeedMps get() = if (movingTimeS > 0) movingDistM / movingTimeS else 0.0

    fun summary(durationNs: Long, laps: List<LapSummary> = emptyList(), jumpCount: Int? = null, maxAirNs: Long? = null, app: String? = null) =
        SessionSummary(
            durationNs = durationNs, distanceM = distanceM, maxSpeedMps = maxSpeedMps, avgSpeedMps = avgMovingSpeedMps,
            maxAccelG = maxAccelG, maxBrakeG = maxBrakeG, maxLatG = maxLatG,
            elevGainM = elevGainM, elevLossM = elevLossM,
            lapCount = laps.size.takeIf { laps.isNotEmpty() }, bestLapNs = laps.minOfOrNull { it.lapNs }, laps = laps,
            jumpCount = jumpCount, maxAirNs = maxAirNs,
            computedBy = ComputedBy(app, ALGO_VERSION),
        )

    companion object {
        const val ALGO_VERSION = 1
        const val MOVING_MPS = 1.0
        const val SMOOTH_TAU_S = 0.1
        const val BARO_HYSTERESIS_M = 1.5
        const val GPS_HYSTERESIS_M = 4.0

        /** Recomputes statistics from a file's channels (used for crashed recordings). */
        fun fromFile(f: RrdfFile, app: String? = null): SessionSummary =
            replay(f).summary(f.durationNs, f.metadata.summary?.laps ?: emptyList(), app = app)

        /** Feeds a file's recorded samples into a fresh accumulator (also used to continue live stats after a resume). */
        fun replay(f: RrdfFile): SessionStats {
            val s = SessionStats()
            f.channel(StandardChannels.GPS_FIX)?.let { g ->
                val sp = g.column("speed"); val acc = g.column("hAcc"); val alt = g.column("altEllipsoid")
                for (i in 0 until g.size) if (g.timestamps[i] >= 0) s.onGps(g.timestamps[i], sp?.get(i) ?: Double.NaN, acc?.get(i) ?: Double.NaN, alt?.get(i) ?: Double.NaN)
            }
            f.channel(StandardChannels.ENV_PRESSURE)?.let { p -> for (i in 0 until p.size) if (p.timestamps[i] >= 0) s.onPressure(p.columns[0][i]) }
            f.channel(StandardChannels.VEH_ACCEL)?.let { a ->
                for (i in 0 until a.size) if (a.timestamps[i] >= 0) s.onVehicleAccel(a.timestamps[i], a.columns[0][i], a.columns[1][i])
            }
            return s
        }
    }
}
