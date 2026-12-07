package com.raceride.desktop.devtools

import com.raceride.shared.sync.SyncProtocol
import com.raceride.shared.sync.server.PairedClient
import com.raceride.shared.sync.server.PairingManager
import com.raceride.shared.sync.server.SyncListener
import com.raceride.shared.sync.server.SyncServer
import java.io.File
import java.net.InetAddress
import javax.jmdns.JmDNS
import javax.jmdns.ServiceInfo

/**
 * A fake phone for trying the desktop sync without an Android device:
 *   ./gradlew :desktop:fakePhone            (serves /testdata)
 * It runs the same sync server as the phone app, advertises `_rrdf._tcp` with mDNS, and prints the
 * pairing code. Type `p` + Enter for a new code, `d` to toggle "allow delete", `r` to forget all
 * computers, `q` to quit. Pairings are kept in build/fake-phone/pairings.tsv, so a restart reconnects
 * like a real phone. Extra arguments: `--allow-delete`, `--forget` (start with no pairings).
 * The folder is copied first, so deleting over sync never touches /testdata.
 */
fun main(args: Array<String>) {
    val source = File(args.firstOrNull { !it.startsWith("--") } ?: "testdata")
    val pairingsFile = File("build/fake-phone/pairings.tsv")
    if ("--forget" in args) pairingsFile.delete()
    val folder = kotlin.io.path.createTempDirectory("raceride-fake-phone").toFile()
    source.listFiles { f -> f.name.endsWith(".rrdf") }.orEmpty().forEach { it.copyTo(File(folder, it.name)) }
    val backend = FolderBackend(folder, deviceName = "Fake Phone (${InetAddress.getLocalHost().hostName})")
    backend.allowDelete = "--allow-delete" in args
    val store = FilePairingStore(pairingsFile)
    val listener = object : SyncListener {
        override fun onPaired(client: PairedClient) = println("Paired with ${client.clientName}")
        override fun onListed(client: PairedClient) = println("${client.clientName} listed sessions")
        override fun onDownloadStarted(client: PairedClient, sessionId: String, offset: Long) =
            println("${client.clientName} downloading $sessionId from byte $offset")
        override fun onDownloadFinished(client: PairedClient, sessionId: String, bytes: Long) = println("  sent $bytes bytes")
        override fun onDeleted(client: PairedClient, sessionId: String) = println("${client.clientName} deleted $sessionId")
        override fun onRejected(reason: String) = println("Rejected: $reason")
    }
    val pairing = PairingManager(store, { backend.deviceId }, { listener })
    val server = SyncServer(backend, store, pairing, listener)
    val port = server.start()

    val address = InetAddress.getLocalHost()
    val jmdns = JmDNS.create(address)
    val service = ServiceInfo.create(
        SyncProtocol.SERVICE_TYPE + ".local.", backend.deviceName, port, 0, 0,
        mapOf(SyncProtocol.TXT_VERSION to SyncProtocol.VERSION.toString(), SyncProtocol.TXT_DEVICE_ID to backend.deviceId),
    )
    jmdns.registerService(service)

    println("Fake phone \"${backend.deviceName}\" serving ${folder.listFiles()?.size} sessions")
    println("Listening on ${address.hostAddress}:$port (advertised as ${SyncProtocol.SERVICE_TYPE})")
    println("PAIRING CODE: ${pairing.open()}")
    println("Allow delete: ${backend.allowDelete}. Paired computers: ${store.all().joinToString { it.clientName }.ifEmpty { "none" }}")
    println("Commands: p = new code, d = toggle allow delete, r = forget all computers, q = quit")
    Runtime.getRuntime().addShutdownHook(Thread { runCatching { jmdns.unregisterAllServices(); jmdns.close() }; server.stop(); folder.deleteRecursively() })

    val stdin = System.`in`.bufferedReader()
    while (true) {
        val line = stdin.readLine() ?: run { Thread.sleep(Long.MAX_VALUE); null } ?: break
        when (line.trim()) {
            "p" -> println("PAIRING CODE: ${pairing.open()}")
            "d" -> { backend.allowDelete = !backend.allowDelete; println("Allow delete: ${backend.allowDelete}") }
            "r" -> { store.all().forEach { store.remove(it.clientId) }; println("Forgot all computers") }
            "q" -> break
        }
    }
    kotlin.system.exitProcess(0)
}
