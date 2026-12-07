package com.raceride.desktop.data.sync

import com.raceride.shared.sync.DeletedDto
import com.raceride.shared.sync.ErrorDto
import com.raceride.shared.sync.FileInfoDto
import com.raceride.shared.sync.HelloDto
import com.raceride.shared.sync.InfoDto
import com.raceride.shared.sync.PairFinishRequest
import com.raceride.shared.sync.PairFinishResponse
import com.raceride.shared.sync.PairStartRequest
import com.raceride.shared.sync.PairStartResponse
import com.raceride.shared.sync.PhoneSession
import com.raceride.shared.sync.SessionListDto
import com.raceride.shared.sync.SyncProtocol
import com.raceride.shared.sync.crypto.Hex
import com.raceride.shared.sync.crypto.OpeningInputStream
import com.raceride.shared.sync.crypto.PairKeys
import com.raceride.shared.sync.crypto.RequestAuth
import com.raceride.shared.sync.crypto.SealedFrames
import com.raceride.shared.sync.crypto.SrpClientSession
import com.raceride.shared.sync.crypto.SrpGroup
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import java.io.File
import java.io.IOException
import java.io.InputStream
import java.io.RandomAccessFile
import java.net.ConnectException
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.net.http.HttpTimeoutException
import java.time.Duration

enum class Transport(val label: String) { WIFI("Wi-Fi"), USB("USB"), MANUAL("Network") }

/** Where a phone's sync server can be reached. For USB this is a local adb forward. */
data class PhoneEndpoint(val host: String, val port: Int, val transport: Transport) {
    val baseUrl: String get() = "http://${if (':' in host) "[$host]" else host}:$port"
}

/**
 * A failed sync call. [code] is the protocol's error code (ErrorDto), or "network" when the phone could
 * not be reached, or "protocol" when its answer made no sense.
 */
class SyncException(val code: String, message: String, val status: Int = 0, val attemptsLeft: Int? = null, cause: Throwable? = null) :
    IOException(message, cause) {
    val isNetwork: Boolean get() = code == NETWORK
    companion object {
        const val NETWORK = "network"
        const val PROTOCOL = "protocol"
        const val INTEGRITY = "integrity"
    }
}

/**
 * Talks to one phone over the sync protocol (docs/SYNC_PROTOCOL.md). Blocking: call from Dispatchers.IO.
 * The same client works for Wi-Fi and USB; only the [endpoint] differs.
 */
class PhoneClient(val endpoint: PhoneEndpoint, private val identity: ClientIdentity) : AutoCloseable {
    private val http = HttpClient.newBuilder()
        .connectTimeout(Duration.ofSeconds(4))
        .version(HttpClient.Version.HTTP_1_1)
        .build()

    /** Phone clock minus ours, learned from /v1/info, so request timestamps match the phone's clock. */
    @Volatile private var clockOffsetMs = 0L

    // ---------------------------------------------------------------- unauthenticated

    fun info(): InfoDto {
        val sent = System.currentTimeMillis()
        val resp = send(HttpRequest.newBuilder(uri("/v1/info")).timeout(Duration.ofSeconds(5)).GET().build())
        val info = decode(InfoDto.serializer(), resp.body().readAllBytes().decodeToString())
        val rtt = System.currentTimeMillis() - sent
        clockOffsetMs = info.serverTimeMs - (sent + rtt / 2)
        if (info.protocol != SyncProtocol.VERSION) {
            throw SyncException(SyncException.PROTOCOL, "The phone uses sync protocol ${info.protocol}; this app speaks ${SyncProtocol.VERSION}. Update both apps.")
        }
        return info
    }

