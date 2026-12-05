package com.raceride.shared.sim

import com.raceride.shared.format.AppInfo
import com.raceride.shared.format.Calibration
import com.raceride.shared.format.ComputedBy
import com.raceride.shared.format.DeviceInfo
import com.raceride.shared.format.EventCode
import com.raceride.shared.format.LapSummary
import com.raceride.shared.format.LatLon
import com.raceride.shared.format.RrdfJson
import com.raceride.shared.format.RrdfWriter
import com.raceride.shared.format.SessionMetadata
import com.raceride.shared.format.SessionSummary
import com.raceride.shared.format.SessionType
import com.raceride.shared.format.StandardChannels
import com.raceride.shared.format.Timing
import com.raceride.shared.format.TimingLine
import com.raceride.shared.format.TrackRef
import com.raceride.shared.format.VehicleRef
import com.raceride.shared.format.WriterOptions
import com.raceride.shared.io.RandomAccessSink
import com.raceride.shared.math.Mat3
import com.raceride.shared.math.Vec3
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.pow
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.math.tan
import kotlin.random.Random

data class SimConfig(
    val type: String,
    val durationS: Double,
    val seed: Int = 1,
    val sessionId: String,
    val startTime: String = "2026-12-05T10:00:00.000+01:00",
    val timeZone: String = "Europe/Rome",
    val originLat: Double,
    val originLon: Double,
    val baseAltM: Double,
    val trackName: String,
    val vehicleName: String,
    val gpsRateHz: Int = 10,
    val imuRateHz: Int = 100,
    /** Seconds (relative to t0) during which GPS has no fix. */
    val gpsDropout: ClosedFloatingPointRange<Double>? = null,
)

data class SimJump(val takeoffNs: Long, val airNs: Long, val landingG: Double, val heightM: Double)

data class SimResult(val summary: SessionSummary, val laps: List<LapSummary>, val jumps: List<SimJump>)

/**
 * Generates realistic, deterministic sensor data for a kart or dirt-bike session and writes it
 * through the real [RrdfWriter]. Used for tests, /testdata and desktop UI work. Not physics-exact.
 */
object SessionSimulator {
    private const val G = 9.80665
    private const val EARTH_R = 6_371_008.8
    private const val T0_ELAPSED = 5_000_000_000_000L
    private const val CALIB_NS = 3_000_000_000L

    fun karting(durationS: Double = 180.0, seed: Int = 7) = SimConfig(
        type = SessionType.KARTING, durationS = durationS, seed = seed,
        sessionId = "00000000-0000-4000-8000-00000000000${seed % 10}",
        originLat = 45.0705, originLon = 7.6050, baseAltM = 240.0,
        trackName = "Sim Kart Circuit", vehicleName = "Sim 125cc",
    )

    fun dirtbike(durationS: Double = 180.0, seed: Int = 11) = SimConfig(
        type = SessionType.DIRTBIKE, durationS = durationS, seed = seed,
        sessionId = "00000000-0000-4000-9000-0000000000${(seed % 100).toString().padStart(2, '0')}",
        startTime = "2026-12-05T13:30:00.000+01:00",
        originLat = 45.1102, originLon = 7.7021, baseAltM = 410.0,
        trackName = "Sim MX Park", vehicleName = "Sim 250F",
        gpsDropout = (durationS * 0.55)..(durationS * 0.55 + 3.0),
    )

