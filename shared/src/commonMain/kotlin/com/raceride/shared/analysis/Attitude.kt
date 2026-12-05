package com.raceride.shared.analysis

import com.raceride.shared.math.Mat3
import com.raceride.shared.math.Vec3
import kotlin.math.atan2
import kotlin.math.sqrt

/** Roll (lean, > 0 = right side down) and pitch (> 0 = nose up) of the vehicle, radians. */
data class Attitude(val roll: Double, val pitch: Double)

object AttitudeMath {
    /**
     * @param quat rotation vector quaternion (x, y, z, w), phone -> world (Android TYPE_ROTATION_VECTOR)
     * @param phoneToVehicle calibration matrix
     */
    fun fromRotationVector(qx: Double, qy: Double, qz: Double, qw: Double, phoneToVehicle: Mat3): Attitude {
        val rWp = Mat3.fromQuaternion(qx, qy, qz, qw)
        val upPhone = Vec3(rWp[2, 0], rWp[2, 1], rWp[2, 2]) // world up expressed in phone frame
        return fromUpVector(phoneToVehicle * upPhone)
    }

    /** Same from a gravity / accelerometer vector in phone frame (only valid when not accelerating). */
    fun fromGravity(gravityPhone: Vec3, phoneToVehicle: Mat3): Attitude = fromUpVector(phoneToVehicle * gravityPhone.normalized())

    private fun fromUpVector(u: Vec3) = Attitude(
        roll = atan2(u.y, u.z),
        pitch = atan2(-u.x, sqrt(u.y * u.y + u.z * u.z)),
    )
}
