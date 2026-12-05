package com.raceride.shared.analysis

import com.raceride.shared.math.Mat3
import com.raceride.shared.math.Vec3
import kotlin.math.sqrt

/**
 * Static calibration: while the phone is still in its mount, the accelerometer measures only gravity
 * (pointing "up" in the sensor's convention). That fixes the vehicle's vertical axis in phone
 * coordinates. The forward axis cannot be known from a still phone; [phoneToVehicle] guesses it
 * from the most common mounts and [YawEstimator] corrects it once the vehicle moves.
 */
class GravityCalibrator {
    private var n = 0
    private var sx = 0.0; private var sy = 0.0; private var sz = 0.0
    private var sxx = 0.0; private var syy = 0.0; private var szz = 0.0

    fun add(x: Double, y: Double, z: Double) {
        n++; sx += x; sy += y; sz += z; sxx += x * x; syy += y * y; szz += z * z
    }

    fun reset() { n = 0; sx = 0.0; sy = 0.0; sz = 0.0; sxx = 0.0; syy = 0.0; szz = 0.0 }

    val count get() = n
    val mean get() = Vec3(sx / n, sy / n, sz / n)

    /** Combined standard deviation of the three axes, m/s². */
    val stdDev: Double
        get() {
            if (n < 2) return Double.POSITIVE_INFINITY
            fun v(s: Double, ss: Double) = maxOf(0.0, ss / n - (s / n) * (s / n))
            return sqrt(v(sx, sxx) + v(sy, syy) + v(sz, szz))
        }

    /** Still enough, and the mean looks like gravity (between 0.8 g and 1.2 g). */
    fun isValid(maxStdDev: Double = STILL_THRESHOLD): Boolean {
        if (n < MIN_SAMPLES) return false
        val g = mean.norm()
        return stdDev <= maxStdDev && g in 7.8..11.8
    }

    companion object {
        const val STILL_THRESHOLD = 0.25 // m/s²: engine idle vibration passes, a hand-held phone does not
        const val MIN_SAMPLES = 50
    }
}

object MountMath {
    /**
     * Rotation phone -> vehicle (x forward, y left, z up). Rows are the vehicle axes in phone coordinates.
     * Forward guess: the direction the back of the phone faces (screen towards the rider), or the top of
     * the phone when it lies flat.
     */
    fun phoneToVehicle(gravityPhone: Vec3, forwardHintPhone: Vec3? = null): Mat3 {
        val up = gravityPhone.normalized()
        fun horizontal(c: Vec3) = c - up * (c dot up)
        val candidates = listOfNotNull(forwardHintPhone, Vec3(0.0, 0.0, -1.0), Vec3(0.0, 1.0, 0.0))
        val fwd = candidates.map { horizontal(it) }.first { it.norm() > 0.5 }.normalized()
        val left = up cross fwd
        return Mat3(doubleArrayOf(fwd.x, fwd.y, fwd.z, left.x, left.y, left.z, up.x, up.y, up.z))
    }

    /** Rotates the vehicle frame about its vertical axis by [angleRad] (counter-clockwise seen from above). */
    fun rotateYaw(phoneToVehicle: Mat3, angleRad: Double): Mat3 = Mat3.rotZ(-angleRad) * phoneToVehicle
}
