package com.raceride.desktop.domain.sync

import com.raceride.desktop.data.LibraryRepository
import com.raceride.desktop.data.sync.SyncException
import com.raceride.shared.sync.ErrorDto
import com.raceride.shared.sync.FileInfoDto
import com.raceride.shared.sync.PhoneSession
import com.raceride.shared.sync.SyncProtocol
import com.raceride.shared.sync.crypto.sha256Hex
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.Serializable
import java.io.File
import java.util.concurrent.ConcurrentHashMap

data class PhoneListState(
    val sessions: List<PhoneSession> = emptyList(),
    val loading: Boolean = false,
    val error: String? = null,
    val loadedForDevice: String? = null,
)

sealed interface DownloadState {
    data object Queued : DownloadState
    /** Waiting for the phone to come back (connection lost); resumes where it stopped. */
    data class Waiting(val bytes: Long, val total: Long) : DownloadState
    data class Running(val bytes: Long, val total: Long) : DownloadState
    data object Verifying : DownloadState
    data object Done : DownloadState
    data class Failed(val message: String) : DownloadState
}

/**
 * The phone's session list and the download queue. Downloads go to a `.part` file in the cache,
 * resume from where they stopped after a dropped connection, are checked against the phone's SHA-256,
 * and only then move into the library folder.
 */
