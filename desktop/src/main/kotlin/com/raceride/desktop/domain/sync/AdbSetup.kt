package com.raceride.desktop.domain.sync

import com.raceride.desktop.data.sync.PlatformToolsDownloader
import com.raceride.desktop.data.sync.UsbDiscovery
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

sealed interface AdbDownloadState {
    data object Idle : AdbDownloadState
    /** [fraction] is 0..1, or negative when the size is unknown. */
    data class Running(val fraction: Float) : AdbDownloadState
    data object Done : AdbDownloadState
    data class Failed(val message: String) : AdbDownloadState
}

/** Downloads Google's platform-tools when the user asks for it (USB needs adb). */
class AdbSetup(private val scope: CoroutineScope, private val downloader: PlatformToolsDownloader, private val usb: UsbDiscovery) {
    private val _state = MutableStateFlow<AdbDownloadState>(AdbDownloadState.Idle)
    val state: StateFlow<AdbDownloadState> = _state
    val sourceUrl: String get() = downloader.url

    fun download() {
        if (_state.value is AdbDownloadState.Running) return
        _state.value = AdbDownloadState.Running(0f)
        scope.launch {
            val r = withContext(Dispatchers.IO) { runCatching { downloader.download { _state.value = AdbDownloadState.Running(it) } } }
            _state.value = r.fold({ usb.relocate(); AdbDownloadState.Done }, { AdbDownloadState.Failed(it.message ?: "Download failed") })
        }
    }
}
