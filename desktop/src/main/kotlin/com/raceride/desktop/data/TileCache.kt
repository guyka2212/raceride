package com.raceride.desktop.data

import androidx.compose.ui.graphics.ImageBitmap
import androidx.compose.ui.graphics.toComposeImageBitmap
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import org.jetbrains.skia.Image
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.ConcurrentHashMap

data class TileKey(val z: Int, val x: Int, val y: Int)

/**
 * OpenStreetMap raster tiles with a disk cache. Follows the OSM tile usage policy: an identifying
 * User-Agent, at most 2 parallel downloads, and tiles are cached (reused for 30 days) instead of refetched.
 * After a network failure it stops trying for a minute, so offline use does not hammer the network stack.
 */
class TileCache(private val dir: File) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(5)).followRedirects(HttpClient.Redirect.NORMAL).build()
    private val permits = Semaphore(2)
    private val memory = object : LinkedHashMap<TileKey, ImageBitmap>(256, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<TileKey, ImageBitmap>?) = size > 400
    }
    private val inFlight = ConcurrentHashMap.newKeySet<TileKey>()
    @Volatile private var offlineUntilMs = 0L

    /** Bumped whenever a tile arrives, so the map knows to redraw. */
    private val _version = MutableStateFlow(0)
    val version: StateFlow<Int> = _version

    private val _offline = MutableStateFlow(false)
    val offline: StateFlow<Boolean> = _offline

    /** Returns the tile if it is ready; otherwise starts loading it and returns null. */
    fun get(key: TileKey): ImageBitmap? {
        synchronized(memory) { memory[key]?.let { return it } }
        if (inFlight.add(key)) scope.launch { try { load(key) } finally { inFlight.remove(key) } }
        return null
    }

    private suspend fun load(key: TileKey) {
        val file = File(dir, "${key.z}/${key.x}/${key.y}.png")
        val fresh = file.isFile && System.currentTimeMillis() - file.lastModified() < MAX_AGE_MS
        val bytes = when {
            fresh -> file.readBytes()
            System.currentTimeMillis() < offlineUntilMs -> if (file.isFile) file.readBytes() else return
            else -> download(key)?.also { b ->
                file.parentFile.mkdirs()
                runCatching { file.writeBytes(b) }
            } ?: (if (file.isFile) file.readBytes() else return)
        }
        val img = runCatching { Image.makeFromEncoded(bytes).toComposeImageBitmap() }.getOrNull() ?: return
        synchronized(memory) { memory[key] = img }
        _version.value++
    }

    private suspend fun download(key: TileKey): ByteArray? = permits.withPermit {
        try {
            val req = HttpRequest.newBuilder(URI("https://tile.openstreetmap.org/${key.z}/${key.x}/${key.y}.png"))
                .header("User-Agent", USER_AGENT)
                .timeout(Duration.ofSeconds(10))
                .GET().build()
            val res = http.send(req, HttpResponse.BodyHandlers.ofByteArray())
            if (res.statusCode() == 200) { _offline.value = false; res.body() } else null
        } catch (e: Exception) {
            offlineUntilMs = System.currentTimeMillis() + 60_000
            _offline.value = true
            null
        }
    }

    companion object {
        private const val MAX_AGE_MS = 30L * 24 * 3600 * 1000
        private const val USER_AGENT = "RaceRide-Desktop/0.1 (session replay viewer)"
    }
}