class PhoneSync(
    private val scope: CoroutineScope,
    private val connection: ConnectionManager,
    private val library: LibraryRepository,
    private val downloadsDir: File,
) {
    private val _list = MutableStateFlow(PhoneListState())
    val list: StateFlow<PhoneListState> = _list

    private val _downloads = MutableStateFlow<Map<String, DownloadState>>(emptyMap())
    val downloads: StateFlow<Map<String, DownloadState>> = _downloads

    private val _message = MutableStateFlow<String?>(null)
    val message: StateFlow<String?> = _message

    private val queue = ArrayDeque<String>()
    private val queueLock = Mutex()
    private var worker: kotlinx.coroutines.Job? = null
    private val cancelled = ConcurrentHashMap.newKeySet<String>()

    init {
        scope.launch {
            var previous: ConnectionStatus = ConnectionStatus.Off
            connection.status.collect { s ->
                val back = previous is ConnectionStatus.Reconnecting
                previous = s
                when (s) {
                    // While reconnecting the old list stays on screen; once back, fetch it again because the
                    // phone may have recorded or deleted sessions in the meantime.
                    is ConnectionStatus.Connected -> if (back || _list.value.loadedForDevice != s.active.phone.deviceId || _list.value.error != null) refresh()
                    is ConnectionStatus.Searching, ConnectionStatus.Off -> _list.value = PhoneListState()
                    else -> Unit
                }
            }
        }
    }

    fun clearMessage() { _message.value = null }

    fun refresh() {
        val a = connection.active ?: return
        _list.update { it.copy(loading = true, error = null) }
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { a.client.sessions(a.phone) } }
            r.onSuccess { s -> _list.value = PhoneListState(s.sortedByDescending { it.startTime ?: "" }, false, null, a.phone.deviceId) }
                .onFailure { e ->
                    if (e is SyncException && e.code == ErrorDto.UNKNOWN_CLIENT) connection.onPairingRevoked(a.phone.deviceId)
                    _list.update { it.copy(loading = false, error = e.message) }
                }
        }
    }

    /** Sessions on the phone that are not in the library yet and can be downloaded. */
    fun newSessions(libraryIds: Set<String>) = _list.value.sessions.filter { it.sessionId !in libraryIds && !it.recording }

    fun download(ids: Collection<String>) {
        if (ids.isEmpty()) return
        scope.launch {
            queueLock.withLock {
                for (id in ids) {
                    val st = _downloads.value[id]
                    if (st is DownloadState.Queued || st is DownloadState.Running || st is DownloadState.Verifying || st is DownloadState.Waiting) continue
                    cancelled -= id
                    queue.addLast(id)
                    _downloads.update { it + (id to DownloadState.Queued) }
                }
            }
            ensureWorker()
        }
    }

    fun cancel(id: String) {
        cancelled += id
        scope.launch {
            queueLock.withLock { queue.remove(id) }
            _downloads.update { it - id }
        }
    }

    fun deleteOnPhone(id: String) {
        val a = connection.active ?: return
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { a.client.delete(a.phone, id) } }
            r.onSuccess { ok -> _message.value = if (ok) "Deleted from the phone." else "The phone could not delete it."; refresh() }
                .onFailure { e -> _message.value = "Not deleted: ${e.message}" }
        }
    }

    private fun ensureWorker() {
        if (worker?.isActive == true) return
        worker = scope.launch {
            while (true) {
                val id = queueLock.withLock { queue.removeFirstOrNull() } ?: break
                runOne(id)
            }
        }
    }

    private suspend fun runOne(id: String) {
        val session = _list.value.sessions.firstOrNull { it.sessionId == id }
        var attempts = 0
        while (true) {
            if (id in cancelled) return
            // Wait for a connection (the phone may have dropped off mid-download).
            val a = connection.status.first { it is ConnectionStatus.Connected }.let { (it as ConnectionStatus.Connected).active }
            val result = withContext(Dispatchers.IO) { runCatching { transfer(a, id, session) } }
            val e = result.exceptionOrNull() ?: run {
                _downloads.update { it + (id to DownloadState.Done) }
                return
            }
            when {
                e is CancellationException && id in cancelled -> return
                e is SyncException && e.isNetwork && attempts++ < MAX_NETWORK_RETRIES -> {
                    val have = partFile(id).takeIf { it.exists() }?.length() ?: 0L
                    _downloads.update { it + (id to DownloadState.Waiting(have, session?.sizeBytes ?: 0)) }
                    kotlinx.coroutines.delay(2_000)
                }
                e is SyncException && e.code == ErrorDto.CHANGED && attempts++ < 2 -> continue // re-read size and hash
                else -> {
                    _downloads.update { it + (id to DownloadState.Failed(describe(e))) }
                    return
                }
            }
        }
    }

    /** One attempt: (re)start or resume the transfer, verify, move into the library. */
    private suspend fun transfer(a: ActivePhone, id: String, session: PhoneSession?) {
        val info = a.client.fileInfo(a.phone, id)
        val part = partFile(id)
        val meta = metaFile(id)
        val saved = runCatching { SyncProtocol.json.decodeFromString(PartMeta.serializer(), meta.readText()) }.getOrNull()
        if (saved == null || saved.sha256 != info.sha256 || saved.size != info.sizeBytes) {
            part.delete()
            downloadsDir.mkdirs()
            meta.writeText(SyncProtocol.json.encodeToString(PartMeta.serializer(), PartMeta(info.sizeBytes, info.sha256)))
        }
        _downloads.update { it + (id to DownloadState.Running(part.takeIf { f -> f.exists() }?.length() ?: 0, info.sizeBytes)) }
        a.client.download(a.phone, info, part,
            onProgress = { b -> _downloads.update { it + (id to DownloadState.Running(b, info.sizeBytes)) } },
            cancelled = { id in cancelled },
        )
        _downloads.update { it + (id to DownloadState.Verifying) }
        verify(part, info)
        library.addDownloaded(part, session?.fileName ?: "$id.rrdf")
        meta.delete()
    }

    private fun verify(part: File, info: FileInfoDto) {
        val actual = part.inputStream().use { sha256Hex(it) }
        if (actual != info.sha256) {
            part.delete()
            throw SyncException(SyncException.INTEGRITY, "The downloaded file did not match the phone's checksum. Try again.")
        }
    }

    private fun describe(e: Throwable): String = when {
        e is SyncException && e.code == ErrorDto.RECORDING -> "Still recording on the phone"
        e is SyncException && e.isNetwork -> "Connection lost. Click Download to resume."
        e is java.io.IOException && e !is SyncException -> "Could not save: ${e.message}"
        else -> e.message ?: e::class.simpleName.orEmpty()
    }

    private fun partFile(id: String) = File(downloadsDir, "${safe(id)}.part")
    private fun metaFile(id: String) = File(downloadsDir, "${safe(id)}.json")
    private fun safe(id: String) = id.filter { it.isLetterOrDigit() || it == '-' }.take(64)

    @Serializable
    private data class PartMeta(val size: Long, val sha256: String)

    companion object {
        const val MAX_NETWORK_RETRIES = 30
    }
}