    /**
     * Pairs with the 6-digit [code] shown on the phone (SRP-6a). Returns the phone to store.
     * Throws [SyncException] with code wrong_code (+ attemptsLeft), locked or pairing_closed.
     */
    fun pair(code: String, deviceName: String): PairedPhone {
        val start = postJson("/v1/pair/start", PairStartRequest.serializer(), PairStartRequest(identity.clientId, identity.clientName), PairStartResponse.serializer())
        val salt = runCatching { Hex.decode(start.salt) }.getOrElse { throw protocol("bad salt") }
        val b = start.b.toBigIntegerOrNull(16) ?: throw protocol("bad B")
        val srp = try {
            SrpClientSession(SrpGroup.RFC5054_2048, salt, SyncProtocol.SRP_IDENTITY, code, b)
        } catch (e: IllegalArgumentException) {
            throw protocol("invalid pairing values from the phone")
        }
        val finish = postJson(
            "/v1/pair/finish", PairFinishRequest.serializer(),
            PairFinishRequest(start.pairingId, srp.publicA.toString(16), srp.m1.toString(16)), PairFinishResponse.serializer(),
        )
        val m2 = finish.m2.toBigIntegerOrNull(16) ?: throw protocol("bad M2")
        if (!srp.verifyServer(m2)) throw SyncException(SyncException.INTEGRITY, "The phone could not prove it knows the code. Pairing cancelled.")
        val master = PairKeys.masterFromPairing(srp.sessionKey, finish.deviceId, identity.clientId)
        return PairedPhone.of(finish.deviceId, finish.deviceName.ifBlank { deviceName }, master, System.currentTimeMillis())
            .copy(lastHost = endpoint.host.takeIf { endpoint.transport != Transport.USB }, lastPort = endpoint.port.takeIf { endpoint.transport != Transport.USB })
    }

    // ---------------------------------------------------------------- authenticated

    /** Cheap authenticated check. The heartbeat passes a short [timeout] so a vanished phone is noticed fast. */
    fun hello(phone: PairedPhone, timeout: Duration = REQUEST_TIMEOUT): HelloDto =
        getSealed(phone, "/v1/hello", HelloDto.serializer(), timeout)

    fun sessions(phone: PairedPhone): List<PhoneSession> = getSealed(phone, "/v1/sessions", SessionListDto.serializer()).sessions

    fun fileInfo(phone: PairedPhone, sessionId: String): FileInfoDto =
        getSealed(phone, "/v1/sessions/${enc(sessionId)}", FileInfoDto.serializer())

    fun delete(phone: PairedPhone, sessionId: String): Boolean {
        val path = "/v1/sessions/${enc(sessionId)}"
        val keys = PairKeys(phone.masterKey)
        val signed = sign(keys, "DELETE", path)
        val resp = send(request(path, signed).DELETE().timeout(Duration.ofSeconds(15)).build())
        return decode(DeletedDto.serializer(), open(resp, keys, signed).use { it.readAllBytes() }.decodeToString()).deleted
    }

    /**
     * Downloads (or resumes) a file into [part]. Bytes already in [part] are kept: the request asks for
     * the rest. [onProgress] gets the total bytes on disk. Returns when the file is complete; the caller
     * checks the hash. [cancelled] is polled between buffers.
     */
    fun download(
        phone: PairedPhone,
        info: FileInfoDto,
        part: File,
        onProgress: (Long) -> Unit,
        cancelled: () -> Boolean,
    ) {
        part.parentFile.mkdirs()
        var have = if (part.exists()) part.length() else 0L
        if (have > info.sizeBytes) { part.delete(); have = 0 }
        if (have == info.sizeBytes) { onProgress(have); return }
        val path = "/v1/sessions/${enc(info.sessionId)}/file?offset=$have&size=${info.sizeBytes}"
        val keys = PairKeys(phone.masterKey)
        val signed = sign(keys, "GET", path)
        val resp = send(request(path, signed).GET().build())
        open(resp, keys, signed).use { input ->
            // HttpClient has no read timeout for streamed bodies: if no byte arrives for STALL_MS
            // (Wi-Fi gone, cable pulled), close the stream so the blocked read fails and we can resume later.
            val lastByteAt = java.util.concurrent.atomic.AtomicLong(System.currentTimeMillis())
            val watchdog = java.util.Timer("download-watchdog", true)
            watchdog.schedule(object : java.util.TimerTask() {
                override fun run() {
                    if (System.currentTimeMillis() - lastByteAt.get() > STALL_MS || cancelled()) runCatching { input.close() }
                }
            }, 1000, 1000)
            try {
                RandomAccessFile(part, "rw").use { raf ->
                    raf.seek(have)
                    val buf = ByteArray(64 * 1024)
                    var lastReport = 0L
                    while (true) {
                        if (cancelled()) throw java.util.concurrent.CancellationException("Download cancelled")
                        val n = try { input.read(buf) } catch (e: SyncException) { throw e } catch (e: IOException) {
                            if (cancelled()) throw java.util.concurrent.CancellationException("Download cancelled")
                            throw network(e)
                        }
                        if (n < 0) break
                        lastByteAt.set(System.currentTimeMillis())
                        raf.write(buf, 0, n)
                        have += n
                        if (have - lastReport >= 256 * 1024) { onProgress(have); lastReport = have }
                    }
                    raf.fd.sync()
                }
            } finally {
                watchdog.cancel()
            }
        }
        onProgress(have)
        if (have != info.sizeBytes) throw SyncException(SyncException.INTEGRITY, "Got $have of ${info.sizeBytes} bytes")
    }

