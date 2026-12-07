package com.raceride.app.data.repo

import android.content.Context
import android.content.Intent
import androidx.core.content.FileProvider
import com.raceride.app.data.db.SessionDao
import com.raceride.app.data.db.SessionEntity
import com.raceride.app.data.prefs.AppPrefs
import com.raceride.app.data.storage.SessionFiles
import com.raceride.app.domain.SessionInfo
import com.raceride.shared.analysis.SessionStats
import com.raceride.shared.format.RrdfException
import com.raceride.shared.format.RrdfFile
import com.raceride.shared.format.RrdfJson
import com.raceride.shared.format.RrdfReader
import com.raceride.shared.format.RrdfWriter
import com.raceride.shared.format.SessionEditor
import com.raceride.shared.format.SessionSummary
import com.raceride.shared.format.Timing
import com.raceride.shared.io.FileSink
import com.raceride.shared.io.FileSource
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.encodeToJsonElement
import kotlinx.serialization.json.put
import java.io.File
import java.time.OffsetDateTime

class SessionRepository(
    private val context: Context,
    private val dao: SessionDao,
    private val files: SessionFiles,
    private val prefs: AppPrefs,
) {
    private val mutex = Mutex()

    fun observeSessions(): Flow<List<SessionInfo>> = dao.observeAll().map { list -> list.map { it.toDomain() } }
    fun observeSession(id: String): Flow<SessionInfo?> = dao.observe(id).map { it?.toDomain() }

    /** Re-syncs the index with the files on disk (new, changed and deleted files). */
    suspend fun refresh() = withContext(Dispatchers.IO) {
        mutex.withLock {
            val onDisk = files.list().associateBy { it.path }
            val indexed = dao.all().associateBy { it.path }
            for (e in indexed.values) if (e.path !in onDisk) dao.deleteByPath(e.path)
            for (f in onDisk.values) {
                val e = indexed[f.path]
                if (e == null || e.fileSize != f.length() || e.fileModified != f.lastModified()) indexFile(f)
            }
        }
    }

    /** Finishes recordings that crashed and were not resumed (e.g. battery died, app force-stopped). */
    suspend fun finalizeOrphans(isRecording: Boolean) = withContext(Dispatchers.IO) {
        val active = prefs.activeRecording()?.first
        if (active != null && !isRecording) prefs.clearActiveRecording()
        for (f in files.list()) {
            if (isRecording && f.path == active) continue
            val meta = runCatching { FileSource(f).use { RrdfReader.readMetadata(it) } }.getOrNull() ?: continue
            if (meta.diagnostics.finalized) continue
            runCatching { finalizeFile(f) }
        }
        refresh()
    }

    /** Resume + compute summary from the data + finish. */
    fun finalizeFile(f: File) {
        val data = FileSource(f).use { RrdfReader.read(it) }
        val summary = data.metadata.summary ?: SessionStats.fromFile(data, appLabel())
        FileSink(f).use { sink ->
            val w = RrdfWriter.resume(sink)
            w.finish(buildJsonObject {
                put("durationNs", data.lastTimestampNs)
                put("summary", RrdfJson.encodeToJsonElement(SessionSummary.serializer(), summary))
            })
        }
    }

    suspend fun rename(id: String, title: String) = withContext(Dispatchers.IO) {
        val e = dao.byId(id) ?: return@withContext
        require(e.path != prefs.activeRecording()?.first) { "Cannot rename while recording" }
        FileSink(File(e.path)).use { sink ->
            val w = RrdfWriter.resume(sink)
            w.patchMetadata(buildJsonObject { put("user", buildJsonObject { put("title", JsonPrimitive(title.trim())) }) })
            w.finish()
        }
        indexFile(File(e.path))
    }

    suspend fun delete(id: String) = withContext(Dispatchers.IO) {
        val e = dao.byId(id) ?: return@withContext
        File(e.path).delete()
        dao.deleteByPath(e.path)
    }

    suspend fun load(id: String): RrdfFile? = withContext(Dispatchers.IO) {
        val e = dao.byId(id) ?: return@withContext null
        runCatching { FileSource(File(e.path)).use { RrdfReader.read(it) } }.getOrNull()
    }

    /** Writes new timing lines and the re-timed summary into the file (a metadata patch), then re-indexes it. */
    suspend fun saveTiming(id: String, timing: Timing, summary: SessionSummary) = withContext(Dispatchers.IO) {
        val e = dao.byId(id) ?: error("Session not found")
        require(e.path != prefs.activeRecording()?.first) { "Cannot edit while recording" }
        SessionEditor.setTiming(File(e.path), timing, summary)
        indexFile(File(e.path))
    }

    suspend fun shareIntent(id: String): Intent? {
        val e = dao.byId(id) ?: return null
        val uri = FileProvider.getUriForFile(context, "${context.packageName}.files", File(e.path))
        return Intent(Intent.ACTION_SEND).apply {
            type = "application/octet-stream"
            putExtra(Intent.EXTRA_STREAM, uri)
            putExtra(Intent.EXTRA_SUBJECT, File(e.path).name)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }.let { Intent.createChooser(it, "Share session") }
    }

    suspend fun indexFile(f: File) = withContext(Dispatchers.IO) {
        try {
            val r = FileSource(f).use { RrdfReader.readMetadata(it) }
            val m = r.metadata
            val s = m.summary
            val start = runCatching { OffsetDateTime.parse(m.startTime).toInstant().toEpochMilli() }.getOrDefault(f.lastModified())
            dao.upsert(SessionEntity(
                id = m.sessionId, path = f.path, type = m.type, startEpochMs = start, timeZone = m.timeZone,
                title = m.user.title, trackName = m.track.name, vehicleName = m.vehicle.name,
                durationNs = m.durationNs ?: s?.durationNs ?: 0L, distanceM = s?.distanceM, maxSpeedMps = s?.maxSpeedMps,
                lapCount = s?.lapCount, bestLapNs = s?.bestLapNs, jumpCount = s?.jumpCount,
                finalized = r.diagnostics.finalized, damaged = r.diagnostics.damaged, simulated = r.header.simulated,
                fileSize = f.length(), fileModified = f.lastModified(),
            ))
        } catch (e: RrdfException) {
            // Not readable at all (e.g. metadata destroyed): leave it out of the index.
        }
    }

    private fun appLabel() = "RaceRide ${context.packageManager.getPackageInfo(context.packageName, 0).versionName}"
}
