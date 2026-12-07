package com.raceride.shared.analysis.timing

import com.raceride.shared.analysis.Geo
import com.raceride.shared.format.LapSummary
import com.raceride.shared.format.Timing

/** What the [LapTimer] noticed on one GPS fix. */
sealed interface TimingEvent {
    val tNs: Long
    /** First crossing of the start/finish line: the first timed lap begins. */
    data class LapStarted(override val tNs: Long) : TimingEvent
    data class LapCompleted(override val tNs: Long, val lap: LapSummary, val isBest: Boolean) : TimingEvent
    /** A sector line was crossed. [sector] is 1-based; [splitNs] is the time of that sector alone. */
    data class SectorCompleted(override val tNs: Long, val lapN: Int, val sector: Int, val splitNs: Long) : TimingEvent
}

/**
 * Lap and sector timing from GPS fixes, one fix at a time. The same code times laps live on the phone
 * and re-times recorded sessions, so both always agree.
 *
 * Crossing times are interpolated between the two fixes on either side of a line, assuming constant
 * speed between them. With 1 Hz GPS that is good to roughly ±0.1–0.3 s; with 10 Hz to about ±0.05 s.
 */
class LapTimer(
    timing: Timing,
    /** Crossings sooner than this after the previous one are ignored (GPS jitter, stopping on the line). */
    private val minLapNs: Long = DEFAULT_MIN_LAP_NS,
    /** A crossing inside a longer GPS gap is not timed: the interpolated time would be meaningless. */
    private val maxGapNs: Long = DEFAULT_MAX_GAP_NS,
    /** A lap must take the driver at least this far from the line (standing on it with GPS wandering is not a lap). */
    private val minExcursionM: Double = DEFAULT_MIN_EXCURSION_M,
) {
    private val start = timing.startFinish
    private val frame = start?.let { TimingLines.center(it).let { c -> LocalFrame(c.lat, c.lon) } }
    private val finishLine = start?.let { ProjectedLine(it, frame!!) }
    private val lineCenter = start?.let { TimingLines.center(it) }
    private var excursionM = 0.0
    private val sectorLines = if (start == null) emptyList() else timing.sectors.map { ProjectedLine(it, frame!!) }

    val hasTiming: Boolean get() = finishLine != null
    val sectorCount: Int get() = sectorLines.size

    private val _laps = ArrayList<LapSummary>()
    val laps: List<LapSummary> get() = _laps
    var bestLap: LapSummary? = null; private set

    /** Start of the lap in progress (null before the first crossing). */
    var lapStartNs: Long? = null; private set
    private val splits = ArrayList<Long>() // crossing times of sector lines in the current lap

    private var lastT = Long.MIN_VALUE
    private var lastLat = Double.NaN
    private var lastLon = Double.NaN

    // Distance-based delta to the best lap.
    private var lapDistM = 0.0
    private var trace = Trace()
    private var bestTrace: Trace? = null
    var lastDeltaNs: Long? = null; private set

    fun onFix(tNs: Long, lat: Double, lon: Double): List<TimingEvent> {
        if (lat.isNaN() || lon.isNaN()) return emptyList()
        val events = ArrayList<TimingEvent>(1)
        val prevT = lastT; val pLat = lastLat; val pLon = lastLon
        lastT = tNs; lastLat = lat; lastLon = lon
        if (prevT == Long.MIN_VALUE || finishLine == null) return events
        val dt = tNs - prevT
        if (dt <= 0) return events
        val seg = Geo.haversineM(pLat, pLon, lat, lon)
        val timed = dt <= maxGapNs
        lineCenter?.let { c -> excursionM = maxOf(excursionM, Geo.haversineM(c.lat, c.lon, lat, lon)) }

        // Sector lines, in order, inside a running lap.
        val lapStart = lapStartNs
        if (timed && lapStart != null && splits.size < sectorLines.size) {
            sectorLines[splits.size].crossing(pLat, pLon, lat, lon)?.let { u ->
                val tc = prevT + (u * dt).toLong()
                val prev = splits.lastOrNull() ?: lapStart
                splits += tc
                events += TimingEvent.SectorCompleted(tc, _laps.size + 1, splits.size, tc - prev)
            }
        }

        val u = if (timed) finishLine.crossing(pLat, pLon, lat, lon) else null
        if (u != null) {
            val tc = prevT + (u * dt).toLong()
            if (lapStart == null) {
                startLap(tc, seg * (1 - u), tNs)
                events += TimingEvent.LapStarted(tc)
            } else if (tc - lapStart >= minLapNs && excursionM >= minExcursionM) {
                val sectors = if (sectorLines.isNotEmpty() && splits.size == sectorLines.size) {
                    (listOf(lapStart) + splits + tc).zipWithNext { a, b -> b - a }
                } else emptyList()
                val lap = LapSummary(_laps.size + 1, lapStart, tc - lapStart, sectors)
                _laps += lap
                trace.add(lapDistM + seg * u, tc - lapStart)
                val isBest = bestLap == null || lap.lapNs < bestLap!!.lapNs
                if (isBest) { bestLap = lap; bestTrace = trace }
                events += TimingEvent.LapCompleted(tc, lap, isBest)
                startLap(tc, seg * (1 - u), tNs)
            } else {
                advance(seg, tNs)
            }
        } else {
            if (!timed && lapStart != null) {
                // A long GPS gap: distances in this lap no longer line up with the best lap.
                trace.broken = true
            }
            advance(seg, tNs)
        }
        return events
    }

    private fun startLap(tc: Long, distSinceLine: Double, tNs: Long) {
        lapStartNs = tc
        excursionM = 0.0
        splits.clear()
        trace = Trace()
        trace.add(0.0, 0)
        lapDistM = distSinceLine
        trace.add(lapDistM, tNs - tc)
        lastDeltaNs = null
    }

    private fun advance(seg: Double, tNs: Long) {
        val start = lapStartNs ?: return
        lapDistM += seg
        trace.add(lapDistM, tNs - start)
        lastDeltaNs = bestTrace?.takeIf { !trace.broken }?.timeAt(lapDistM)?.let { ref -> (tNs - start) - ref }
    }

    /** Time in the lap in progress at [nowNs], or null before the first crossing. */
    fun currentLapNs(nowNs: Long): Long? = lapStartNs?.let { nowNs - it }

    /** Lap time if every sector were driven as in its best lap. Null without sectors or complete laps. */
    val theoreticalBestNs: Long? get() = theoreticalBest(_laps)

    /** Distance (m) → time in lap (ns), recorded at each fix. */
    private class Trace {
        val dist = ArrayList<Double>()
        val time = ArrayList<Long>()
        var broken = false
        fun add(d: Double, t: Long) { dist += d; time += t }

        /** Interpolated time at distance [d], or null past the end of the lap. */
        fun timeAt(d: Double): Long? {
            if (dist.isEmpty() || d > dist.last()) return null
            var lo = 0; var hi = dist.size - 1
            while (hi - lo > 1) { val mid = (lo + hi) / 2; if (dist[mid] <= d) lo = mid else hi = mid }
            val d0 = dist[lo]; val d1 = dist[hi]
            val f = if (d1 > d0) ((d - d0) / (d1 - d0)).coerceIn(0.0, 1.0) else 0.0
            return time[lo] + ((time[hi] - time[lo]) * f).toLong()
        }
    }

    companion object {
        const val DEFAULT_MIN_LAP_NS = 10_000_000_000L
        const val DEFAULT_MAX_GAP_NS = 5_000_000_000L
        const val DEFAULT_MIN_EXCURSION_M = 30.0

        /** Sum of the best time of each sector, over laps that have all sectors. Null if none has. */
        fun theoreticalBest(laps: List<LapSummary>): Long? {
            val withSectors = laps.filter { it.sectorsNs.isNotEmpty() }
            if (withSectors.isEmpty()) return null
            val n = withSectors.maxOf { it.sectorsNs.size }
            val full = withSectors.filter { it.sectorsNs.size == n }
            return (0 until n).sumOf { k -> full.minOf { it.sectorsNs[k] } }
        }
    }
}
