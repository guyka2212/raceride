package com.raceride.shared.analysis.timing

import com.raceride.shared.analysis.SessionTimeline
import com.raceride.shared.analysis.corners.Corner
import com.raceride.shared.analysis.corners.CornerDetector
import com.raceride.shared.analysis.corners.CornerStats
import com.raceride.shared.format.LapSummary

/** One lap with what the lap table shows. Speeds in m/s. */
data class LapStats(
    val lap: LapSummary,
    val startIdx: Int,
    val endIdx: Int,
    val distanceM: Double,
    val topSpeedMps: Double,
    /** Slowest corner apex of the lap (lowest minimum speed over the numbered corners), or the lap's minimum speed without corners. */
    val minCornerMps: Double,
    /** Per corner of the reference lap, in order; null if that corner could not be found in this lap. */
    val corners: List<CornerStats?>,
)

/** Speed and time against distance into the lap, for overlaying two laps. */
class LapTrace(val lapN: Int, val distM: FloatArray, val speedMps: FloatArray, val timeNs: LongArray) {
    val lengthM: Float get() = distM.lastOrNull() ?: 0f

    /** Time into the lap at a distance (interpolated), or null past the end. */
    fun timeAt(d: Float): Long? {
        if (distM.isEmpty() || d > distM.last()) return null
        var lo = 0; var hi = distM.size - 1
        while (hi - lo > 1) { val mid = (lo + hi) / 2; if (distM[mid] <= d) lo = mid else hi = mid }
        val span = distM[hi] - distM[lo]
        val f = if (span > 0) ((d - distM[lo]) / span).coerceIn(0f, 1f) else 0f
        return timeNs[lo] + ((timeNs[hi] - timeNs[lo]) * f).toLong()
    }
}

object LapAnalysis {
    fun stats(tl: SessionTimeline, laps: List<LapSummary>, refCorners: List<Corner>, refLap: LapStats?): List<LapStats> = laps.map { lap ->
        val a = tl.indexAt(lap.startNs); val b = tl.indexAt(lap.startNs + lap.lapNs)
        val dist = tl.distanceM[b] - tl.distanceM[a]
        var top = 0.0; var min = Double.MAX_VALUE
        for (i in a..b) { val v = tl.speedMps[i].toDouble(); if (!v.isNaN()) { top = maxOf(top, v); min = minOf(min, v) } }
        val corners = if (refLap == null) emptyList() else cornersInLap(tl, a, dist, refCorners, refLap)
        val minCorner = corners.filterNotNull().minOfOrNull { it.minMps } ?: min.takeIf { it < Double.MAX_VALUE } ?: Double.NaN
        LapStats(lap, a, b, dist, top, minCorner, corners)
    }

    /**
     * Finds the reference lap's corners in another lap by distance into the lap, scaled by the two lap
     * lengths (a different line changes the distance a little), with a margin on both sides.
     */
    private fun cornersInLap(tl: SessionTimeline, startIdx: Int, lapDist: Double, ref: List<Corner>, refLap: LapStats): List<CornerStats?> {
        val scale = if (refLap.distanceM > 0) lapDist / refLap.distanceM else 1.0
        val d0 = tl.distanceM[startIdx]
        // The reference corners' positions are path distances from the reference lap start; convert to lap distance.
        val refD0 = tl.distanceM[refLap.startIdx]
        return ref.map { c ->
            val cs = tl.distanceM[c.stats.startIdx] - refD0
            val ce = tl.distanceM[c.stats.endIdx] - refD0
            val from = indexAtDistance(tl, startIdx, d0 + cs * scale - MARGIN_M)
            val to = indexAtDistance(tl, startIdx, d0 + ce * scale + MARGIN_M)
            if (from == null || to == null) null else CornerDetector.statsFor(tl, from, to)
        }
    }

    private fun indexAtDistance(tl: SessionTimeline, fromIdx: Int, d: Double): Int? {
        var i = fromIdx
        while (i < tl.size && tl.distanceM[i] < d) i++
        return if (i < tl.size) i else null
    }

    /** Speed/time against lap distance, at the timeline rate divided by [stride]. */
    fun trace(tl: SessionTimeline, s: LapStats, stride: Int = 5): LapTrace {
        val ids = (s.startIdx..s.endIdx step stride).toMutableList()
        if (ids.last() != s.endIdx) ids += s.endIdx
        val d0 = tl.distanceM[s.startIdx]
        val t0 = s.lap.startNs
        return LapTrace(
            s.lap.n,
            FloatArray(ids.size) { (tl.distanceM[ids[it]] - d0).toFloat() },
            FloatArray(ids.size) { tl.speedMps[ids[it]] },
            LongArray(ids.size) { (tl.timeNs(ids[it]) - t0).coerceIn(0, s.lap.lapNs) },
        )
    }

    /** Running gap of lap [b] to lap [a] along the distance (positive = [b] is behind), sampled on a's points. */
    fun delta(a: LapTrace, b: LapTrace): FloatArray = FloatArray(a.distM.size) { i ->
        b.timeAt(a.distM[i])?.let { ((it - a.timeNs[i]) / 1e9).toFloat() } ?: Float.NaN
    }

    private const val MARGIN_M = 10.0
}
