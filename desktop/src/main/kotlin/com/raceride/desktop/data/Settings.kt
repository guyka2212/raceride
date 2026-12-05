package com.raceride.desktop.data

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json
import java.io.File

@Serializable
data class Settings(
    /** Absolute path of the session library folder; null = [AppDirs.defaultLibrary]. */
    val libraryPath: String? = null,
    /** Download OpenStreetMap tiles for the map background. Off = plain line plot, no network use. */
    val onlineMapTiles: Boolean = true,
)

class SettingsStore(private val dirs: AppDirs) {
    private val json = Json { ignoreUnknownKeys = true; prettyPrint = true; encodeDefaults = true }

    var current: Settings = load()
        private set

    val libraryDir: File get() = current.libraryPath?.let(::File) ?: dirs.defaultLibrary

    fun update(change: (Settings) -> Settings) {
        current = change(current)
        runCatching {
            dirs.settingsFile.parentFile.mkdirs()
            AtomicFiles.writeText(dirs.settingsFile, json.encodeToString(Settings.serializer(), current))
        }
    }

    private fun load(): Settings = runCatching {
        json.decodeFromString(Settings.serializer(), dirs.settingsFile.readText())
    }.getOrDefault(Settings())
}

/** Write to a temp file then rename, so a crash never leaves a half-written settings or index file. */
object AtomicFiles {
    fun writeText(target: File, text: String) {
        val tmp = File(target.parentFile, target.name + ".tmp")
        tmp.writeText(text)
        java.nio.file.Files.move(
            tmp.toPath(), target.toPath(),
            java.nio.file.StandardCopyOption.REPLACE_EXISTING, java.nio.file.StandardCopyOption.ATOMIC_MOVE,
        )
    }
}
