package com.raceride.desktop.data

import com.raceride.desktop.domain.LibraryEntry
import com.raceride.shared.format.RrdfReader
import com.raceride.shared.io.FileSource
import com.raceride.shared.sim.SampleFiles
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.awt.Desktop
import java.io.File

data class LibraryProblem(val fileName: String, val message: String)

data class LibraryState(
    val entries: List<LibraryEntry> = emptyList(),
    val problems: List<LibraryProblem> = emptyList(),
    val loading: Boolean = true,
)

data class ImportResult(val added: Int, val alreadyThere: Int, val failed: List<LibraryProblem>)

/**
 * The local session library: a folder of .rrdf files. The folder is the truth; a small JSON index
 * (keyed by file name + size + modification time) only makes reopening the app fast.
 */
class LibraryRepository(private val dirs: AppDirs, private val settings: SettingsStore) {
    private val json = Json { ignoreUnknownKeys = true }
    private val mutex = Mutex()
    private val _state = MutableStateFlow(LibraryState())
    val state: StateFlow<LibraryState> = _state

    val folder: File get() = settings.libraryDir

    suspend fun refresh() = mutex.withLock { withContext(Dispatchers.IO) { scan() } }

    /** Copies files into the library. A session already in the library (same session id) is not copied twice. */
    suspend fun import(files: List<File>): ImportResult = mutex.withLock {
        withContext(Dispatchers.IO) {
            folder.mkdirs()
            val known = _state.value.entries.map { it.sessionId }.toMutableSet()
            var added = 0; var dupes = 0
            val failed = ArrayList<LibraryProblem>()
            for (src in files) {
                val id = runCatching { FileSource(src).use { RrdfReader.readMetadata(it) }.metadata.sessionId }
                    .getOrElse { failed += LibraryProblem(src.name, it.message ?: "Not a readable .rrdf file"); continue }
                if (id in known) { dupes++; continue }
                runCatching { src.copyTo(uniqueTarget(src.name)) }
                    .onSuccess { added++; known += id }
                    .onFailure { failed += LibraryProblem(src.name, "Could not copy: ${it.message}") }
            }
            scan()
            ImportResult(added, dupes, failed)
        }
    }

    /**
     * Moves a verified download into the library under [preferredName] (made unique). If the session is
     * already there, the download is discarded. Returns the library file.
     */
    suspend fun addDownloaded(downloaded: File, preferredName: String): File = mutex.withLock {
        withContext(Dispatchers.IO) {
            folder.mkdirs()
            val id = FileSource(downloaded).use { RrdfReader.readMetadata(it) }.metadata.sessionId
            _state.value.entries.firstOrNull { it.sessionId == id }?.let { existing ->
                downloaded.delete()
                return@withContext File(existing.path)
            }
            val name = File(preferredName).name.takeIf { it.endsWith(".rrdf", ignoreCase = true) } ?: "$id.rrdf"
            val target = uniqueTarget(name)
            try {
                java.nio.file.Files.move(downloaded.toPath(), target.toPath(), java.nio.file.StandardCopyOption.ATOMIC_MOVE)
            } catch (e: java.io.IOException) {
                // Cache and library on different drives: copy, then remove the download.
                downloaded.copyTo(target)
                downloaded.delete()
            }
            scan()
            target
        }
    }

    val sessionIds: Set<String> get() = _state.value.entries.mapTo(HashSet()) { it.sessionId }

    /** Writes the simulator's karting and dirt bike sessions into the library, to try the app without a phone. */
    suspend fun addSampleSessions() = mutex.withLock {
        withContext(Dispatchers.IO) {
            folder.mkdirs()
            File(folder, "sample_karting.rrdf").takeUnless { it.exists() }?.writeBytes(SampleFiles.karting())
            File(folder, "sample_dirtbike.rrdf").takeUnless { it.exists() }?.writeBytes(SampleFiles.dirtbike())
            scan()
        }
    }

    /** Moves the file to the OS trash where supported; otherwise deletes it. Returns false if neither worked. */
    suspend fun delete(entry: LibraryEntry): Boolean = mutex.withLock {
        withContext(Dispatchers.IO) {
            val f = File(entry.path)
            val desktop = Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.MOVE_TO_TRASH)
            val ok = if (desktop) runCatching { Desktop.getDesktop().moveToTrash(f) }.getOrDefault(false) else f.delete()
            scan()
            ok
        }
    }

    val canMoveToTrash: Boolean
        get() = Desktop.isDesktopSupported() && Desktop.getDesktop().isSupported(Desktop.Action.MOVE_TO_TRASH)

    fun isInLibrary(file: File): Boolean = file.absoluteFile.parentFile == folder.absoluteFile

    private fun scan() {
        _state.value = _state.value.copy(loading = true)
        val cache = loadIndex().associateBy { it.name }
        val files = folder.listFiles { f -> f.isFile && f.name.endsWith(".rrdf", ignoreCase = true) }.orEmpty()
        val entries = ArrayList<LibraryEntry>()
        val problems = ArrayList<LibraryProblem>()
        val fresh = ArrayList<IndexRow>()
        for (f in files) {
            val hit = cache[f.name]?.takeIf { it.size == f.length() && it.modified == f.lastModified() }
            val entry = hit?.entry?.copy(path = f.absolutePath) ?: runCatching { SessionReader.entryFor(f) }
                .getOrElse { problems += LibraryProblem(f.name, it.message ?: it::class.simpleName.orEmpty()); null }
            if (entry != null) {
                entries += entry
                fresh += IndexRow(f.name, f.length(), f.lastModified(), entry)
            }
        }
        entries.sortByDescending { it.start?.toInstant() }
        saveIndex(fresh)
        _state.value = LibraryState(entries, problems, loading = false)
    }

    private fun uniqueTarget(name: String): File {
        var target = File(folder, name)
        var n = 2
        while (target.exists()) target = File(folder, name.removeSuffix(".rrdf") + " ($n).rrdf").also { n++ }
        return target
    }

    @Serializable
    private data class IndexRow(val name: String, val size: Long, val modified: Long, val entry: LibraryEntry)

    private fun loadIndex(): List<IndexRow> = runCatching {
        json.decodeFromString<List<IndexRow>>(dirs.libraryIndex.readText())
    }.getOrDefault(emptyList())

    private fun saveIndex(rows: List<IndexRow>) {
        runCatching {
            dirs.libraryIndex.parentFile.mkdirs()
            AtomicFiles.writeText(dirs.libraryIndex, json.encodeToString(rows))
        }
    }
}
