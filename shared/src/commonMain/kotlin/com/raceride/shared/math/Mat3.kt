package com.raceride.shared.math

import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

data class Vec3(val x: Double, val y: Double, val z: Double) {
    operator fun plus(o: Vec3) = Vec3(x + o.x, y + o.y, z + o.z)
    operator fun minus(o: Vec3) = Vec3(x - o.x, y - o.y, z - o.z)
    operator fun times(k: Double) = Vec3(x * k, y * k, z * k)
    fun norm() = sqrt(x * x + y * y + z * z)
    infix fun dot(o: Vec3) = x * o.x + y * o.y + z * o.z
    infix fun cross(o: Vec3) = Vec3(y * o.z - z * o.y, z * o.x - x * o.z, x * o.y - y * o.x)
    fun normalized(): Vec3 { val n = norm(); return if (n < 1e-12) this else Vec3(x / n, y / n, z / n) }

    companion object { val ZERO = Vec3(0.0, 0.0, 0.0) }
}

/** Row-major 3x3 matrix. */
class Mat3(val m: DoubleArray) {
    init { require(m.size == 9) }

    operator fun get(r: Int, c: Int) = m[r * 3 + c]

    operator fun times(v: Vec3) = Vec3(
        m[0] * v.x + m[1] * v.y + m[2] * v.z,
        m[3] * v.x + m[4] * v.y + m[5] * v.z,
        m[6] * v.x + m[7] * v.y + m[8] * v.z,
    )

    operator fun times(o: Mat3) = Mat3(DoubleArray(9) { i ->
        val r = i / 3; val c = i % 3
        this[r, 0] * o[0, c] + this[r, 1] * o[1, c] + this[r, 2] * o[2, c]
    })

    fun transpose() = Mat3(DoubleArray(9) { i -> this[i % 3, i / 3] })
    fun toList(): List<Double> = m.toList()

    /** Unit quaternion (x, y, z, w) of this rotation matrix. */
    fun toQuaternion(): DoubleArray {
        val tr = m[0] + m[4] + m[8]
        return if (tr > 0) {
            val s = sqrt(tr + 1.0) * 2
            doubleArrayOf((this[2, 1] - this[1, 2]) / s, (this[0, 2] - this[2, 0]) / s, (this[1, 0] - this[0, 1]) / s, 0.25 * s)
        } else if (m[0] > m[4] && m[0] > m[8]) {
            val s = sqrt(1.0 + m[0] - m[4] - m[8]) * 2
            doubleArrayOf(0.25 * s, (this[0, 1] + this[1, 0]) / s, (this[0, 2] + this[2, 0]) / s, (this[2, 1] - this[1, 2]) / s)
        } else if (m[4] > m[8]) {
            val s = sqrt(1.0 + m[4] - m[0] - m[8]) * 2
            doubleArrayOf((this[0, 1] + this[1, 0]) / s, 0.25 * s, (this[1, 2] + this[2, 1]) / s, (this[0, 2] - this[2, 0]) / s)
        } else {
            val s = sqrt(1.0 + m[8] - m[0] - m[4]) * 2
            doubleArrayOf((this[0, 2] + this[2, 0]) / s, (this[1, 2] + this[2, 1]) / s, 0.25 * s, (this[1, 0] - this[0, 1]) / s)
        }
    }

    companion object {
        val IDENTITY = Mat3(doubleArrayOf(1.0, 0.0, 0.0, 0.0, 1.0, 0.0, 0.0, 0.0, 1.0))
        fun rotX(a: Double) = Mat3(doubleArrayOf(1.0, 0.0, 0.0, 0.0, cos(a), -sin(a), 0.0, sin(a), cos(a)))
        fun rotY(a: Double) = Mat3(doubleArrayOf(cos(a), 0.0, sin(a), 0.0, 1.0, 0.0, -sin(a), 0.0, cos(a)))
        fun rotZ(a: Double) = Mat3(doubleArrayOf(cos(a), -sin(a), 0.0, sin(a), cos(a), 0.0, 0.0, 0.0, 1.0))
        fun fromList(l: List<Double>) = Mat3(l.toDoubleArray())

        /** Rotation matrix of unit quaternion (x, y, z, w), e.g. Android's rotation vector (device -> world). */
        fun fromQuaternion(x: Double, y: Double, z: Double, w: Double): Mat3 {
            val n = sqrt(x * x + y * y + z * z + w * w).takeIf { it > 1e-9 } ?: 1.0
            val qx = x / n; val qy = y / n; val qz = z / n; val qw = w / n
            return Mat3(doubleArrayOf(
                1 - 2 * (qy * qy + qz * qz), 2 * (qx * qy - qz * qw), 2 * (qx * qz + qy * qw),
                2 * (qx * qy + qz * qw), 1 - 2 * (qx * qx + qz * qz), 2 * (qy * qz - qx * qw),
                2 * (qx * qz - qy * qw), 2 * (qy * qz + qx * qw), 1 - 2 * (qx * qx + qy * qy),
            ))
        }
    }
}
