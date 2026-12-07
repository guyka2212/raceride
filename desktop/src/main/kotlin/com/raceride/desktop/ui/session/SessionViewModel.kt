package com.raceride.desktop.ui.session

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.raceride.desktop.data.SessionReader
import com.raceride.desktop.domain.AnalysisController
import com.raceride.desktop.domain.LoadedSession
import com.raceride.desktop.domain.PlaybackController
import com.raceride.desktop.ui.charts.ChartWindow
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File

sealed interface SessionLoad {
    data object Loading : SessionLoad
    data class Failed(val message: String) : SessionLoad
    class Ready(
        val session: LoadedSession, val playback: PlaybackController, val window: ChartWindow, val analysis: AnalysisController,
    ) : SessionLoad
}

enum class SessionTab { REPLAY, SUMMARY }

/** [onFileChanged]: the file was edited (timing lines saved), so the library should re-read it. */
class SessionViewModel(val file: File, scope: CoroutineScope, val onFileChanged: () -> Unit = {}) {
    var load by mutableStateOf<SessionLoad>(SessionLoad.Loading)
        private set
    var tab by mutableStateOf(SessionTab.REPLAY)

    /** Time under the mouse on a chart; the map and gauges show it while set, without moving playback. */
    var previewNs by mutableStateOf<Long?>(null)

    init {
        scope.launch {
            load = try {
                val s = withContext(Dispatchers.Default) { SessionReader.load(file) }
                val tl = s.timeline
                SessionLoad.Ready(s, PlaybackController(tl.startNs, tl.endNs), ChartWindow(tl.startNs, tl.endNs), AnalysisController(s, scope, onFileChanged))
            } catch (e: Exception) {
                SessionLoad.Failed("${file.name}: ${e.message ?: e::class.simpleName}")
            }
        }
    }

    /** What the map, gauges and g-g diagram show: the hovered moment, else the playback position. */
    fun displayNs(p: PlaybackController): Long = previewNs ?: p.positionNs
}
