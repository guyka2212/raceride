package com.raceride.desktop.data.sync

import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream

/** One line of `adb devices -l`. [state] is "device" when usable, "unauthorized" before the user allows debugging. */
data class AdbDevice(val serial: String, val state: String, val model: String?) {
    val ready: Boolean get() = state == "device"
    val displayName: String get() = model?.replace('_', ' ') ?: serial
}

/** Runs the Android Debug Bridge. All calls block; use Dispatchers.IO. */
class Adb(val executable: File) {
    class AdbException(message: String) : Exception(message)

    fun version(): String = run("version").lineSequence().firstOrNull().orEmpty()

    fun devices(): List<AdbDevice> = parseDevices(run("devices", "-l"))

    /** Forwards a free local port to [remotePort] on the phone. Returns the local port. */
    fun forward(serial: String, remotePort: Int): Int {
        val out = run("-s", serial, "forward", "tcp:0", "tcp:$remotePort").trim()
        return out.lineSequence().mapNotNull { it.trim().toIntOrNull() }.firstOrNull()
            ?: throw AdbException("adb forward gave no port: $out")
    }

    fun removeForward(serial: String, localPort: Int) {
        runCatching { run("-s", serial, "forward", "--remove", "tcp:$localPort") }
    }

    @Volatile private var serverStarted = false

    /**
     * Starts the adb server with its output discarded. Starting it as a side effect of another command
     * would let the long-lived server inherit our output pipe, and reading that pipe would never end.
     */
    private fun ensureServer() {
        if (serverStarted) return
        val p = ProcessBuilder(executable.path, "start-server")
            .redirectOutput(ProcessBuilder.Redirect.DISCARD).redirectError(ProcessBuilder.Redirect.DISCARD).start()
        if (!p.waitFor(20, TimeUnit.SECONDS)) { p.destroyForcibly(); throw AdbException("adb server did not start") }
        serverStarted = true
    }

    private fun run(vararg args: String, timeoutS: Long = 10): String {
        if (args.firstOrNull() != "version") ensureServer()
        val p = ProcessBuilder(listOf(executable.path) + args).redirectErrorStream(true).start()
        val reader = java.util.concurrent.CompletableFuture.supplyAsync { p.inputStream.bufferedReader().readText() }
        if (!p.waitFor(timeoutS, TimeUnit.SECONDS)) { p.destroyForcibly(); throw AdbException("adb timed out") }
        val out = runCatching { reader.get(2, TimeUnit.SECONDS) }.getOrDefault("")
        if (p.exitValue() != 0) { serverStarted = false; throw AdbException(out.trim().ifEmpty { "adb failed (${p.exitValue()})" }) }
        return out
    }

    companion object {
        internal fun parseDevices(out: String): List<AdbDevice> = out.lineSequence()
            .map { it.trim() }
            .filter { it.isNotEmpty() && !it.startsWith("List of devices") && !it.startsWith("*") }
            .mapNotNull { line ->
                val parts = line.split(Regex("\\s+"))
                if (parts.size < 2) return@mapNotNull null
                val model = parts.drop(2).firstOrNull { it.startsWith("model:") }?.removePrefix("model:")
                AdbDevice(parts[0], parts[1], model)
            }.toList()
    }
}

/**
 * Finds adb: the user's own (PATH, ANDROID_HOME, ANDROID_SDK_ROOT, the default Android SDK folder), or a copy
 * of Google's platform-tools that the user agreed to download into the app's cache.
 */
class AdbLocator(private val downloadedTools: File) {
    private val windows = System.getProperty("os.name").lowercase().startsWith("windows")
    private val exeName = if (windows) "adb.exe" else "adb"

    fun find(): File? = candidates().firstOrNull { it.isFile && it.canExecute() }

    val downloadedAdb: File get() = File(downloadedTools, exeName)

    private fun candidates(): Sequence<File> = sequence {
        System.getenv("PATH")?.split(File.pathSeparator)?.forEach { yield(File(it, exeName)) }
        for (env in listOf("ANDROID_HOME", "ANDROID_SDK_ROOT")) System.getenv(env)?.let { yield(File(it, "platform-tools/$exeName")) }
        val home = System.getProperty("user.home")
        if (windows) System.getenv("LOCALAPPDATA")?.let { yield(File(it, "Android/Sdk/platform-tools/$exeName")) }
        else {
            yield(File(home, "Android/Sdk/platform-tools/$exeName"))
            yield(File(home, "Library/Android/sdk/platform-tools/$exeName"))
            yield(File("/opt/android-sdk/platform-tools/$exeName")) // Arch's android-sdk-platform-tools package
        }
        yield(downloadedAdb)
    }
}

/**
 * Downloads Google's official platform-tools (about 7 MB) into the app cache. Only called after the user
 * clicks "Download" in the USB help, which names the source.
 */
class PlatformToolsDownloader(private val target: File) {
    val url: String = run {
        val os = System.getProperty("os.name").lowercase()
        val name = when {
            os.startsWith("windows") -> "windows"
            os.contains("mac") -> "darwin"
            else -> "linux"
        }
        "https://dl.google.com/android/repository/platform-tools-latest-$name.zip"
    }

    /** Downloads and unpacks; [onProgress] gets a 0..1 fraction (or -1 when the size is unknown). */
    fun download(onProgress: (Float) -> Unit): File {
        val client = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(15)).followRedirects(HttpClient.Redirect.NORMAL).build()
        val resp = client.send(HttpRequest.newBuilder(URI.create(url)).header("User-Agent", "RaceRide-Desktop").GET().build(), HttpResponse.BodyHandlers.ofInputStream())
        if (resp.statusCode() != 200) { resp.body().close(); throw java.io.IOException("Download failed (HTTP ${resp.statusCode()})") }
        val total = resp.headers().firstValueAsLong("Content-Length").orElse(-1)
        val tmp = File(target.parentFile, "platform-tools.zip.part").apply { parentFile.mkdirs() }
        resp.body().use { input ->
            tmp.outputStream().use { out ->
                val buf = ByteArray(64 * 1024)
                var done = 0L
                while (true) {
                    val n = input.read(buf); if (n < 0) break
                    out.write(buf, 0, n); done += n
                    onProgress(if (total > 0) done.toFloat() / total else -1f)
                }
            }
        }
        val staging = File(target.parentFile, "platform-tools.staging").apply { deleteRecursively(); mkdirs() }
        ZipInputStream(tmp.inputStream().buffered()).use { zip ->
            while (true) {
                val e = zip.nextEntry ?: break
                // The archive holds one top folder "platform-tools/"; strip it and refuse paths that escape.
                val rel = e.name.substringAfter('/', "")
                if (rel.isEmpty()) continue
                val out = File(staging, rel).canonicalFile
                if (!out.path.startsWith(staging.canonicalPath + File.separator)) continue
                if (e.isDirectory) { out.mkdirs(); continue }
                out.parentFile.mkdirs()
                out.outputStream().use { zip.copyTo(it) }
                if (!System.getProperty("os.name").lowercase().startsWith("windows")) out.setExecutable(true)
            }
        }
        tmp.delete()
        target.deleteRecursively()
        if (!staging.renameTo(target)) throw java.io.IOException("Could not install platform-tools into $target")
        return target
    }
}
