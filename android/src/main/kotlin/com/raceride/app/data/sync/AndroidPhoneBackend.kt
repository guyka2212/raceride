package com.raceride.app.data.sync

import com.raceride.app.data.db.SessionDao
import com.raceride.app.data.db.SessionEntity
import com.raceride.app.data.prefs.AppPrefs
import com.raceride.app.data.repo.SessionRepository
import com.raceride.app.recording.RecordingController
import com.raceride.shared.sync.PhoneSession
import com.raceride.shared.sync.server.PhoneBackend
import kotlinx.coroutines.runBlocking
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset

/**
 * What the sync server sees of the phone: the sessions in the Room index (refreshed from the files
 * before each listing), the session being recorded (listed but not downloadable), and the sync settings.
 * Called on the server's threads, never on the main thread.
 */
class AndroidPhoneBackend(
    private val repo: SessionRepository,
    private val dao: SessionDao,
    private val prefs: AppPrefs,
    private val recorder: RecordingController,
    private val appVersionName: String,
) : PhoneBackend {
    override val deviceId: String get() = prefs.syncDeviceId
    override val deviceName: String get() = prefs.syncDeviceName
    override val appVersion: String get() = appVersionName
    override val allowDelete: Boolean get() = prefs.syncAllowDelete

    override fun sessions(): List<PhoneSession> = runBlocking {
        repo.refresh()
        val active = activePath()
        dao.all().sortedByDescending { it.startEpochMs }.map { it.toPhoneSession(recording = it.path == active) }
    }

    override fun fileFor(sessionId: String): File? = runBlocking { dao.byId(sessionId) }?.let { File(it.path) }?.takeIf { it.isFile }

    override fun isRecording(sessionId: String): Boolean {
        val active = activePath() ?: return false
        return runBlocking { dao.byId(sessionId) }?.path == active
    }

    /** Path of the file being written now, or null. The marker alone is not enough: it outlives a crash. */
    private fun activePath(): String? = if (recorder.state.value.isActive) prefs.activeRecording()?.first else null

    override fun delete(sessionId: String): Boolean = runBlocking {
        val e = dao.byId(sessionId) ?: return@runBlocking false
        repo.delete(sessionId)
        !File(e.path).exists()
    }

    private fun SessionEntity.toPhoneSession(recording: Boolean): PhoneSession {
        val f = File(path)
        val zone = timeZone?.let { runCatching { ZoneId.of(it) }.getOrNull() } ?: ZoneOffset.UTC
        return PhoneSession(
            sessionId = id, fileName = f.name, sizeBytes = f.length(), modifiedMs = f.lastModified(), type = type,
            startTime = Instant.ofEpochMilli(startEpochMs).atZone(zone).toOffsetDateTime().toString(),
            title = title, trackName = trackName, vehicleName = vehicleName, durationNs = durationNs,
            distanceM = distanceM, maxSpeedMps = maxSpeedMps, lapCount = lapCount,
            finalized = finalized, damaged = damaged, simulated = simulated,
            recording = recording,
        )
    }
}
