package com.raceride.shared.sync.server

import com.raceride.shared.sync.PhoneSession
import java.io.File

/** What the sync server needs from the phone app. The Android app and the fake-phone dev tool implement it. */
interface PhoneBackend {
    val deviceId: String
    val deviceName: String
    val appVersion: String
    /** "Allow computers to delete sessions" (off by default). */
    val allowDelete: Boolean

    fun sessions(): List<PhoneSession>
    /** The file of a session, or null if there is no such session. */
    fun fileFor(sessionId: String): File?
    fun isRecording(sessionId: String): Boolean
    /** Deletes a session. Only called when [allowDelete] is on. */
    fun delete(sessionId: String): Boolean
}

/** A computer that completed pairing. [masterKey] is secret. */
class PairedClient(
    val clientId: String,
    val clientName: String,
    val masterKey: ByteArray,
    val pairedAtMs: Long,
    val lastSeenMs: Long = pairedAtMs,
)

/** Where the phone keeps its paired computers. The Android implementation encrypts them with a Keystore key. */
interface PairingStore {
    fun find(clientId: String): PairedClient?
    fun save(client: PairedClient)
    fun remove(clientId: String)
    fun all(): List<PairedClient>
}

class InMemoryPairingStore : PairingStore {
    private val map = java.util.concurrent.ConcurrentHashMap<String, PairedClient>()
    override fun find(clientId: String) = map[clientId]
    override fun save(client: PairedClient) { map[client.clientId] = client }
    override fun remove(clientId: String) { map.remove(clientId) }
    override fun all() = map.values.sortedBy { it.pairedAtMs }
}

/** Things the phone UI shows in its activity list. Called on server threads. */
interface SyncListener {
    fun onPaired(client: PairedClient) {}
    fun onListed(client: PairedClient) {}
    fun onDownloadStarted(client: PairedClient, sessionId: String, offset: Long) {}
    fun onDownloadFinished(client: PairedClient, sessionId: String, bytes: Long) {}
    fun onDeleted(client: PairedClient, sessionId: String) {}
    fun onRejected(reason: String) {}
}
