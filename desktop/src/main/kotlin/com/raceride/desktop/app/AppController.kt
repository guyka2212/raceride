package com.raceride.desktop.app

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.raceride.desktop.data.AppDirs
import com.raceride.desktop.data.LibraryRepository
import com.raceride.desktop.data.SettingsStore
import com.raceride.desktop.data.TileCache
import com.raceride.desktop.data.sync.AdbLocator
import com.raceride.desktop.data.sync.ClientIdentity
import com.raceride.desktop.data.sync.MdnsDiscovery
import com.raceride.desktop.data.sync.PairedPhonesStore
import com.raceride.desktop.data.sync.PlatformToolsDownloader
import com.raceride.desktop.data.sync.UsbDiscovery
import com.raceride.desktop.domain.sync.AdbSetup
import com.raceride.desktop.domain.sync.ConnectionManager
import com.raceride.desktop.domain.sync.PhoneSync
import com.raceride.desktop.ui.library.LibraryViewModel
import com.raceride.desktop.ui.session.SessionLoad
import com.raceride.desktop.ui.session.SessionViewModel
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.launch
import java.awt.Desktop
import java.awt.FileDialog
import java.awt.Frame
import java.io.File

sealed interface Screen {
    data object Library : Screen
    class Session(val vm: SessionViewModel) : Screen
}

/** App-wide wiring and navigation. One instance per window. */
class AppController(private val scope: CoroutineScope, dirs: AppDirs = AppDirs.forCurrentOs()) {
    val settings = SettingsStore(dirs)
    val library = LibraryRepository(dirs, settings)
    val libraryVm = LibraryViewModel(library, scope)
    private val tileCache = TileCache(dirs.tiles)

    // Phone connection (Wi-Fi + USB) and sync.
    private val identity = ClientIdentity(settings.clientId, ClientIdentity.hostName())
    private val usb = UsbDiscovery(AdbLocator(dirs.platformTools), identity)
    val connection = ConnectionManager(scope, identity, PairedPhonesStore(dirs.pairedPhones), MdnsDiscovery(), usb)
    val phoneSync = PhoneSync(scope, connection, library, dirs.downloads)
    val adbSetup = AdbSetup(scope, PlatformToolsDownloader(dirs.platformTools), usb)
    var showConnectDialog by mutableStateOf(false)

    var screen by mutableStateOf<Screen>(Screen.Library)
        private set
    var onlineTiles by mutableStateOf(settings.current.onlineMapTiles)
        private set

    /** Tile source for the map, or null when online tiles are switched off. */
    val tiles: TileCache? get() = tileCache.takeIf { onlineTiles }

    init {
        scope.launch { library.refresh() }
        connection.start()
    }

    /** Stops discovery cleanly (says goodbye on mDNS, removes adb forwards). */
    fun shutdown() = connection.stop()

    fun open(file: File) {
        (screen as? Screen.Session)?.let { pausePlayback(it) }
        screen = Screen.Session(SessionViewModel(file, scope, onFileChanged = { libraryVm.refresh() }))
    }

    fun back() {
        (screen as? Screen.Session)?.let { pausePlayback(it) }
        screen = Screen.Library
    }

    fun changeOnlineTiles(on: Boolean) {
        onlineTiles = on
        settings.update { it.copy(onlineMapTiles = on) }
    }

    fun isInLibrary(file: File) = library.isInLibrary(file)

    fun addToLibrary(file: File) = libraryVm.import(listOf(file))

    fun chooseAndOpen(parent: Frame?) { chooseFiles(parent, "Open session", multiple = false).firstOrNull()?.let(::open) }

    fun chooseAndImport(parent: Frame?) = libraryVm.import(chooseFiles(parent, "Import sessions into the library", multiple = true))

    fun showLibraryFolder() {
        val dir = library.folder.apply { mkdirs() }
        runCatching { Desktop.getDesktop().open(dir) }
            .onFailure { libraryVm.message.value = "Library folder: ${dir.path}" }
    }

    /** Files dropped on the window: imported on the library screen, opened while viewing a session. */
    fun onDrop(files: List<File>) {
        val rrdf = files.filter { it.isFile && it.name.endsWith(".rrdf", ignoreCase = true) }
        if (rrdf.isEmpty()) { libraryVm.message.value = "Only .rrdf files can be opened."; return }
        if (screen is Screen.Library) libraryVm.import(rrdf) else open(rrdf.first())
    }

    private fun pausePlayback(s: Screen.Session) { (s.vm.load as? SessionLoad.Ready)?.playback?.pause() }

    private fun chooseFiles(parent: Frame?, title: String, multiple: Boolean): List<File> {
        val d = FileDialog(parent, title, FileDialog.LOAD).apply {
            isMultipleMode = multiple
            setFilenameFilter { _, name -> name.endsWith(".rrdf", ignoreCase = true) }
            file = "*.rrdf" // the filter above is ignored by the Windows dialog; this pattern is not
            isVisible = true
        }
        return d.files.orEmpty().toList()
    }
}
