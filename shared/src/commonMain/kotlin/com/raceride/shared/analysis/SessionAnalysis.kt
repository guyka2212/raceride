package com.raceride.shared.analysis

import com.raceride.shared.analysis.corners.Corner
import com.raceride.shared.analysis.corners.CornerDetector
import com.raceride.shared.analysis.jumps.Jump
import com.raceride.shared.analysis.jumps.MotionAnalysis
import com.raceride.shared.analysis.jumps.Roughness
import com.raceride.shared.analysis.timing.LapAnalysis
import com.raceride.shared.analysis.timing.LapDetection
import com.raceride.shared.analysis.timing.LapDetector
import com.raceride.shared.analysis.timing.LapStats
import com.raceride.shared.analysis.timing.LapTrace
import com.raceride.shared.format.RrdfFile
import com.raceride.shared.format.SessionSummary
import com.raceride.shared.format.SessionType
import com.raceride.shared.format.StandardChannels
import com.raceride.shared.format.Timing

/**
 * Laps, sectors, corners, jumps and roughness of a session: everything the summary views show
 * beyond the plain statistics. Computed from the raw data, so it can be redone with other timing lines.
 */
class SessionAnalysis(
    val timing: Timing,
    val detection: LapDetection,
    val laps: List<LapStats>,
    /** The lap the corners were found on (the best lap), or null when corners cover the whole session. */
    val referenceLap: LapStats?,
    val corners: List<Corner>,
    val jumps: List<Jump>,
    val roughness: Roughness?,
    /** Average GPS fix rate, which limits lap timing accuracy. */
    val gpsRateHz: Double,
) {
    val bestLap: LapStats? get() = detection.best?.let { b -> laps.firstOrNull { it.lap.n == b.n } }
    val theoreticalBestNs: Long? get() = detection.theoreticalBestNs
    val hasTiming: Boolean get() = timing.startFinish != null

    /** Typical uncertainty of one lap time, from the GPS rate (see the honest notes in the README). */
    val lapAccuracyS: Double get() = when {
        gpsRateHz >= 8 -> 0.05
        gpsRateHz >= 4 -> 0.1
        else -> 0.25
    }

    fun trace(tl: SessionTimeline, lapN: Int): LapTrace? = laps.firstOrNull { it.lap.n == lapN }?.let { LapAnalysis.trace(tl, it) }

    /** The stored summary with laps and jumps replaced by this analysis. */
    fun applyTo(summary: SessionSummary, isKarting: Boolean): SessionSummary = summary.copy(
        lapCount = detection.laps.size.takeIf { it > 0 },
        bestLapNs = detection.best?.lapNs,
        laps = detection.laps,
        jumpCount = if (isKarting) summary.jumpCount else jumps.size,
        maxAirNs = if (isKarting) summary.maxAirNs else jumps.maxOfOrNull { it.airNs },
    )

    companion object {
        fun of(file: RrdfFile, tl: SessionTimeline, timing: Timing = file.metadata.timing): SessionAnalysis {
            val detection = LapDetector.detect(file, timing)
            val gpsRate = gpsRate(file)
            val smoothM = smoothingFor(tl, gpsRate)

            // Corners: found on the best lap (numbered consistently on every lap), else over the whole session.
            val prelim = LapAnalysis.stats(tl, detection.laps, emptyList(), null)
            val ref = detection.best?.let { b -> prelim.firstOrNull { it.lap.n == b.n } }
            val corners = if (ref != null) CornerDetector.detect(tl, ref.startIdx, ref.endIdx + 1, smoothM)
            else CornerDetector.detect(tl, smoothM = smoothM)
            val refStats = ref?.let { r -> LapAnalysis.stats(tl, listOf(r.lap), corners, r).first() }
            val laps = LapAnalysis.stats(tl, detection.laps, corners, refStats)

            val isDirt = file.metadata.type == SessionType.DIRTBIKE
            val jumps = MotionAnalysis.jumps(file)
            val roughness = if (isDirt) MotionAnalysis.roughness(file, tl, jumps) else null
            return SessionAnalysis(detection.timing, detection, laps, laps.firstOrNull { it.lap.n == ref?.lap?.n }, corners,
                if (isDirt) jumps else emptyList(), roughness, gpsRate)
        }

        fun gpsRate(file: RrdfFile): Double {
            val gps = file.channel(StandardChannels.GPS_FIX) ?: return 0.0
            val n = gps.timestamps.count { it >= 0 }
            return if (file.durationNs > 0) n / (file.durationNs / 1e9) else 0.0
        }

        /** Heading smoothing: at least 12 m, more when GPS fixes are far apart (slow GPS, high speed). */
        private fun smoothingFor(tl: SessionTimeline, rateHz: Double): Double {
            val moving = tl.speedMps.filter { !it.isNaN() && it > 2f }.sorted()
            val typical = if (moving.isEmpty()) 10.0 else moving[moving.size / 2].toDouble()
            val spacing = if (rateHz > 0) typical / rateHz else 20.0
            return maxOf(12.0, spacing * 0.8)
        }
    }
}
