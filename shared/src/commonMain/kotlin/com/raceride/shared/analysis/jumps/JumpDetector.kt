package com.raceride.shared.analysis.jumps

import com.raceride.shared.analysis.Geo

/** One jump. [heightM] is a rough estimate (see [JumpDetector]). */
data class Jump(val n: Int, val takeoffNs: Long, val airNs: Long, val landingG: Double, val heightM: Double) {
    val landingNs: Long get() = takeoffNs + airNs
}

/**
 * Finds jumps from the total acceleration the phone feels, one sample at a time. In the air the
 * accelerometer reads close to 0 g (free fall), so a jump is a stretch below [thresholdG] lasting at
 * least [minAirNs]. The landing force is the peak in the [landingWindowNs] after touching down.
 *
 * Height assumes take-off and landing at the same level: h = g·t²/8. Landing lower than the take-off
 * (a step-down) makes the estimate too high, landing higher makes it too low.
 */
class JumpDetector(
    private val thresholdG: Double = 0.4,
    private val minAirNs: Long = 200_000_000L,
    private val maxAirNs: Long = 5_000_000_000L,
    /** Above-threshold blips shorter than this inside a flight are ignored. */
    private val blipNs: Long = 60_000_000L,
    private val landingWindowNs: Long = 400_000_000L,
    /** If GPS speed is known, take-offs slower than this are ignored (a dropped phone is not a jump). */
    private val minSpeedMps: Double = 3.0,
) {
    private enum class State { GROUND, AIR, LANDING }

    private var state = State.GROUND
    private var airStart = 0L
    private var aboveSince = Long.MIN_VALUE
    private var landedAt = 0L
    private var peakG = 0.0
    /** Highest reading since the possible touchdown, before it is confirmed (the landing spike can be that short). */
    private var pendingPeak = 0.0
    private var speedAtTakeoff = Double.NaN
    private var lastSpeed = Double.NaN
    private val window = DoubleArray(3)
    private var count = 0

    private val _jumps = ArrayList<Jump>()
    val jumps: List<Jump> get() = _jumps
    val inAir: Boolean get() = state == State.AIR

    fun onSpeed(speedMps: Double) { if (!speedMps.isNaN()) lastSpeed = speedMps }

    /** Feeds one accelerometer sample (total acceleration, gravity included, in g). Returns a jump when one ends. */
    fun onAccel(tNs: Long, magnitudeG: Double): Jump? {
        if (magnitudeG.isNaN()) return null
        window[count % 3] = magnitudeG; count++
        val smooth = if (count >= 3) window.average() else magnitudeG
        when (state) {
            State.GROUND -> if (smooth < thresholdG) {
                state = State.AIR; airStart = tNs; aboveSince = Long.MIN_VALUE; speedAtTakeoff = lastSpeed
            }
            State.AIR -> {
                if (smooth >= thresholdG) {
                    if (aboveSince == Long.MIN_VALUE) { aboveSince = tNs; pendingPeak = 0.0 }
                    pendingPeak = maxOf(pendingPeak, smooth, magnitudeG)
                    if (tNs - aboveSince >= blipNs) land(aboveSince, pendingPeak)
                } else aboveSince = Long.MIN_VALUE
                if (state == State.AIR && tNs - airStart > maxAirNs) state = State.GROUND // phone thrown or free-falling: not a jump
            }
            State.LANDING -> {
                peakG = maxOf(peakG, smooth, magnitudeG)
                if (tNs - landedAt >= landingWindowNs) return finish()
            }
        }
        return null
    }

    private fun land(at: Long, g: Double) {
        val air = at - airStart
        val tooSlow = !speedAtTakeoff.isNaN() && speedAtTakeoff < minSpeedMps
        if (air < minAirNs || tooSlow) { state = State.GROUND; return }
        state = State.LANDING; landedAt = at; peakG = g
    }

    private fun finish(): Jump {
        state = State.GROUND
        val air = landedAt - airStart
        val t = air / 1e9
        val j = Jump(_jumps.size + 1, airStart, air, peakG, Geo.G * t * t / 8)
        _jumps += j
        return j
    }
}
