package com.raceride.shared.sim

import com.raceride.shared.analysis.Resample
import com.raceride.shared.format.AppInfo
import com.raceride.shared.format.DeviceInfo
import com.raceride.shared.format.EventCode
import com.raceride.shared.format.RrdfWriter
import com.raceride.shared.format.SessionMetadata
import com.raceride.shared.format.StandardChannels
import com.raceride.shared.format.TrackRef
import com.raceride.shared.format.WriterOptions
import com.raceride.shared.io.RandomAccessSink
import com.raceride.shared.math.Mat3
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.random.Random
import kotlin.time.ExperimentalTime
import kotlin.time.Instant

/** One point of a GPX track. [timeNs] is Unix time in ns, null when the file has no times. */
data class GpxPoint(val lat: Double, val lon: Double, val eleM: Double = Double.NaN, val timeNs: Long? = null)

data class GpxTrack(val name: String?, val points: List<GpxPoint>)

/** Minimal GPX 1.0/1.1 reader: track points (or route points when there is no track), elevation and time. */
object GpxReader {
    private val point = Regex("""<(trkpt|rtept)\b([^>]*?)(/>|>(.*?)</\1>)""", RegexOption.DOT_MATCHES_ALL)
    private val attr = Regex("""\b(lat|lon)\s*=\s*["']([^"']+)["']""")
    private val ele = Regex("""<ele>\s*([^<\s]+)\s*</ele>""")
    private val time = Regex("""<time>\s*([^<\s]+)\s*</time>""")
    private val name = Regex("""<name>\s*(.*?)\s*</name>""", RegexOption.DOT_MATCHES_ALL)

    @OptIn(ExperimentalTime::class)
    fun parse(text: String): GpxTrack {
        val all = point.findAll(text).toList()
        val use = all.filter { it.groupValues[1] == "trkpt" }.ifEmpty { all }
        val pts = use.mapNotNull { m ->
            val a = attr.findAll(m.groupValues[2]).associate { it.groupValues[1] to it.groupValues[2].toDoubleOrNull() }
            val lat = a["lat"] ?: return@mapNotNull null
            val lon = a["lon"] ?: return@mapNotNull null
            val body = m.groupValues[4]
            val t = time.find(body)?.groupValues?.get(1)?.let { s ->
                runCatching { Instant.parse(s).let { it.epochSeconds * 1_000_000_000L + it.nanosecondsOfSecond } }.getOrNull()
            }
            GpxPoint(lat, lon, ele.find(body)?.groupValues?.get(1)?.toDoubleOrNull() ?: Double.NaN, t)
        }
        val trackName = name.findAll(text).map { it.groupValues[1] }.firstOrNull { it.isNotBlank() && !it.startsWith("<") }
        return GpxTrack(trackName?.let(::unescape), pts)
    }

    private fun unescape(s: String) = s.replace("&lt;", "<").replace("&gt;", ">").replace("&quot;", "\"")
        .replace("&apos;", "'").replace("&amp;", "&")
}

/**
 * Turns a GPX track into a .rrdf the ride simulator can replay through the recording pipeline:
 * the GPS fixes at the file's own times, plus 100 Hz accelerometer, gyroscope and rotation vector
 * worked out from the smoothed path (phone lying flat, top pointing forward). A 3 s still segment
 * before the start feeds the real calibration step.
 *
 * The IMU data is derived from GPS, so it has no bumps, no lean and only GPS-smooth g-forces.
 * Points without times are assumed to be driven at [assumedSpeedMps].
 */
object GpxReplay {
    private const val G = 9.80665
    private const val EARTH_R = 6_371_008.8
    private const val RATE_HZ = 100
    private const val STEP_NS = 1_000_000_000L / RATE_HZ
    private const val CALIB_NS = 3_000_000_000L

    data class Result(val durationNs: Long, val gpsFixes: Int, val distanceM: Double)

