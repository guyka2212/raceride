package com.raceride.shared.analysis

import com.raceride.shared.math.Mat3
import com.raceride.shared.math.Vec3
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Finds the forward direction of the vehicle in the phone's mount from driving data.
 *
 * For each GPS interval it compares the acceleration the IMU measured in the provisional vehicle frame
 * (horizontal plane) with the acceleration predicted from GPS speed and the gyro's yaw rate:
 * longitudinal = dv/dt, lateral = v * yawRate. The yaw rate about the vertical axis does not depend on
 * the unknown forward direction, so both components are usable. The angle between measured and
 * predicted vectors (2D Procrustes fit) is the forward-axis error.
 */
class YawEstimator(private val provisional: Mat3) {
    private var sumDot = 0.0
    private var sumCross = 0.0
    private var weight = 0.0
    private var strongSamples = 0

    // IMU means over the current GPS interval
    private var accX = 0.0; private var accY = 0.0; private var gyroZ = 0.0; private var imuN = 0; private var gyroN = 0
    private var lastSpeed = Double.NaN
    private var lastGpsNs = 0L

    /** Linear acceleration (gravity removed), phone frame. */
    fun onLinearAccel(x: Double, y: Double, z: Double) {
        val v = provisional * Vec3(x, y, z)
        accX += v.x; accY += v.y; imuN++
    }

    fun onGyro(x: Double, y: Double, z: Double) {
        gyroZ += (provisional * Vec3(x, y, z)).z; gyroN++
    }

    fun onGpsSpeed(tNs: Long, speedMps: Double) {
        val dt = (tNs - lastGpsNs) / 1e9
        if (!lastSpeed.isNaN() && dt in 0.05..1.5 && imuN > 0 && gyroN > 0 && speedMps > 3.0) {
            val mx = accX / imuN; val my = accY / imuN
            val v = (speedMps + lastSpeed) / 2
            val px = (speedMps - lastSpeed) / dt
            val py = v * gyroZ / gyroN
            val pNorm = hypot(px, py)
            if (pNorm > 1.0 && hypot(mx, my) > 1.0) {
                val w = pNorm
                sumDot += w * (mx * px + my * py) / pNorm
                sumCross += w * (my * px - mx * py) / pNorm
                weight += w
                if (pNorm > 2.0) strongSamples++
            }
        }
        lastSpeed = speedMps; lastGpsNs = tNs
        accX = 0.0; accY = 0.0; gyroZ = 0.0; imuN = 0; gyroN = 0
    }

    /** Measured = Rot(angle) * true, so the forward axis is off by [angleRad] (CCW from above). */
    val angleRad: Double get() = atan2(sumCross, sumDot)

    /** 0..1: agreement of the samples (1 = all point the same way). */
    val consistency: Double get() = if (weight == 0.0) 0.0 else hypot(sumDot, sumCross) / weight

    val isConfident: Boolean get() = strongSamples >= MIN_STRONG_SAMPLES && consistency > 0.6

    /** The refined phone -> vehicle rotation. */
    fun refined(): Mat3 = MountMath.rotateYaw(provisional, angleRad)

    companion object {
        const val MIN_STRONG_SAMPLES = 40

        fun angleBetween(a: Mat3, b: Mat3): Double {
            // compare forward axes (first rows) projected on the horizontal plane of a
            val fa = Vec3(a[0, 0], a[0, 1], a[0, 2]); val fb = Vec3(b[0, 0], b[0, 1], b[0, 2])
            val la = Vec3(a[1, 0], a[1, 1], a[1, 2])
            return abs(atan2(fb dot la, fb dot fa))
        }
    }
}