    fun generate(sink: RandomAccessSink, cfg: SimConfig, options: WriterOptions = WriterOptions()): SimResult {
        val kart = cfg.type == SessionType.KARTING
        val track = if (kart) {
            SimTrack.generate(85.0, cfg.seed, harmonics = 4, roughness = 0.5, elevation = { 2.0 * sin(2 * PI * it) })
        } else {
            SimTrack.generate(220.0, cfg.seed, harmonics = 4, roughness = 0.55,
                elevation = { 6.0 * sin(4 * PI * it) + 3.0 * sin(10 * PI * it + 1.0) })
        }
        val jumpS = if (kart) emptyList() else listOf(0.15, 0.42, 0.70).map { it * track.length }
        val jumpIdx = jumpS.map { (it / track.step).toInt() }
        val vTop = if (kart) 26.0 else 22.0
        val aLat = if (kart) 1.9 * G else 0.9 * G
        val aAcc = if (kart) 0.55 * G else 0.6 * G
        val aBrake = if (kart) 1.3 * G else 0.8 * G
        val profile = speedProfile(track, vTop, aLat, aAcc, aBrake) { i ->
            if (jumpIdx.any { j -> val d = (j - i + track.n) % track.n; d in 0..40 }) 14.0 else Double.MAX_VALUE
        }

        // Phone in portrait, screen facing the rider, tilted back 12 degrees.
        val base = Mat3(doubleArrayOf(0.0, 0.0, -1.0, -1.0, 0.0, 0.0, 0.0, 1.0, 0.0))
        val rPv = Mat3.rotY(-12.0 * PI / 180) * base // phone -> vehicle
        val rVp = rPv.transpose()

        val ids = Ids()
        val channels = listOf(
            StandardChannels.gpsFix(ids.gps, cfg.gpsRateHz.toDouble()),
            StandardChannels.gnssStatus(ids.gnss),
            StandardChannels.accel(ids.accel, cfg.imuRateHz.toDouble(), "SimIMU"),
            StandardChannels.accelLinear(ids.linear, cfg.imuRateHz.toDouble(), "SimIMU"),
            StandardChannels.gyro(ids.gyro, cfg.imuRateHz.toDouble(), "SimIMU"),
            StandardChannels.rotationVector(ids.rotvec, cfg.imuRateHz / 2.0, "SimFusion"),
            StandardChannels.mag(ids.mag, cfg.imuRateHz / 4.0, "SimMag"),
            StandardChannels.pressure(ids.pressure, cfg.imuRateHz / 10.0, "SimBaro"),
            StandardChannels.vehicleAccel(ids.vehAccel, cfg.imuRateHz.toDouble()),
            StandardChannels.vehicleAttitude(ids.vehAtt, cfg.imuRateHz / 2.0),
            StandardChannels.battery(ids.battery),
            StandardChannels.events(ids.events),
        )

        val start = track.at(0.0)
        val nrm = Vec3(-sin(start.heading), cos(start.heading), 0.0)
        fun toLatLon(x: Double, y: Double) = LatLon(
            cfg.originLat + y / EARTH_R * 180 / PI,
            cfg.originLon + x / (EARTH_R * cos(cfg.originLat * PI / 180)) * 180 / PI,
        )
        val timing = if (kart) Timing(
            startFinish = TimingLine(toLatLon(start.x + nrm.x * 8, start.y + nrm.y * 8), toLatLon(start.x - nrm.x * 8, start.y - nrm.y * 8)),
        ) else Timing()

        val gravityPhone = rVp * Vec3(0.0, 0.0, G)
        val meta = SessionMetadata(
            sessionId = cfg.sessionId, type = cfg.type, startTime = cfg.startTime, timeZone = cfg.timeZone,
            t0ElapsedRealtimeNs = T0_ELAPSED,
            device = DeviceInfo("RaceRide", "Simulator", 35),
            app = AppInfo("RaceRide", "0.1.0", 1),
            track = TrackRef(cfg.trackName), vehicle = VehicleRef(cfg.vehicleName),
            calibration = Calibration(
                durationNs = CALIB_NS, gravityPhone = listOf(gravityPhone.x, gravityPhone.y, gravityPhone.z),
                stillnessStdDev = 0.01, phoneToVehicle = rPv.toList(), yawSource = "manual",
            ),
            channels = channels, timing = timing,
        )
        val w = RrdfWriter.create(sink, meta, simulated = true, options = options)

        val rnd = Random(cfg.seed + 1000)
        fun gauss(sd: Double): Double {
            val u1 = rnd.nextDouble().coerceAtLeast(1e-12); val u2 = rnd.nextDouble()
            return sqrt(-2 * ln(u1)) * cos(2 * PI * u2) * sd
        }
        val accBias = Vec3(gauss(0.05), gauss(0.05), gauss(0.05))
        val gyroBias = Vec3(gauss(0.002), gauss(0.002), gauss(0.002))
        fun noisy(v: Vec3, sd: Double, bias: Vec3 = Vec3.ZERO) = Vec3(v.x + gauss(sd) + bias.x, v.y + gauss(sd) + bias.y, v.z + gauss(sd) + bias.z)

        val dt = 1.0 / cfg.imuRateHz
        val dtNs = 1_000_000_000L / cfg.imuRateHz
        val gpsEvery = cfg.imuRateHz / cfg.gpsRateHz
        val totalSteps = ((cfg.durationS) * cfg.imuRateHz).toLong()
        val calibSteps = CALIB_NS / dtNs

        var s = -40.0
        var v = 0.0
        var aLongF = 0.0
        var roll = 0.0
        var pitch = 0.0
        var lapFactor = 1.0
        var lastCrossNs: Long? = null
        val laps = ArrayList<LapSummary>()
        val jumps = ArrayList<SimJump>()
        var flightUntilNs = Long.MIN_VALUE
        var flightStartNs = 0L
        var flightVz = 0.0
        var landingUntilNs = Long.MIN_VALUE
        var landingG = 0.0
        var gpsErrX = 0.0
        var gpsErrY = 0.0
        var gpsLost = false

        var distance = 0.0; var maxSpeed = 0.0; var speedSum = 0.0; var movingSteps = 0
        var maxAccel = 0.0; var maxBrake = 0.0; var maxLat = 0.0
        var elevGain = 0.0; var elevLoss = 0.0; var lastZ = Double.NaN

        w.event(ids.events, -CALIB_NS, EventCode.CALIB_START)
        for (step in -calibSteps..totalSteps) {
            val tNs = step * dtNs
            val t = tNs / 1e9
            val vPrev = v
            val sPrev = s
            if (tNs >= 0) {
                val i = (((s % track.length) + track.length) % track.length / track.step).toInt() % track.n
                val stopping = t > cfg.durationS - 12
                val target = if (stopping) 0.0 else profile[i] * lapFactor
                v = if (target > v) minOf(target, v + aAcc * (1 - v / (vTop * 1.05)).coerceAtLeast(0.15) * dt)
                else maxOf(target, v - (if (stopping) 3.0 else aBrake * 1.05) * dt)
                s += v * dt
            }
            if (step == 0L) w.event(ids.events, 0, EventCode.CALIB_END)
            val aLongRaw = (v - vPrev) / dt
            aLongF += (aLongRaw - aLongF) * 0.3

            // lap crossings (karting)
            if (kart && floor(s / track.length) > floor(sPrev / track.length)) {
                val k = floor(s / track.length) * track.length
                val tc = tNs - dtNs + ((k - sPrev) / (s - sPrev) * dtNs).toLong()
                lastCrossNs?.let { prev ->
                    val lap = LapSummary(laps.size + 1, prev, tc - prev)
                    laps += lap
                    w.event(ids.events, tc, EventCode.LAP, """{"lap":${lap.n},"lapNs":${lap.lapNs}}""")
                }
                lastCrossNs = tc
                lapFactor = 0.965 + 0.035 * rnd.nextDouble()
            }

            val p = track.at(s)
            val inFlight = tNs < flightUntilNs
            // jump take-off (dirt bike)
            if (!kart && !inFlight && v > 8) {
                for (js in jumpS) {
                    val a = ((sPrev - js) % track.length + track.length) % track.length
                    val b = ((s - js) % track.length + track.length) % track.length
                    if (a > b && s > sPrev) {
                        flightVz = v * tan(22.0 * PI / 180)
                        val air = 2 * flightVz / G
                        flightStartNs = tNs
                        flightUntilNs = tNs + (air * 1e9).toLong()
                        landingG = 2.2 + 0.12 * v + abs(gauss(0.3))
                        jumps += SimJump(tNs, (air * 1e9).toLong(), landingG, flightVz * flightVz / (2 * G))
                    }
                }
            }
            val flying = tNs < flightUntilNs
            if (!flying && flightUntilNs != Long.MIN_VALUE && tNs - flightUntilNs in 0 until dtNs) {
                landingUntilNs = tNs + 250_000_000L
                val j = jumps.last()
                w.event(ids.events, tNs, EventCode.JUMP,
                    """{"airNs":${j.airNs},"landingG":${round2(j.landingG)},"heightM":${round2(j.heightM)}}""")
            }
            val airT = if (flying) (tNs - flightStartNs) / 1e9 else 0.0
            val hAir = if (flying) maxOf(0.0, flightVz * airT - 0.5 * G * airT * airT) else 0.0

            val aLat = v * v * p.curvature
            val bumps = if (tNs < 0) 0.0 else gauss(if (kart) 0.5 + 0.03 * v else 1.0 + 0.12 * v)
            var aVert = v * v * p.zCurv + bumps
            if (!flying && tNs < landingUntilNs) {
                val f = 1 - (landingUntilNs - tNs) / 250_000_000.0
                val tri = if (f < 0.3) f / 0.3 else (1 - f) / 0.7
                aVert += (landingG - 1) * G * tri
            }
            val fLevel = if (flying) Vec3(gauss(0.2), gauss(0.2), gauss(0.3)) else Vec3(aLongF, aLat, G + aVert)

            // roll > 0 = right side down (lean right); a bike leans into the turn
            val rollTarget = if (flying) roll else if (kart) -0.02 * aLat / G else -atan2(aLat, G)
            val rollRate = (rollTarget - roll) * 4.0
            roll += rollRate * dt
            val pitchTarget = if (flying) pitch * 0.98 else -atan(p.slope)
            val pitchRate = (pitchTarget - pitch) * 5.0
            pitch += pitchRate * dt

            val rLb = Mat3.rotY(pitch) * Mat3.rotX(roll) // body -> level
            val rBl = rLb.transpose()
            val fBody = rBl * fLevel
            val gBody = rBl * Vec3(0.0, 0.0, G)
            val wBody = rBl * Vec3(0.0, 0.0, if (flying) 0.0 else v * p.curvature) + Vec3(rollRate, pitchRate, 0.0)

            val accPhone = noisy(rVp * fBody, 0.06, accBias)
            val linPhone = noisy(rVp * (fBody - gBody), 0.06)
            val gyrPhone = noisy(rVp * wBody, 0.004, gyroBias)
            w.append(ids.accel, tNs, accPhone.x, accPhone.y, accPhone.z)
            w.append(ids.linear, tNs, linPhone.x, linPhone.y, linPhone.z)
            w.append(ids.gyro, tNs, gyrPhone.x, gyrPhone.y, gyrPhone.z)
            w.append(ids.vehAccel, tNs, fLevel.x, fLevel.y, fLevel.z - G)

            val rWp = Mat3.rotZ(p.heading) * rLb * rPv // phone -> world (ENU)
            if (step % 2 == 0L) {
                val q = rWp.toQuaternion()
                w.append(ids.rotvec, tNs, doubleArrayOf(q[0], q[1], q[2], q[3], 0.05))
                w.append(ids.vehAtt, tNs, doubleArrayOf(roll, pitch))
            }
            if (step % 4 == 0L) {
                val m = noisy(rWp.transpose() * Vec3(0.0, 22.0, -40.0), 0.4)
                w.append(ids.mag, tNs, m.x, m.y, m.z)
            }
            val alt = cfg.baseAltM + p.z + hAir
            if (step % 10 == 0L) {
                val hPa = 1013.25 * (1 - 2.25577e-5 * alt).pow(5.25588) + gauss(0.02)
                w.append(ids.pressure, tNs, hPa)
            }
            if (step % gpsEvery == 0L) {
                val lost = cfg.gpsDropout?.contains(t) == true
                if (lost != gpsLost) { w.event(ids.events, tNs, if (lost) EventCode.GPS_LOST else EventCode.GPS_REGAINED); gpsLost = lost }
                if (!lost) {
                    gpsErrX = gpsErrX * 0.98 + gauss(0.08); gpsErrY = gpsErrY * 0.98 + gauss(0.08)
                    val ll = toLatLon(p.x + gpsErrX + gauss(0.25), p.y + gpsErrY + gauss(0.25))
                    val bearing = ((90 - p.heading * 180 / PI) % 360 + 360) % 360
                    val altE = alt + gauss(1.5)
                    w.append(ids.gps, tNs, doubleArrayOf(
                        ll.lat, ll.lon, altE, altE - 48.0, 1.8 + abs(gauss(0.3)), 3.0 + abs(gauss(0.5)),
                        maxOf(0.0, v + gauss(0.08)), 0.3, if (v < 0.5) Double.NaN else bearing, 2.0,
                    ))
                }
            }
            if (step % cfg.imuRateHz == 0L) {
                val sats = if (gpsLost) 0.0 else (14 + rnd.nextInt(5)).toDouble()
                w.append(ids.gnss, tNs, doubleArrayOf(sats, sats + 9, if (gpsLost) 0.0 else 35 + gauss(2.0)))
            }
            if (step % (cfg.imuRateHz * 10) == 0L) {
                w.append(ids.battery, tNs, doubleArrayOf(87.0 - maxOf(0.0, t) / 3600 * 12, 34.0 + maxOf(0.0, t) / 600))
            }

            if (tNs >= 0) {
                distance += v * dt
                maxSpeed = maxOf(maxSpeed, v)
                if (v > 1) { speedSum += v; movingSteps++ }
                maxAccel = maxOf(maxAccel, aLongF / G)
                maxBrake = maxOf(maxBrake, -aLongF / G)
                maxLat = maxOf(maxLat, abs(aLat) / G)
                if (!lastZ.isNaN()) { val dz = p.z - lastZ; if (dz > 0) elevGain += dz else elevLoss -= dz }
                lastZ = p.z
            }
            w.flushIfDue(tNs)
        }

        val durNs = totalSteps * dtNs
        val summary = SessionSummary(
            durationNs = durNs, distanceM = distance, maxSpeedMps = maxSpeed,
            avgSpeedMps = if (movingSteps > 0) speedSum / movingSteps else 0.0,
            maxAccelG = maxAccel, maxBrakeG = maxBrake, maxLatG = maxLat,
            elevGainM = elevGain, elevLossM = elevLoss,
            lapCount = if (kart) laps.size else null,
            bestLapNs = laps.minOfOrNull { it.lapNs },
            laps = laps,
            jumpCount = if (kart) null else jumps.size,
            maxAirNs = jumps.maxOfOrNull { it.airNs },
            computedBy = ComputedBy("RaceRide Simulator 0.1.0", 1),
        )
        w.finish(buildJsonObject {
            put("durationNs", durNs)
            put("summary", RrdfJson.encodeToJsonElement(summary))
        })
        return SimResult(summary, laps, jumps)
    }

    private fun round2(d: Double) = kotlin.math.round(d * 100) / 100

    private class Ids {
        val gps = 1; val gnss = 2; val accel = 3; val linear = 4; val gyro = 5; val rotvec = 6
        val mag = 7; val pressure = 8; val vehAccel = 9; val vehAtt = 10; val battery = 11; val events = 12
    }
}
