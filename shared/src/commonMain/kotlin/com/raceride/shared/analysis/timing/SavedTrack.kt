package com.raceride.shared.analysis.timing

import com.raceride.shared.analysis.Geo
import com.raceride.shared.format.Timing
import kotlinx.serialization.Serializable

/** A track's timing lines, saved so they are reused next time at the same place. */
@Serializable
data class SavedTrack(
    val id: String,
    val name: String,
    val timing: Timing,
    val updatedMs: Long = 0,
) {
    val centerLat: Double get() = timing.startFinish?.let { TimingLines.center(it).lat } ?: Double.NaN
    val centerLon: Double get() = timing.startFinish?.let { TimingLines.center(it).lon } ?: Double.NaN
}

object TrackMatcher {
    /** A track counts as "here" when its start/finish line is within this distance. */
    const val MATCH_RADIUS_M = 1_500.0

    /** The saved track nearest to a position, if one is close enough. */
    fun nearest(tracks: List<SavedTrack>, lat: Double, lon: Double, radiusM: Double = MATCH_RADIUS_M): SavedTrack? =
        tracks.filter { it.timing.startFinish != null }
            .map { it to Geo.haversineM(lat, lon, it.centerLat, it.centerLon) }
            .filter { it.second <= radiusM }
            .minByOrNull { it.second }?.first
}
