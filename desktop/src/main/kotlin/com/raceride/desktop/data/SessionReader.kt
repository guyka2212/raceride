package com.raceride.desktop.data

import com.raceride.desktop.domain.LibraryEntry
import com.raceride.desktop.domain.LoadedSession
import com.raceride.shared.analysis.SessionStats
import com.raceride.shared.analysis.SessionTimeline
import com.raceride.shared.format.RrdfFile
import com.raceride.shared.format.RrdfReader
import com.raceride.shared.io.FileSource
import java.io.File

/** Reads .rrdf files for the desktop. Throws RrdfException / IOException with user-readable messages. */
object SessionReader {

    /**
     * Library row for a file. Finalized files only need their metadata (fast, uses the index);
     * a file without a summary (the phone app was killed) is read fully and its stats recomputed.
     */
    fun entryFor(file: File): LibraryEntry {
        val meta = FileSource(file).use { RrdfReader.readMetadata(it) }
        val needsFull = meta.metadata.summary?.distanceM == null || !meta.diagnostics.finalized
        val f = if (needsFull) FileSource(file).use { RrdfReader.read(it) } else meta
        val summary = f.metadata.summary?.takeIf { it.distanceM != null } ?: SessionStats.fromFile(f)
        val m = f.metadata
        return LibraryEntry(
            path = file.absolutePath,
            sessionId = m.sessionId,
            type = m.type,
            startTime = m.startTime,
            trackName = m.track.name,
            vehicleName = m.vehicle.name,
            title = m.user.title,
            durationNs = f.durationNs,
            distanceM = summary.distanceM,
            maxSpeedMps = summary.maxSpeedMps,
            lapCount = summary.lapCount,
            simulated = f.header.simulated,
            finalized = f.diagnostics.finalized,
            damaged = needsFull && f.diagnostics.damaged,
            sizeBytes = file.length(),
        )
    }

    /** Everything the session view needs: decoded channels, the replay timeline and the summary. */
    fun load(file: File): LoadedSession {
        val f: RrdfFile = FileSource(file).use { RrdfReader.read(it) }
        val timeline = SessionTimeline.from(f)
        val summary = f.metadata.summary?.takeIf { it.distanceM != null } ?: SessionStats.fromFile(f)
        return LoadedSession(file, f, timeline, summary)
    }
}
