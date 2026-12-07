package com.raceride.app.recording

import com.raceride.shared.analysis.Geo
import com.raceride.shared.analysis.jumps.Jump
import com.raceride.shared.analysis.jumps.JumpDetector
import com.raceride.shared.analysis.timing.LapDetector
import com.raceride.shared.analysis.timing.LapTimer
import com.raceride.shared.analysis.timing.TimingEvent
import com.raceride.shared.analysis.timing.TimingLines
import com.raceride.shared.format.LapSummary
import com.raceride.shared.format.Timing
import com.raceride.shared.format.TimingLine

/**
 * Laps and jumps while recording. Uses the same [LapTimer] and [JumpDetector] as the analysis of a
 * finished file, so the live numbers and the session detail agree.
 */
class LiveTiming(private val detectJumps: Boolean) {
    var timing: Timing = Timing()
        private set
    private var timer: LapTimer? = null
    private val jumpDetector = JumpDetector()

    private var lastLat = Double.NaN; private var lastLon = Double.NaN; private var lastNs = 0L
    private var lastBearing = Double.NaN
    // Every fix since the start, so the laps can be re-timed over the whole session at the end
    // (the live timer only starts when the line is set; the lap during which it was set is found afterwards).
    private val fixT = ArrayList<Long>(); private val fixLat = ArrayList<Double>(); private val fixLon = ArrayList<Double>()

    val laps: List<LapSummary> get() = timer?.laps.orEmpty()
    val bestLap: LapSummary? get() = timer?.bestLap
    val jumps: List<Jump> get() = jumpDetector.jumps
    val hasTiming: Boolean get() = timing.startFinish != null
    val hasPosition: Boolean get() = !lastLat.isNaN()

    /** Replaces the lines; laps timed so far with old lines are kept in the file events only. */
    fun setTiming(t: Timing) {
        timing = t
        timer = if (t.startFinish != null) LapTimer(t) else null
    }

    fun onFix(tNs: Long, lat: Double, lon: Double, speedMps: Double, bearingDeg: Double): List<TimingEvent> {
        if (lat.isNaN() || lon.isNaN()) return emptyList()
        jumpDetector.onSpeed(speedMps)
        // Direction of travel: the GPS bearing when moving, else from the last two fixes.
        if (!bearingDeg.isNaN() && !speedMps.isNaN() && speedMps > 2) lastBearing = bearingDeg
        else if (!lastLat.isNaN() && Geo.haversineM(lastLat, lastLon, lat, lon) > 3) lastBearing = TimingLines.bearingDeg(lastLat, lastLon, lat, lon)
        lastLat = lat; lastLon = lon; lastNs = tNs
        fixT += tNs; fixLat += lat; fixLon += lon
        return timer?.onFix(tNs, lat, lon).orEmpty()
    }

    /** [magnitudeG]: total acceleration including gravity, in g. */
    fun onAccel(tNs: Long, magnitudeG: Double): Jump? = if (detectJumps) jumpDetector.onAccel(tNs, magnitudeG) else null

    /** A line across the track at the last position, square to the direction of travel; null without a fix or direction. */
    fun lineHere(widthM: Double): TimingLine? {
        if (lastLat.isNaN() || lastBearing.isNaN()) return null
        return TimingLines.across(lastLat, lastLon, lastBearing, widthM)
    }

    /** Laps over all fixes recorded by this engine with the current lines (what the session detail will show). */
    fun allLaps(): List<LapSummary> =
        if (timing.startFinish == null) emptyList() else LapDetector.detect(fixT, fixLat, fixLon, timing).laps

    fun currentLapNs(nowNs: Long): Long? = timer?.currentLapNs(nowNs)
    /** Gap to the best lap at the same distance into the lap (positive = slower), or null. */
    val deltaNs: Long? get() = timer?.lastDeltaNs
}
