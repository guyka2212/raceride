package com.raceride.desktop.data.sync

import com.raceride.desktop.data.AtomicFiles
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File
import java.nio.file.Files
import java.nio.file.attribute.PosixFilePermissions
import java.util.Base64

/** How this computer identifies itself to phones. */
data class ClientIdentity(val clientId: String, val clientName: String) {
    companion object {
        fun hostName(): String = runCatching { java.net.InetAddress.getLocalHost().hostName }.getOrNull()
            ?.takeIf { it.isNotBlank() } ?: System.getenv("COMPUTERNAME") ?: System.getenv("HOSTNAME") ?: "Computer"
    }
}

/** A phone this computer has paired with. [masterKeyB64] is secret. */
@Serializable
data class PairedPhone(
    val deviceId: String,
    val deviceName: String,
    val masterKeyB64: String,
    val pairedAtMs: Long,
    val lastHost: String? = null,
    val lastPort: Int? = null,
) {
    val masterKey: ByteArray get() = Base64.getDecoder().decode(masterKeyB64)

    companion object {
        fun of(deviceId: String, deviceName: String, masterKey: ByteArray, now: Long) =
            PairedPhone(deviceId, deviceName, Base64.getEncoder().encodeToString(masterKey), now)
    }
}

/**
 * Paired phones, in the user's config folder. On Linux/macOS the file is made readable by the user
 * only; on Windows it relies on the profile folder's permissions (see docs/SYNC_PROTOCOL.md §7).
 */
class PairedPhonesStore(private val file: File) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true }
    private val _phones = MutableStateFlow(load())
    val phones: StateFlow<List<PairedPhone>> = _phones

    fun find(deviceId: String): PairedPhone? = _phones.value.firstOrNull { it.deviceId == deviceId }

    @Synchronized
    fun save(phone: PairedPhone) {
        _phones.value = _phones.value.filterNot { it.deviceId == phone.deviceId } + phone
        persist()
    }

    @Synchronized
    fun rememberEndpoint(deviceId: String, host: String, port: Int) {
        val p = find(deviceId) ?: return
        if (p.lastHost == host && p.lastPort == port) return
        save(p.copy(lastHost = host, lastPort = port))
    }

    @Synchronized
    fun remove(deviceId: String) {
        _phones.value = _phones.value.filterNot { it.deviceId == deviceId }
        persist()
    }

    private fun load(): List<PairedPhone> = runCatching {
        json.decodeFromString<List<PairedPhone>>(file.readText())
    }.getOrDefault(emptyList())

    private fun persist() {
        file.parentFile.mkdirs()
        AtomicFiles.writeText(file, json.encodeToString(_phones.value))
        runCatching { Files.setPosixFilePermissions(file.toPath(), PosixFilePermissions.fromString("rw-------")) }
    }
}