    // ---------------------------------------------------------------- plumbing

    private fun <T> getSealed(phone: PairedPhone, path: String, serializer: KSerializer<T>, timeout: Duration = REQUEST_TIMEOUT): T {
        val keys = PairKeys(phone.masterKey)
        val signed = sign(keys, "GET", path)
        val resp = send(request(path, signed).GET().timeout(timeout).build())
        val text = try { open(resp, keys, signed).use { it.readAllBytes() }.decodeToString() } catch (e: SyncException) { throw e } catch (e: IOException) { throw network(e) }
        return decode(serializer, text)
    }

    private fun sign(keys: PairKeys, method: String, path: String) =
        RequestAuth.sign(identity.clientId, keys.authKey, method, path, System.currentTimeMillis() + clockOffsetMs)

    private fun request(path: String, signed: RequestAuth.Signed): HttpRequest.Builder {
        val b = HttpRequest.newBuilder(uri(path))
        for ((k, v) in signed.headers) b.header(k, v)
        return b
    }

    /** Checks the response is sealed for this request and returns the decrypting stream. */
    private fun open(resp: HttpResponse<InputStream>, keys: PairKeys, signed: RequestAuth.Signed): InputStream {
        val iv = resp.headers().firstValue(SealedFrames.HEADER_IV).orElse(null)
            ?.let { runCatching { Hex.decode(it) }.getOrNull() }
            ?.takeIf { it.size == SealedFrames.IV_PREFIX_BYTES }
        if (iv == null || !resp.headers().firstValue("Content-Type").orElse("").startsWith(SealedFrames.CONTENT_TYPE)) {
            resp.body().close()
            throw protocol("unsealed response")
        }
        return OpeningInputStream(resp.body(), keys.encKey, iv, signed.nonce)
    }

    private fun <Req, Res> postJson(path: String, reqSer: KSerializer<Req>, body: Req, resSer: KSerializer<Res>): Res {
        val req = HttpRequest.newBuilder(uri(path)).timeout(Duration.ofSeconds(20))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(SyncProtocol.json.encodeToString(reqSer, body)))
            .build()
        return decode(resSer, send(req).body().readAllBytes().decodeToString())
    }

    /** Sends and maps failures: connection problems → network, 4xx/5xx → the phone's error code. */
    private fun send(req: HttpRequest): HttpResponse<InputStream> {
        val resp = try {
            http.send(req, HttpResponse.BodyHandlers.ofInputStream())
        } catch (e: ConnectException) {
            throw network(e)
        } catch (e: HttpTimeoutException) {
            throw network(e)
        } catch (e: IOException) {
            throw network(e)
        } catch (e: InterruptedException) {
            Thread.currentThread().interrupt()
            throw network(e)
        }
        if (resp.statusCode() in 200..299) return resp
        val text = resp.body().use { runCatching { it.readAllBytes().decodeToString() }.getOrDefault("") }
        val err = runCatching { SyncProtocol.json.decodeFromString(ErrorDto.serializer(), text) }.getOrNull()
        throw SyncException(err?.error ?: SyncException.PROTOCOL, err?.message?.ifBlank { null } ?: "HTTP ${resp.statusCode()}", resp.statusCode(), err?.attemptsLeft)
    }

    private fun <T> decode(serializer: KSerializer<T>, text: String): T = try {
        SyncProtocol.json.decodeFromString(serializer, text)
    } catch (e: SerializationException) {
        throw protocol("unexpected answer")
    } catch (e: IllegalArgumentException) {
        throw protocol("unexpected answer")
    }

    /** Releases the HTTP client's threads and connections. */
    override fun close() = http.close()

    companion object {
        const val STALL_MS = 20_000L
        val REQUEST_TIMEOUT: Duration = Duration.ofSeconds(20)
    }

    private fun uri(path: String) = URI.create(endpoint.baseUrl + path)
    private fun enc(s: String) = java.net.URLEncoder.encode(s, Charsets.UTF_8).replace("+", "%20")
    private fun protocol(what: String) = SyncException(SyncException.PROTOCOL, "The phone sent an invalid answer ($what).")
    private fun network(e: Throwable) = SyncException(SyncException.NETWORK, "Could not reach the phone at ${endpoint.host}:${endpoint.port}.", cause = e)
}