    @OptIn(ExperimentalTime::class)
    fun generate(
        track: GpxTrack, sink: RandomAccessSink, type: String,
        assumedSpeedMps: Double = 14.0, options: WriterOptions = WriterOptions(),
    ): Result {
        val raw = track.points
        require(raw.size >= 2) { "The GPX file has fewer than 2 track points." }
        val lat0 = raw[0].lat; val lon0 = raw[0].lon
        val kx = EARTH_R * cos(lat0 * PI / 180) * PI / 180
        val ky = EARTH_R * PI / 180
        // Times relative to the first point; missing or non-increasing times are replaced.
        val hasTimes = raw.all { it.timeNs != null }
        val tRel = LongArray(raw.size)
        var dist = 0.0
        for (i in 1 until raw.size) {
            val d = hypot((raw[i].lon - raw[i - 1].lon) * kx, (raw[i].lat - raw[i - 1].lat) * ky)
            dist += d
            val byTime = if (hasTimes) raw[i].timeNs!! - raw[0].timeNs!! else Long.MIN_VALUE
            tRel[i] = if (byTime > tRel[i - 1]) byTime else tRel[i - 1] + maxOf(100_000_000L, (d / assumedSpeedMps * 1e9).toLong())
        }
        val endNs = tRel.last()
        val n = (endNs / STEP_NS + 1).toInt()

        // Position on a 100 Hz grid, smoothed twice over ±0.5 s so that derivatives are calm.
        fun grid(v: (GpxPoint) -> Double): DoubleArray {
            val out = DoubleArray(n)
            var j = 0
            for (i in 0 until n) {
                val t = i * STEP_NS
                while (j + 1 < raw.size - 1 && tRel[j + 1] <= t) j++
                val span = (tRel[j + 1] - tRel[j]).coerceAtLeast(1)
                val f = ((t - tRel[j]).toDouble() / span).coerceIn(0.0, 1.0)
                out[i] = v(raw[j]) + (v(raw[j + 1]) - v(raw[j])) * f
            }
            return out
        }
        fun smooth(a: DoubleArray) = Resample.boxFilter(Resample.boxFilter(a, RATE_HZ / 2), RATE_HZ / 2)
        fun deriv(a: DoubleArray) = DoubleArray(n) { i ->
            val lo = maxOf(0, i - 1); val hi = minOf(n - 1, i + 1)
            if (hi == lo) 0.0 else (a[hi] - a[lo]) / ((hi - lo) * STEP_NS / 1e9)
        }
        val x = smooth(grid { (it.lon - lon0) * kx })
        val y = smooth(grid { (it.lat - lat0) * ky })
        val hasEle = raw.any { !it.eleM.isNaN() }
        val z = if (hasEle) smooth(grid { if (it.eleM.isNaN()) 0.0 else it.eleM }) else DoubleArray(n)
        val vx = deriv(x); val vy = deriv(y); val vz = deriv(z)
        val ax = smooth(deriv(vx)); val ay = smooth(deriv(vy)); val az = smooth(deriv(vz))
        // Heading clockwise from north, held while (almost) standing still, unwrapped for the yaw rate.
        val heading = DoubleArray(n)
        var h = 0.0
        for (i in 0 until n) {
            if (hypot(vx[i], vy[i]) > 1.0) {
                var nh = atan2(vx[i], vy[i])
                while (nh - h > PI) nh -= 2 * PI
                while (nh - h < -PI) nh += 2 * PI
                h = nh
            }
            heading[i] = h
        }
        val yawRate = smooth(deriv(heading))
        val firstHeading = heading.firstOrNull { it != 0.0 } ?: 0.0

        val ids = object { val gps = 1; val accel = 2; val gyro = 3; val rotvec = 4; val events = 5 }
        val startTime = raw[0].timeNs?.takeIf { hasTimes }?.let { ns ->
            Instant.fromEpochSeconds(ns / 1_000_000_000L, ns % 1_000_000_000L).toString()
        } ?: "2026-01-01T10:00:00Z"
        val meta = SessionMetadata(
            sessionId = sessionId(raw),
            type = type, startTime = startTime, timeZone = "UTC",
            device = DeviceInfo("RaceRide", "GPX replay", null),
            app = AppInfo("RaceRide", "0.1.0", 1),
            track = TrackRef(track.name),
            channels = listOf(
                StandardChannels.gpsFix(ids.gps, gpsRate(tRel), source = "GPX"),
                StandardChannels.accel(ids.accel, RATE_HZ.toDouble(), "GPX-derived"),
                StandardChannels.gyro(ids.gyro, RATE_HZ.toDouble(), "GPX-derived"),
                StandardChannels.rotationVector(ids.rotvec, RATE_HZ / 2.0, "GPX-derived"),
                StandardChannels.events(ids.events),
            ),
        )
        val w = RrdfWriter.create(sink, meta, simulated = true, options = options)
        val rnd = Random(raw.size)
        fun noise(sd: Double) = (rnd.nextDouble() - 0.5) * 2 * sd

        fun fix(t: Long, p: GpxPoint, speed: Double, bearingRad: Double) {
            val ele = if (p.eleM.isNaN()) Double.NaN else p.eleM
            var b = bearingRad * 180 / PI
            while (b < 0) b += 360.0
            w.append(ids.gps, t, doubleArrayOf(p.lat, p.lon, ele, ele, 3.0, 5.0, speed, 0.5, b, 5.0))
        }
        fun imu(t: Long, fx: Double, fy: Double, fz: Double, yaw: Double, headingRad: Double, k: Int) {
            w.append(ids.accel, t, fx + noise(0.05), fy + noise(0.05), fz + noise(0.05))
            w.append(ids.gyro, t, noise(0.003), noise(0.003), -yaw + noise(0.003))
            if (k % 2 == 0) {
                val q = Mat3.rotZ(-headingRad).toQuaternion()
                w.append(ids.rotvec, t, doubleArrayOf(q[0], q[1], q[2], q[3], 0.05))
            }
        }

        // Calibration: phone still, on the first point.
        w.event(ids.events, -CALIB_NS, EventCode.CALIB_START)
        var k = 0
        var t = -CALIB_NS
        while (t < 0) {
            imu(t, 0.0, 0.0, G, 0.0, firstHeading, k++)
            if ((t + CALIB_NS) % 1_000_000_000L == 0L) fix(t, raw[0], 0.0, firstHeading)
            w.flushIfDue(t)
            t += STEP_NS
        }
        w.event(ids.events, 0, EventCode.CALIB_END)

        var next = 0
        for (i in 0 until n) {
            val ti = i * STEP_NS
            val hd = heading[i]
            // Specific force in the world frame, then onto the phone's axes (x right, y forward, z up).
            val fE = ax[i]; val fN = ay[i]; val fU = az[i] + G
            val fRight = fE * cos(hd) - fN * sin(hd)
            val fFwd = fE * sin(hd) + fN * cos(hd)
            imu(ti, fRight, fFwd, fU, yawRate[i], hd, k++)
            while (next < raw.size && tRel[next] <= ti) {
                val gi = (tRel[next] / STEP_NS).toInt().coerceIn(0, n - 1)
                fix(tRel[next], raw[next], hypot(vx[gi], vy[gi]), heading[gi])
                next++
            }
            w.flushIfDue(ti)
        }
        while (next < raw.size) { // points after the last grid step (end not on the 10 ms grid)
            fix(tRel[next], raw[next], hypot(vx[n - 1], vy[n - 1]), heading[n - 1])
            next++
        }
        w.finish()
        return Result(endNs, raw.size, dist)
    }

    private fun gpsRate(t: LongArray): Double {
        val d = (1 until t.size).map { t[it] - t[it - 1] }.filter { it > 0 }.sorted()
        return if (d.isEmpty()) 1.0 else 1e9 / d[d.size / 2]
    }

    /** Deterministic UUID-shaped id from the points, so importing the same file twice gives the same id. */
    private fun sessionId(p: List<GpxPoint>): String {
        var h1 = 1125899906842597L; var h2 = 31L
        for (q in p) {
            val a = (q.lat * 1e7).toLong(); val b = (q.lon * 1e7).toLong()
            h1 = 31 * h1 + a; h2 = 37 * h2 + b + (q.timeNs ?: 0)
        }
        fun hex(v: Long, n: Int) = v.toULong().toString(16).padStart(16, '0').takeLast(n)
        return "${hex(h1, 8)}-${hex(h1 shr 32, 4)}-4${hex(h2, 3)}-a${hex(h2 shr 16, 3)}-${hex(h1 xor h2, 12)}"
    }
}
