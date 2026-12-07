package com.raceride.desktop.data.sync

import com.raceride.desktop.devtools.FolderBackend
import com.raceride.shared.sync.ErrorDto
import com.raceride.shared.sync.crypto.sha256Hex
import com.raceride.shared.sync.server.InMemoryPairingStore
import com.raceride.shared.sync.server.PairingManager
import com.raceride.shared.sync.server.SyncServer
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.nio.file.Files
import kotlin.test.AfterTest
import kotlin.test.BeforeTest
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertFailsWith
import kotlin.test.assertFalse
import kotlin.test.assertTrue

/** The real phone server and the real desktop client, talking over localhost. */
class SyncEndToEndTest {
    private val testdata = File(System.getProperty("rrdf.testdata") ?: "../testdata")
    private lateinit var phoneDir: File
    private lateinit var backend: FolderBackend
    private val store = InMemoryPairingStore()
    private lateinit var pairing: PairingManager
    private lateinit var server: SyncServer
    private lateinit var endpoint: PhoneEndpoint
    private val me = ClientIdentity("pc-test-1", "Test PC")

    @BeforeTest fun setUp() {
        phoneDir = Files.createTempDirectory("rr-phone").toFile()
        listOf("karting_3min.rrdf", "dirtbike_3min.rrdf").forEach { File(testdata, it).copyTo(File(phoneDir, it)) }
        backend = FolderBackend(phoneDir)
        pairing = PairingManager(store, { backend.deviceId })
        server = SyncServer(backend, store, pairing)
        val port = server.start(0..0, "127.0.0.1")
        endpoint = PhoneEndpoint("127.0.0.1", port, Transport.MANUAL)
    }

    @AfterTest fun tearDown() {
        server.stop()
        phoneDir.deleteRecursively()
    }

    private fun client() = PhoneClient(endpoint, me)

    private fun pairNow(): PairedPhone {
        val code = pairing.open()
        return client().use { it.info(); it.pair(code, "?") }
    }

    @Test fun infoIsPublic() {
        val info = client().use { it.info() }
        assertEquals("Fake Phone", info.deviceName)
        assertFalse(info.pairingOpen)
    }

    @Test fun pairListDownloadAndVerify() {
        val phone = pairNow()
        assertEquals(backend.deviceId, phone.deviceId)
        client().use { c ->
            c.info()
            assertEquals("Fake Phone", c.hello(phone).deviceName)
            val sessions = c.sessions(phone)
            assertEquals(2, sessions.size)
            val s = sessions.first { it.fileName == "karting_3min.rrdf" }
            val info = c.fileInfo(phone, s.sessionId)
            val src = File(phoneDir, s.fileName)
            assertEquals(src.length(), info.sizeBytes)
            assertEquals(src.inputStream().use { sha256Hex(it) }, info.sha256)

            val part = File(phoneDir.parentFile, "rr-test-${System.nanoTime()}.part")
            try {
                c.download(phone, info, part, {}, { false })
                assertTrue(src.readBytes().contentEquals(part.readBytes()))
            } finally { part.delete() }
        }
    }

    @Test fun downloadResumesFromAPartialFile() {
        val phone = pairNow()
        client().use { c ->
            c.info()
            val s = c.sessions(phone).first()
            val info = c.fileInfo(phone, s.sessionId)
            val src = File(phoneDir, s.fileName).readBytes()
            val part = File(phoneDir.parentFile, "rr-test-${System.nanoTime()}.part")
            try {
                // Simulate a connection that dropped after 100 000 bytes.
                part.writeBytes(src.copyOf(100_000))
                var firstProgress = -1L
                c.download(phone, info, part, { if (firstProgress < 0) firstProgress = it }, { false })
                assertTrue(src.contentEquals(part.readBytes()))
                assertTrue(firstProgress >= 100_000, "resumed from the partial file")
            } finally { part.delete() }
        }
    }

    @Test fun cancelledDownloadKeepsPartForResume() {
        val phone = pairNow()
        client().use { c ->
            c.info()
            val s = c.sessions(phone).first()
            val info = c.fileInfo(phone, s.sessionId)
            val part = File(phoneDir.parentFile, "rr-test-${System.nanoTime()}.part")
            try {
                var stop = false
                assertFailsWith<java.util.concurrent.CancellationException> {
                    c.download(phone, info, part, { if (it > 0) stop = true }, { stop })
                }
                val kept = part.length()
                assertTrue(kept in 1 until info.sizeBytes, "kept $kept bytes")
                c.download(phone, info, part, {}, { false })
                assertEquals(info.sizeBytes, part.length())
            } finally { part.delete() }
        }
    }

