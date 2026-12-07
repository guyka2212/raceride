package com.raceride.shared.analysis.timing

import com.raceride.shared.format.LapSummary
import com.raceride.shared.format.RrdfFile
import com.raceride.shared.format.StandardChannels
import com.raceride.shared.format.Timing

/** Laps found in a recorded session. [reversed] = the lines were crossed the other way round. */
data class LapDetection(val laps: List<LapSummary>, val timing: Timing, val reversed: Boolean = false) {
    val best: LapSummary? get() = laps.minByOrNull { it.lapNs }
    val theoreticalBestNs: Long? get() = LapTimer.theoreticalBest(laps)
}

/** Re-times a recorded session from its raw GPS fixes with [LapTimer]. */
object LapDetector {
    fun detect(file: RrdfFile, timing: Timing = file.metadata.timing): LapDetection {
        if (timing.startFinish == null) return LapDetection(emptyList(), timing)
        val gps = file.channel(StandardChannels.GPS_FIX) ?: return LapDetection(emptyList(), timing)
        val lat = gps.column("lat") ?: return LapDetection(emptyList(), timing)
        val lon = gps.column("lon") ?: return LapDetection(emptyList(), timing)
        val fixes = (0 until gps.size).filter { gps.timestamps[it] >= 0 }
        return detect(fixes.map { gps.timestamps[it] }, fixes.map { lat[it] }, fixes.map { lon[it] }, timing)
    }

    fun detect(t: List<Long>, lat: List<Double>, lon: List<Double>, timing: Timing): LapDetection {
        fun run(tm: Timing): List<LapSummary> {
            val timer = LapTimer(tm)
            for (i in t.indices) timer.onFix(t[i], lat[i], lon[i])
            return timer.laps
        }
        val forward = run(timing)
        if (forward.isNotEmpty()) return LapDetection(forward, timing)
        // Lines drawn by another tool may follow the opposite convention: accept them if that times laps.
        val flipped = timing.copy(
            startFinish = timing.startFinish?.let(TimingLines::reversed),
            sectors = timing.sectors.map(TimingLines::reversed),
        )
        val backward = run(flipped)
        return if (backward.isNotEmpty()) LapDetection(backward, flipped, reversed = true) else LapDetection(emptyList(), timing)
    }
}
