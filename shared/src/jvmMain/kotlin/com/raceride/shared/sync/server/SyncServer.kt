package com.raceride.shared.sync.server

import com.raceride.shared.sync.DeletedDto
import com.raceride.shared.sync.ErrorDto
import com.raceride.shared.sync.FileInfoDto
import com.raceride.shared.sync.HelloDto
import com.raceride.shared.sync.InfoDto
import com.raceride.shared.sync.PairFinishRequest
import com.raceride.shared.sync.PairStartRequest
import com.raceride.shared.sync.SessionListDto
import com.raceride.shared.sync.SyncProtocol
import com.raceride.shared.sync.crypto.Hex
import com.raceride.shared.sync.crypto.NonceCache
import com.raceride.shared.sync.crypto.PairKeys
import com.raceride.shared.sync.crypto.RequestAuth
import com.raceride.shared.sync.crypto.SealedFrames
import com.raceride.shared.sync.crypto.SealingOutputStream
import com.raceride.shared.sync.crypto.SyncRandom
import io.ktor.http.ContentType
import io.ktor.http.HttpStatusCode
import io.ktor.server.application.ApplicationCall
import io.ktor.server.cio.CIO
import io.ktor.server.engine.EmbeddedServer
import io.ktor.server.engine.embeddedServer
import io.ktor.server.request.receiveText
import io.ktor.server.request.uri
import io.ktor.server.response.header
import io.ktor.server.response.respondOutputStream
import io.ktor.server.response.respondText
import io.ktor.server.routing.delete
import io.ktor.server.routing.get
import io.ktor.server.routing.post
import io.ktor.server.routing.routing
import kotlinx.coroutines.runBlocking
import kotlinx.serialization.KSerializer
import kotlinx.serialization.SerializationException
import java.io.File
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * The phone's sync server (docs/SYNC_PROTOCOL.md). Shared by the Android app and the fake-phone
 * dev tool, so both speak exactly the same protocol.
 */