    @Test fun wrongCodeThenLock() {
        val code = pairing.open()
        val wrong = if (code == "111111") "222222" else "111111"
        client().use { c ->
            c.info()
            val e1 = assertFailsWith<SyncException> { c.pair(wrong, "?") }
            assertEquals(ErrorDto.WRONG_CODE, e1.code); assertEquals(2, e1.attemptsLeft)
            assertFailsWith<SyncException> { c.pair(wrong, "?") }
            assertEquals(ErrorDto.LOCKED, assertFailsWith<SyncException> { c.pair(wrong, "?") }.code)
            assertEquals(ErrorDto.LOCKED, assertFailsWith<SyncException> { c.pair(code, "?") }.code)
        }
    }

    @Test fun unpairedOrForgedRequestsAreRejected() {
        val phone = pairNow()
        // A computer that never paired, with a made-up key.
        val stranger = PairedPhone.of(backend.deviceId, "x", ByteArray(32) { 7 }, 0)
        PhoneClient(endpoint, ClientIdentity("pc-stranger", "Evil")).use { c ->
            c.info()
            assertEquals(ErrorDto.UNKNOWN_CLIENT, assertFailsWith<SyncException> { c.sessions(stranger) }.code)
        }
        // Our client id but the wrong key.
        client().use { c ->
            c.info()
            assertEquals(ErrorDto.BAD_SIGNATURE, assertFailsWith<SyncException> { c.sessions(stranger) }.code)
        }
        // No authentication headers at all.
        val raw = HttpClient.newHttpClient().send(HttpRequest.newBuilder(URI.create(endpoint.baseUrl + "/v1/sessions")).build(), HttpResponse.BodyHandlers.ofString())
        assertEquals(401, raw.statusCode())
        assertFalse(raw.body().contains("karting"))
        // The phone removed us: the right key no longer works.
        store.remove(me.clientId)
        client().use { c -> c.info(); assertEquals(ErrorDto.UNKNOWN_CLIENT, assertFailsWith<SyncException> { c.sessions(phone) }.code) }
    }

    @Test fun recordingSessionCannotBeDownloadedAndDeleteIsOffByDefault() {
        val phone = pairNow()
        client().use { c ->
            c.info()
            val s = c.sessions(phone).first()
            backend.recordingId = s.sessionId
            assertTrue(c.sessions(phone).first { it.sessionId == s.sessionId }.recording)
            assertEquals(ErrorDto.RECORDING, assertFailsWith<SyncException> { c.fileInfo(phone, s.sessionId) }.code)
            backend.recordingId = null
            assertEquals(ErrorDto.DELETE_DISABLED, assertFailsWith<SyncException> { c.delete(phone, s.sessionId) }.code)
            backend.allowDelete = true
            assertTrue(c.delete(phone, s.sessionId))
            assertEquals(1, c.sessions(phone).size)
        }
    }

    @Test fun phoneClockOffsetIsHandled() {
        // Phone clock 1 hour ahead of the PC: requests must still be accepted (the client uses the phone's time).
        server.stop()
        val skewed = SyncServer(backend, store, pairing, clock = { System.currentTimeMillis() + 3_600_000 })
        val port = skewed.start(0..0, "127.0.0.1")
        try {
            val ep = PhoneEndpoint("127.0.0.1", port, Transport.MANUAL)
            val code = pairing.open()
            PhoneClient(ep, me).use { c ->
                c.info()
                val phone = c.pair(code, "?")
                assertEquals(2, c.sessions(phone).size)
            }
        } finally { skewed.stop() }
    }

    @Test fun adbDevicesOutputParses() {
        val out = """
            * daemon not running; starting now at tcp:5037
            * daemon started successfully
            List of devices attached
            emulator-5554          device product:sdk_gphone64_x86_64 model:sdk_gphone64_x86_64 device:emu64xa transport_id:1
            R58N12ABCDE            unauthorized usb:1-1 transport_id:2
        """.trimIndent()
        val d = Adb.parseDevices(out)
        assertEquals(2, d.size)
        assertTrue(d[0].ready); assertEquals("sdk gphone64 x86 64", d[0].displayName)
        assertFalse(d[1].ready); assertEquals("unauthorized", d[1].state)
    }
}
