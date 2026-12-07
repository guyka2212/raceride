package com.raceride.shared.analysis.corners

import com.raceride.shared.analysis.SessionTimeline
import com.raceride.shared.analysis.timing.LocalFrame
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/** Speeds and forces through one corner (m/s and g). */
data class CornerStats(
    val startIdx: Int,
    val apexIdx: Int,
    val endIdx: Int,
    val entryMps: Double,
    val minMps: Double,
    val exitMps: Double,
    /** NaN when the session has no accelerometer data. */
    val maxLatG: Double,
)

/**
 * A corner: a stretch where the driving line turns by at least [CornerDetector.MIN_ANGLE_DEG].
 * [angleDeg] > 0 is a left turn. [startM]/[endM] are distances from the start of the analysed range.
 */
data class Corner(
    val n: Int,
    val left: Boolean,
    val angleDeg: Double,
    val minRadiusM: Double,
    val startM: Double,
    val endM: Double,
    val apexLat: Double,
    val apexLon: Double,
    val stats: CornerStats,
)

/**
 * Finds corners from heading change along the GPS line. The line is resampled every [STEP_M] metres,
 * its heading smoothed over [smoothM] (longer for slow GPS, whose straight segments between fixes would
 * otherwise look like a series of kinks), and corners are the stretches with a tight enough curve.
 */
object CornerDetector {
    const val STEP_M = 2.0
    const val MIN_ANGLE_DEG = 25.0
    /** Curvature (1/m) that starts a corner: radius under 70 m. */
    const val ON_CURVATURE = 1 / 70.0
    /** Curvature where a corner's entry and exit end: radius over 180 m. */
    const val OFF_CURVATURE = 1 / 180.0
    /** Same-direction corners closer than this are one corner (a double-apex bend). */
    const val MERGE_GAP_M = 15.0

    fun detect(tl: SessionTimeline, from: Int = 0, to: Int = tl.size, smoothM: Double = 12.0): List<Corner> {
        val path = Path.of(tl, from, to) ?: return emptyList()
        val heading = path.smoothedHeading(maxOf(smoothM, STEP_M * 3))
        val k = DoubleArray(heading.size) { i ->
            if (i == 0 || i == heading.size - 1) 0.0 else (heading[i + 1] - heading[i - 1]) / (2 * STEP_M)
        }

        // Stretches above ON, grown outwards while above OFF and the same sign.
        val raw = ArrayList<IntRange>()
        var i = 0
        while (i < k.size) {
            if (abs(k[i]) < ON_CURVATURE) { i++; continue }
            val sign = k[i] > 0
            var a = i; var b = i
            while (b + 1 < k.size && abs(k[b + 1]) >= OFF_CURVATURE && (k[b + 1] > 0) == sign) b++
            while (a - 1 >= 0 && abs(k[a - 1]) >= OFF_CURVATURE && (k[a - 1] > 0) == sign) a--
            raw += a..b
            i = b + 1
        }
        // Merge same-direction neighbours separated by a short gap.
        val merged = ArrayList<IntRange>()
        for (r in raw) {
            val last = merged.lastOrNull()
            if (last != null && (k[last.first] > 0) == (k[r.first] > 0) && (r.first - last.last) * STEP_M <= MERGE_GAP_M) {
                merged[merged.size - 1] = last.first..r.last
            } else merged += r
        }

        val out = ArrayList<Corner>()
        for (r in merged) {
            val angle = (heading[r.last] - heading[r.first]) * 180 / PI
            if (abs(angle) < MIN_ANGLE_DEG) continue
            val startIdx = path.idx[r.first]; val endIdx = path.idx[r.last]
            val stats = statsFor(tl, startIdx, endIdx) ?: continue
            val maxK = r.maxOf { abs(k[it]) }
            out += Corner(
                n = out.size + 1, left = angle > 0, angleDeg = angle, minRadiusM = if (maxK > 0) 1 / maxK else Double.POSITIVE_INFINITY,
                startM = r.first * STEP_M, endM = r.last * STEP_M,
                apexLat = tl.lat[stats.apexIdx], apexLon = tl.lon[stats.apexIdx], stats = stats,
            )
        }
        return out
    }

    /** Entry / minimum / exit speed and peak lateral g between two timeline indices. */
    fun statsFor(tl: SessionTimeline, startIdx: Int, endIdx: Int): CornerStats? {
        if (endIdx <= startIdx) return null
        var apex = -1; var minV = Double.MAX_VALUE; var maxLat = Double.NaN
        for (j in startIdx..endIdx) {
            val v = tl.speedMps[j].toDouble()
            if (!v.isNaN() && v < minV) { minV = v; apex = j }
            val g = abs(tl.gLat[j].toDouble())
            if (!g.isNaN() && (maxLat.isNaN() || g > maxLat)) maxLat = g
        }
        if (apex < 0) return null
        return CornerStats(startIdx, apex, endIdx, tl.speedMps[startIdx].toDouble(), minV, tl.speedMps[endIdx].toDouble(), maxLat)
    }

    /** The driving line resampled every [STEP_M] metres, with the timeline index of each point. */
    private class Path(val x: DoubleArray, val y: DoubleArray, val idx: IntArray) {
        val size get() = x.size

        fun smoothedHeading(windowM: Double): DoubleArray {
            val raw = DoubleArray(size)
            var prev = 0.0
            for (i in 0 until size) {
                val j = if (i == size - 1) i - 1 else i
                var h = atan2(y[j + 1] - y[j], x[j + 1] - x[j])
                if (i > 0) { while (h - prev > PI) h -= 2 * PI; while (h - prev < -PI) h += 2 * PI } // unwrap
                raw[i] = h; prev = h
            }
            val half = (windowM / 2 / STEP_M).toInt().coerceAtLeast(1)
            val prefix = DoubleArray(size + 1)
            for (i in 0 until size) prefix[i + 1] = prefix[i] + raw[i]
            return DoubleArray(size) { i ->
                val a = (i - half).coerceAtLeast(0); val b = (i + half).coerceAtMost(size - 1)
                (prefix[b + 1] - prefix[a]) / (b - a + 1)
            }
        }

        companion object {
            fun of(tl: SessionTimeline, from: Int, to: Int): Path? {
                val first = (from until to).firstOrNull { !tl.lat[it].isNaN() && !tl.lon[it].isNaN() } ?: return null
                val f = LocalFrame(tl.lat[first], tl.lon[first])
                val xs = ArrayList<Double>(); val ys = ArrayList<Double>(); val ids = ArrayList<Int>()
                var px = f.x(tl.lon[first]); var py = f.y(tl.lat[first])
                xs += px; ys += py; ids += first
                var carry = 0.0 // distance since the last emitted point
                for (i in first + 1 until to) {
                    if (tl.lat[i].isNaN() || tl.lon[i].isNaN()) continue
                    val cx = f.x(tl.lon[i]); val cy = f.y(tl.lat[i])
                    val d = hypot(cx - px, cy - py)
                    if (d > 60) { px = cx; py = cy; continue } // GPS gap: do not invent a line across it
                    var along = STEP_M - carry
                    while (along <= d) {
                        val f2 = along / d
                        xs += px + (cx - px) * f2; ys += py + (cy - py) * f2; ids += i
                        along += STEP_M
                    }
                    carry = d - (along - STEP_M)
                    px = cx; py = cy
                }
                if (xs.size < 10) return null
                return Path(xs.toDoubleArray(), ys.toDoubleArray(), ids.toIntArray())
            }
        }
    }
}