class SyncServer(
    private val backend: PhoneBackend,
    private val store: PairingStore,
    val pairing: PairingManager,
    private val listener: SyncListener? = null,
    private val clock: () -> Long = System::currentTimeMillis,
) {
    private var server: EmbeddedServer<*, *>? = null
    private val nonces = NonceCache()
    private val hashes = ConcurrentHashMap<String, Triple<Long, Long, String>>()

    /** Port the server listens on, or null when stopped. */
    @Volatile var port: Int? = null
        private set

    /**
     * Starts on the first free port of [ports] (all interfaces). Port 0 picks any free port (tests).
     * Throws [java.io.IOException] if none is free.
     */
    @Synchronized
    fun start(ports: IntRange = SyncProtocol.FIRST_PORT..SyncProtocol.LAST_PORT, host: String = "0.0.0.0"): Int {
        port?.let { return it }
        var last: Exception? = null
        for (p in ports) {
            val s = embeddedServer(CIO, port = p, host = host) { routing { routes() } }
            try {
                s.start(wait = false)
                val actual = runBlocking { s.engine.resolvedConnectors().first().port }
                server = s
                port = actual
                return actual
            } catch (e: Exception) {
                last = e
                runCatching { s.stop(0, 0) }
            }
        }
        throw java.io.IOException("No free port in $ports", last)
    }

    @Synchronized
    fun stop() {
        server?.stop(200, 1000)
        server = null
        port = null
    }

    private fun io.ktor.server.routing.Routing.routes() {
        get("/v1/info") {
            call.respondJson(InfoDto.serializer(), InfoDto(
                SyncProtocol.VERSION, backend.deviceId, backend.deviceName, backend.appVersion,
                pairing.isOpen, backend.allowDelete, clock(),
            ))
        }

        post("/v1/pair/start") {
            val req = call.receiveJson(PairStartRequest.serializer()) ?: return@post
            call.respondOutcome(pairing.start(req), com.raceride.shared.sync.PairStartResponse.serializer())
        }

        post("/v1/pair/finish") {
            val req = call.receiveJson(PairFinishRequest.serializer()) ?: return@post
            val out = when (val o = pairing.finish(req)) {
                is PairOutcome.Ok -> PairOutcome.Ok(o.value.copy(deviceName = backend.deviceName))
                is PairOutcome.Fail -> o
            }
            call.respondOutcome(out, com.raceride.shared.sync.PairFinishResponse.serializer())
        }

        get("/v1/hello") {
            val a = call.authenticate() ?: return@get
            call.respondSealed(a, HelloDto.serializer(), HelloDto(backend.deviceId, backend.deviceName, a.client.clientName))
        }

        get("/v1/sessions") {
            val a = call.authenticate() ?: return@get
            listener?.onListed(a.client)
            call.respondSealed(a, SessionListDto.serializer(), SessionListDto(backend.sessions()))
        }

        get("/v1/sessions/{id}") {
            val a = call.authenticate() ?: return@get
            val id = call.parameters["id"].orEmpty()
            val f = backend.fileFor(id) ?: return@get call.respondError(HttpStatusCode.NotFound, ErrorDto.NOT_FOUND, "No such session")
            if (backend.isRecording(id)) return@get call.respondError(HttpStatusCode.Conflict, ErrorDto.RECORDING, "Still recording")
            val size = f.length()
            val modified = f.lastModified()
            call.respondSealed(a, FileInfoDto.serializer(), FileInfoDto(id, size, sha256Of(f, size, modified), modified))
        }

        get("/v1/sessions/{id}/file") {
            val a = call.authenticate() ?: return@get
            val id = call.parameters["id"].orEmpty()
            val f = backend.fileFor(id) ?: return@get call.respondError(HttpStatusCode.NotFound, ErrorDto.NOT_FOUND, "No such session")
            if (backend.isRecording(id)) return@get call.respondError(HttpStatusCode.Conflict, ErrorDto.RECORDING, "Still recording")
            val size = f.length()
            val expected = call.request.queryParameters["size"]?.toLongOrNull()
            val offset = call.request.queryParameters["offset"]?.toLongOrNull() ?: 0L
            if (expected != null && expected != size) return@get call.respondError(HttpStatusCode.Conflict, ErrorDto.CHANGED, "The file changed on the phone")
            if (offset < 0 || offset > size) return@get call.respondError(HttpStatusCode.BadRequest, ErrorDto.BAD_REQUEST, "Bad offset")
            listener?.onDownloadStarted(a.client, id, offset)
            call.sealedStream(a) { out ->
                RandomAccessFile(f, "r").use { raf ->
                    raf.seek(offset)
                    val buf = ByteArray(SealedFrames.MAX_FRAME)
                    var left = size - offset
                    while (left > 0) {
                        val n = raf.read(buf, 0, minOf(buf.size.toLong(), left).toInt())
                        if (n < 0) break
                        out.write(buf, 0, n)
                        left -= n
                    }
                }
            }
            listener?.onDownloadFinished(a.client, id, size - offset)
        }

        delete("/v1/sessions/{id}") {
            val a = call.authenticate() ?: return@delete
            val id = call.parameters["id"].orEmpty()
            if (!backend.allowDelete) return@delete call.respondError(HttpStatusCode.Forbidden, ErrorDto.DELETE_DISABLED, "Deleting from computers is turned off on the phone")
            if (backend.fileFor(id) == null) return@delete call.respondError(HttpStatusCode.NotFound, ErrorDto.NOT_FOUND, "No such session")
            if (backend.isRecording(id)) return@delete call.respondError(HttpStatusCode.Conflict, ErrorDto.RECORDING, "Still recording")
            val ok = backend.delete(id)
            if (ok) listener?.onDeleted(a.client, id)
            call.respondSealed(a, DeletedDto.serializer(), DeletedDto(ok))
        }
    }

    private class Authed(val client: PairedClient, val keys: PairKeys, val nonce: ByteArray)

    private suspend fun ApplicationCall.authenticate(): Authed? {
        val h = request.headers
        val clientId = h[RequestAuth.HEADER_CLIENT]
        val time = h[RequestAuth.HEADER_TIME]?.toLongOrNull()
        val nonce = h[RequestAuth.HEADER_NONCE]
        val sig = h[RequestAuth.HEADER_SIG]
        if (clientId == null || time == null || nonce == null || sig == null || nonce.length != 32) {
            respondError(HttpStatusCode.Unauthorized, ErrorDto.BAD_SIGNATURE, "Missing authentication"); return null
        }
        val client = store.find(clientId)
        if (client == null) {
            listener?.onRejected("Request from an unpaired computer")
            respondError(HttpStatusCode.Unauthorized, ErrorDto.UNKNOWN_CLIENT, "This computer is not paired with the phone"); return null
        }
        val keys = PairKeys(client.masterKey)
        val expected = RequestAuth.signature(keys.authKey, request.local.method.value, request.uri, time, nonce)
        if (!RequestAuth.signatureMatches(expected, sig)) {
            listener?.onRejected("Bad signature from ${client.clientName}")
            respondError(HttpStatusCode.Unauthorized, ErrorDto.BAD_SIGNATURE, "Bad signature"); return null
        }
        val now = clock()
        if (abs(now - time) > RequestAuth.MAX_SKEW_MS || !nonces.useOnce(nonce, now)) {
            respondError(HttpStatusCode.Unauthorized, ErrorDto.STALE_REQUEST, "Request expired or replayed"); return null
        }
        val raw = runCatching { Hex.decode(nonce) }.getOrNull() ?: run {
            respondError(HttpStatusCode.Unauthorized, ErrorDto.BAD_SIGNATURE, "Bad nonce"); return null
        }
        if (now - client.lastSeenMs > 60_000) store.save(PairedClient(client.clientId, client.clientName, client.masterKey, client.pairedAtMs, now))
        return Authed(client, keys, raw)
    }

    private suspend fun <T> ApplicationCall.respondSealed(a: Authed, serializer: KSerializer<T>, value: T) {
        val bytes = SyncProtocol.json.encodeToString(serializer, value).toByteArray()
        sealedStream(a) { it.write(bytes) }
    }

    private suspend fun ApplicationCall.sealedStream(a: Authed, body: (java.io.OutputStream) -> Unit) {
        val iv = SyncRandom.bytes(SealedFrames.IV_PREFIX_BYTES)
        response.header(SealedFrames.HEADER_IV, Hex.encode(iv))
        respondOutputStream(ContentType.parse(SealedFrames.CONTENT_TYPE), HttpStatusCode.OK) {
            val sealed = SealingOutputStream(this, a.keys.encKey, a.nonce, iv)
            body(sealed)
            sealed.close()
        }
    }

    private fun sha256Of(f: File, size: Long, modified: Long): String {
        hashes[f.path]?.let { (s, m, h) -> if (s == size && m == modified) return h }
        val h = f.inputStream().use { com.raceride.shared.sync.crypto.sha256Hex(it) }
        hashes[f.path] = Triple(size, modified, h)
        return h
    }

    private suspend fun <T> ApplicationCall.receiveJson(serializer: KSerializer<T>): T? = try {
        SyncProtocol.json.decodeFromString(serializer, receiveText())
    } catch (e: SerializationException) {
        respondError(HttpStatusCode.BadRequest, ErrorDto.BAD_REQUEST, "Invalid request body"); null
    } catch (e: IllegalArgumentException) {
        respondError(HttpStatusCode.BadRequest, ErrorDto.BAD_REQUEST, "Invalid request body"); null
    }

    private suspend fun <T> ApplicationCall.respondOutcome(o: PairOutcome<T>, serializer: KSerializer<T>) = when (o) {
        is PairOutcome.Ok -> respondJson(serializer, o.value)
        is PairOutcome.Fail -> respondText(SyncProtocol.json.encodeToString(ErrorDto.serializer(), o.error), ContentType.Application.Json, HttpStatusCode.fromValue(o.status))
    }

    private suspend fun <T> ApplicationCall.respondJson(serializer: KSerializer<T>, value: T) =
        respondText(SyncProtocol.json.encodeToString(serializer, value), ContentType.Application.Json)

    private suspend fun ApplicationCall.respondError(status: HttpStatusCode, code: String, message: String) =
        respondText(SyncProtocol.json.encodeToString(ErrorDto.serializer(), ErrorDto(code, message)), ContentType.Application.Json, status)
}
