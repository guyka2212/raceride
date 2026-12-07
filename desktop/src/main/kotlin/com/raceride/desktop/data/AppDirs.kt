package com.raceride.desktop.data

import java.io.File

/**
 * Where the app keeps things, following each OS's conventions:
 * - Windows: settings in %APPDATA%\RaceRide, caches in %LOCALAPPDATA%\RaceRide
 * - Linux: $XDG_CONFIG_HOME/raceride, $XDG_CACHE_HOME/raceride (defaults ~/.config, ~/.cache)
 * The session library is a normal visible folder (Documents/RaceRide by default), so files are easy to back up.
 */
class AppDirs(
    val config: File,
    val cache: File,
    val defaultLibrary: File,
) {
    val settingsFile get() = File(config, "settings.json")
    val libraryIndex get() = File(cache, "library-index.json")
    val tiles get() = File(cache, "tiles")
    val pairedPhones get() = File(config, "paired-phones.json")
    val downloads get() = File(cache, "downloads")
    val platformTools get() = File(cache, "platform-tools")

    companion object {
        fun forCurrentOs(): AppDirs {
            // Development/testing: -Draceride.dir=<folder> keeps settings, cache and library in one place.
            System.getProperty("raceride.dir")?.let { root ->
                val r = File(root)
                return AppDirs(File(r, "config"), File(r, "cache"), File(r, "library"))
            }
            val home = File(System.getProperty("user.home"))
            val windows = System.getProperty("os.name").lowercase().startsWith("windows")
            val docs = File(home, "Documents").takeIf { it.isDirectory } ?: home
            return if (windows) {
                val appData = System.getenv("APPDATA")?.let(::File) ?: File(home, "AppData/Roaming")
                val local = System.getenv("LOCALAPPDATA")?.let(::File) ?: File(home, "AppData/Local")
                AppDirs(File(appData, "RaceRide"), File(local, "RaceRide/cache"), File(docs, "RaceRide"))
            } else {
                val config = System.getenv("XDG_CONFIG_HOME")?.let(::File) ?: File(home, ".config")
                val cache = System.getenv("XDG_CACHE_HOME")?.let(::File) ?: File(home, ".cache")
                AppDirs(File(config, "raceride"), File(cache, "raceride"), File(docs, "RaceRide"))
            }
        }
    }
}
