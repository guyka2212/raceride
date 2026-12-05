package com.raceride.shared.analysis

import com.raceride.shared.format.RrdfFile
import com.raceride.shared.format.RrdfReader
import com.raceride.shared.format.StandardChannels
import com.raceride.shared.io.ByteArraySource
import com.raceride.shared.math.Mat3
import com.raceride.shared.math.Vec3
import com.raceride.shared.sim.SampleFiles
import kotlin.math.PI
import kotlin.math.abs
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class AnalysisTest {
    private val kart: RrdfFile by lazy { RrdfReader.read(ByteArraySource(SampleFiles.karting())) }
    private val dirt: RrdfFile by lazy { RrdfReader.read(ByteArraySource(SampleFiles.dirtbike())) }
    private fun trueMount(f: RrdfFile) = Mat3.fromList(f.metadata.calibration!!.phoneToVehicle)
    private fun deg(r: Double) = r * 180 / PI

    @Test fun quaternionRoundTrip() {
        val m = Mat3.rotZ(0.7) * Mat3.rotX(-0.3) * Mat3.rotY(1.1)
        val q = m.toQuaternion()
        val back = Mat3.fromQuaternion(q[0], q[1], q[2], q[3])
        for (i in 0 until 9) assertEquals(m.m[i], back.m[i], 1e-9)
    }

    @Test fun staticCalibrationFindsMountFromStillPhone() {
        val acc = kart.channel(StandardChannels.IMU_ACCEL)!!
        val cal = GravityCalibrator()
        for (i in 0 until acc.size) if (acc.timestamps[i] < 0) cal.add(acc.columns[0][i], acc.columns[1][i], acc.columns[2][i])
        assertTrue(cal.isValid(), "std ${cal.stdDev}")
        val m = MountMath.phoneToVehicle(cal.mean)
        val truth = trueMount(kart)
        // vertical axis
        val up = Vec3(m[2, 0], m[2, 1], m[2, 2]); val upT = Vec3(truth[2, 0], truth[2, 1], truth[2, 2])
        assertTrue((up dot upT) > 0.999, "up axis")
        // phone facing the rider: the forward guess is right
        assertTrue(deg(YawEstimator.angleBetween(truth, m)) < 2.0)
    }

    @Test fun handHeldPhoneIsRejected() {
        val cal = GravityCalibrator()
        for (i in 0 until 300) cal.add(0.3 * kotlin.math.sin(i * 0.3) * 4, 9.6, 1.0 * kotlin.math.cos(i * 0.2))
        assertTrue(!cal.isValid())
    }

    @Test fun yawEstimatorRecoversForwardDirectionFromDriving() {
        for (wrongDeg in listOf(-120.0, -35.0, 50.0, 170.0)) {
            val truth = trueMount(kart)
            val provisional = MountMath.rotateYaw(truth, wrongDeg * PI / 180)
            val est = YawEstimator(provisional)
            feedInTimeOrder(kart, est)
            assertTrue(est.isConfident, "confident ($wrongDeg): consistency ${est.consistency}")
            val err = deg(YawEstimator.angleBetween(truth, est.refined()))
            assertTrue(err < 5.0, "residual error $err deg for initial error $wrongDeg")
        }
    }

    private fun feedInTimeOrder(f: RrdfFile, est: YawEstimator) {
        val lin = f.channel(StandardChannels.IMU_ACCEL_LINEAR)!!
        val gyr = f.channel(StandardChannels.IMU_GYRO)!!
        val gps = f.channel(StandardChannels.GPS_FIX)!!
        val speed = gps.column("speed")!!
        var j = 0
        for (i in 0 until lin.size) {
            val t = lin.timestamps[i]
            while (j < gps.size && gps.timestamps[j] <= t) { est.onGpsSpeed(gps.timestamps[j], speed[j]); j++ }
            est.onLinearAccel(lin.columns[0][i], lin.columns[1][i], lin.columns[2][i])
            est.onGyro(gyr.columns[0][i], gyr.columns[1][i], gyr.columns[2][i])
        }
    }

    @Test fun leanAngleFromRotationVectorMatchesTruth() {
        val rv = dirt.channel(StandardChannels.IMU_ROTVEC)!!
        val att = dirt.channel(StandardChannels.VEH_ATTITUDE)!!
        assertEquals(rv.size, att.size)
        val mount = trueMount(dirt)
        var maxErr = 0.0; var minRoll = 0.0; var maxRoll = 0.0
        for (i in 0 until rv.size) {
            val a = AttitudeMath.fromRotationVector(rv.columns[0][i], rv.columns[1][i], rv.columns[2][i], rv.columns[3][i], mount)
            maxErr = maxOf(maxErr, abs(a.roll - att.columns[0][i]), abs(a.pitch - att.columns[1][i]))
            minRoll = minOf(minRoll, a.roll); maxRoll = maxOf(maxRoll, a.roll)
        }
        assertTrue(maxErr < 1e-3, "max error $maxErr rad")
        assertTrue(deg(maxRoll) > 20 && deg(minRoll) < -20, "leans both ways: ${deg(minRoll)}..${deg(maxRoll)}")
    }

    @Test fun statsFromFileMatchSimulatorTruth() {
        for (f in listOf(kart, dirt)) {
            val truth = f.metadata.summary!!
            val s = SessionStats.fromFile(f)
            fun close(name: String, a: Double, b: Double, tol: Double) = assertTrue(abs(a - b) <= tol * b, "$name: $a vs truth $b (${f.metadata.type})")
            close("distance", s.distanceM!!, truth.distanceM!!, 0.03)
            close("maxSpeed", s.maxSpeedMps!!, truth.maxSpeedMps!!, 0.03)
            close("avgSpeed", s.avgSpeedMps!!, truth.avgSpeedMps!!, 0.05)
            close("maxLat", s.maxLatG!!, truth.maxLatG!!, 0.25)
            close("maxBrake", s.maxBrakeG!!, truth.maxBrakeG!!, 0.35)
        }
        val s = SessionStats.fromFile(dirt)
        assertTrue(abs(s.elevGainM!! - dirt.metadata.summary!!.elevGainM!!) < 0.35 * dirt.metadata.summary!!.elevGainM!!, "elev ${s.elevGainM} vs ${dirt.metadata.summary!!.elevGainM}")
    }
}
