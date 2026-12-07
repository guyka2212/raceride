package com.raceride.desktop.devtools

import com.raceride.shared.sync.server.PairedClient
import com.raceride.shared.sync.server.PairingStore
import java.io.File
import java.util.Base64

/**
 * Keeps the fake phone's paired computers in a plain file so that restarting it behaves like a real
 * phone (the desktop reconnects without a new code). Dev tool only: the key is NOT protected, unlike
 * the Android app, which encrypts its store with a Keystore key.
 */
class FilePairingStore(private val file: File) : PairingStore {
    private val map = java.util.concurrent.ConcurrentHashMap<String, PairedClient>()

    init {
        if (file.exists()) file.readLines().forEach { line ->
            val p = line.split('\t')
            if (p.size == 4) runCatching {
                map[p[0]] = PairedClient(p[0], p[1], Base64.getDecoder().decode(p[2]), p[3].toLong())
            }
        }
    }

    override fun find(clientId: String) = map[clientId]
    override fun save(client: PairedClient) { map[client.clientId] = client; write() }
    override fun remove(clientId: String) { map.remove(clientId); write() }
    override fun all() = map.values.sortedBy { it.pairedAtMs }

    @Synchronized private fun write() {
        file.parentFile?.mkdirs()
        file.writeText(all().joinToString("") { c ->
            "${c.clientId}\t${c.clientName.replace('\t', ' ')}\t${Base64.getEncoder().encodeToString(c.masterKey)}\t${c.pairedAtMs}\n"
        })
    }
}
