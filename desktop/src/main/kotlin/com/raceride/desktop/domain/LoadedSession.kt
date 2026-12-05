package com.raceride.desktop.domain

import com.raceride.shared.analysis.Bands
import com.raceride.shared.analysis.Distribution
import com.raceride.shared.analysis.SessionTimeline
import com.raceride.shared.format.EventCode
import com.raceride.shared.format.RrdfFile
import com.raceride.shared.format.SessionSummary
import com.raceride.shared.format.SessionType
import java.io.File
import java.time.OffsetDateTime

/** A session opened in the session view. Heavy derived data is computed once, on load. */
class LoadedSession(
    val file: File,
    val rrdf: RrdfFile,
    val timeline: SessionTimeline,
    val summary: SessionSummary,
) {
    val meta get() = rrdf.metadata
    val isKarting: Boolean get() = meta.type == SessionType.KARTING
    val start: OffsetDateTime? get() = runCatching { OffsetDateTime.parse(meta.startTime) }.getOrNull()
    val displayName: String
        get() = meta.user.title?.takeIf { it.isNotBlank() } ?: meta.track.name?.takeIf { it.isNotBlank() }
            ?: if (isKarting) "Karting" else "Dirt bike"

    val speedBands: Bands by lazy { Distribution.speedBands(timeline) }
    val leanBands: Bands? by lazy { if (timeline.hasAttitude && !isKarting) Distribution.leanBands(timeline) else null }

    /** Fastest speed on the timeline, for the colour scale. */
    val maxSpeedMps: Double by lazy { timeline.speedMps.maxOfOrNull { if (it.isNaN()) 0f else it }?.toDouble() ?: 0.0 }

    /** Events worth showing on the timeline (not the calibration bookkeeping). */
    val markers by lazy {
        rrdf.events.filter { it.timestampNs >= 0 && it.code != EventCode.CALIB_START && it.code != EventCode.CALIB_END }
    }
}
