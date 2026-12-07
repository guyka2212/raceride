package com.raceride.desktop.devtools

import com.raceride.shared.format.RrdfReader
import com.raceride.shared.io.FileSource
import com.raceride.shared.sync.PhoneSession
import com.raceride.shared.sync.server.PhoneBackend
import java.io.File

/** A "phone" whose sessions are the .rrdf files in a folder. Used by the sync tests and the fake-phone tool. */
class FolderBackend(
    private val folder: File,
    override val deviceId: String = "fake-phone-0001",
    override val deviceName: String = "Fake Phone",
    override var allowDelete: Boolean = false,
) : PhoneBackend {
    override val appVersion = "0.1.0-fake"
    var recordingId: String? = null

    private fun files() = folder.listFiles { f -> f.isFile && f.name.endsWith(".rrdf") }.orEmpty().toList()

    private fun idOf(f: File): String? = runCatching { FileSource(f).use { RrdfReader.readMetadata(it) }.metadata.sessionId }.getOrNull()

    override fun sessions(): List<PhoneSession> = files().mapNotNull { f ->
        runCatching {
            val r = FileSource(f).use { RrdfReader.readMetadata(it) }
            val m = r.metadata
            PhoneSession(
                sessionId = m.sessionId, fileName = f.name, sizeBytes = f.length(), modifiedMs = f.lastModified(),
                type = m.type, startTime = m.startTime, title = m.user.title, trackName = m.track.name,
                vehicleName = m.vehicle.name, durationNs = m.durationNs ?: m.summary?.durationNs ?: 0,
                distanceM = m.summary?.distanceM, maxSpeedMps = m.summary?.maxSpeedMps, lapCount = m.summary?.lapCount,
                finalized = r.diagnostics.finalized, damaged = r.diagnostics.damaged, simulated = r.header.simulated,
                recording = m.sessionId == recordingId,
            )
        }.getOrNull()
    }

    override fun fileFor(sessionId: String): File? = files().firstOrNull { idOf(it) == sessionId }
    override fun isRecording(sessionId: String) = sessionId == recordingId
    override fun delete(sessionId: String) = fileFor(sessionId)?.delete() ?: false
}
