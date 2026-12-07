package com.raceride.shared.analysis.timing

import com.raceride.shared.analysis.Geo
import com.raceride.shared.format.LatLon
import com.raceride.shared.format.TimingLine
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin

/**
 * Flat x/y metres around a reference point (equirectangular). Accurate to well under 0.1 % over a few
 * kilometres, which is plenty for a race track.
 */
class LocalFrame(val lat0: Double, val lon0: Double) {
    private val kx = Geo.EARTH_RADIUS_M * cos(lat0 * PI / 180) * PI / 180
    private val ky = Geo.EARTH_RADIUS_M * PI / 180
    fun x(lon: Double) = (lon - lon0) * kx
    fun y(lat: Double) = (lat - lat0) * ky
    fun lon(x: Double) = lon0 + x / kx
    fun lat(y: Double) = lat0 + y / ky
}

/**
 * Timing lines (start/finish and sector splits). Convention (docs/RRDF_SPEC.md): seen in the driving
 * direction, point `a` is on the left and `b` on the right, so a forward crossing has
 * `cross(b - a, motion) > 0`. Crossings the other way are ignored.
 */
object TimingLines {
    const val DEFAULT_WIDTH_M = 24.0

    /** A line across the track at a point, perpendicular to the direction of travel (bearing: 0 = north, clockwise). */
    fun across(lat: Double, lon: Double, bearingDeg: Double, widthM: Double = DEFAULT_WIDTH_M): TimingLine {
        val f = LocalFrame(lat, lon)
        val h = (90 - bearingDeg) * PI / 180 // math angle of the travel direction (east = 0, counter-clockwise)
        val lx = -sin(h); val ly = cos(h)    // unit vector to the driver's left
        val half = widthM / 2
        return TimingLine(
            LatLon(f.lat(ly * half), f.lon(lx * half)),
            LatLon(f.lat(-ly * half), f.lon(-lx * half)),
        )
    }

    /** Bearing (0 = north, clockwise) of the move from point 1 to point 2. */
    fun bearingDeg(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double {
        val f = LocalFrame(lat1, lon1)
        val dx = f.x(lon2); val dy = f.y(lat2)
        return ((90 - atan2(dy, dx) * 180 / PI) % 360 + 360) % 360
    }

    fun center(line: TimingLine) = LatLon((line.a.lat + line.b.lat) / 2, (line.a.lon + line.b.lon) / 2)

    /** The same line, crossed the other way. */
    fun reversed(line: TimingLine) = TimingLine(line.b, line.a)
}

/** A timing line in local metres, ready for fast segment tests. */
internal class ProjectedLine(line: TimingLine, private val frame: LocalFrame) {
    private val ax = frame.x(line.a.lon); private val ay = frame.y(line.a.lat)
    private val bx = frame.x(line.b.lon); private val by = frame.y(line.b.lat)

    /**
     * Where the move p1→p2 crosses this line in the timing direction: the fraction (0..1) along the move,
     * or null if it does not cross (or crosses backwards).
     */
    fun crossing(lat1: Double, lon1: Double, lat2: Double, lon2: Double): Double? {
        val p1x = frame.x(lon1); val p1y = frame.y(lat1)
        val p2x = frame.x(lon2); val p2y = frame.y(lat2)
        val rx = p2x - p1x; val ry = p2y - p1y
        val sx = bx - ax; val sy = by - ay
        val denom = sx * ry - sy * rx // cross(s, r): > 0 when moving in the timing direction
        if (denom <= 1e-12) return null
        val qx = ax - p1x; val qy = ay - p1y
        val u = (qx * sy - qy * sx) / -denom // fraction along the move
        val v = (qx * ry - qy * rx) / -denom // fraction along the line
        return if (u in 0.0..1.0 && v in 0.0..1.0) u else null
    }
}
