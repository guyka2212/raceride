package com.raceride.app.ui.history.detail

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raceride.app.data.repo.SessionRepository
import com.raceride.app.data.tracks.TrackStore
import com.raceride.shared.analysis.Bands
import com.raceride.shared.analysis.Distribution
import com.raceride.shared.analysis.SessionAnalysis
import com.raceride.shared.analysis.SessionStats
import com.raceride.shared.analysis.SessionTimeline
import com.raceride.shared.analysis.timing.TimingLines
import com.raceride.shared.format.RrdfFile
import com.raceride.shared.format.SessionSummary
import com.raceride.shared.format.SessionType
import com.raceride.shared.format.Timing
import com.raceride.shared.format.TimingLine
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

/** Everything the detail screen shows; the heavy parts are computed once, off the main thread. */
class DetailData(
    val file: RrdfFile,
    val timeline: SessionTimeline,
    val summary: SessionSummary,
    val speedBands: Bands,
    val leanBands: Bands?,
) {
    val isKarting: Boolean get() = file.metadata.type == SessionType.KARTING
    val maxSpeedMps: Double = timeline.speedMps.maxOfOrNull { if (it.isNaN()) 0f else it }?.toDouble() ?: 0.0
}

enum class LineTool { START_FINISH, SECTOR }

data class DetailUi(
    val loading: Boolean = true,
    val data: DetailData? = null,
    val analysis: SessionAnalysis? = null,
    val timing: Timing = Timing(),
    val tool: LineTool? = null,
    val dirty: Boolean = false,
    val message: String? = null,
)

class SessionDetailViewModel(
    private val id: String,
    private val repository: SessionRepository,
    private val tracks: TrackStore,
) : ViewModel() {
    private val _ui = MutableStateFlow(DetailUi())
    val ui: StateFlow<DetailUi> = _ui.asStateFlow()
    private var savedTiming = Timing()
    private var job: Job? = null

    init {
        viewModelScope.launch {
            val data = withContext(Dispatchers.Default) {
                val f = repository.load(id) ?: return@withContext null
                val tl = SessionTimeline.from(f)
                val summary = f.metadata.summary?.takeIf { it.distanceM != null } ?: SessionStats.fromFile(f)
                DetailData(f, tl, summary, Distribution.speedBands(tl),
                    if (tl.hasAttitude && f.metadata.type == SessionType.DIRTBIKE) Distribution.leanBands(tl) else null)
            }
            savedTiming = data?.file?.metadata?.timing ?: Timing()
            _ui.update { it.copy(loading = false, data = data, timing = savedTiming) }
            if (data != null) recompute()
        }
    }

    private fun recompute() {
        val d = _ui.value.data ?: return
        val t = _ui.value.timing
        job?.cancel()
        job = viewModelScope.launch {
            val a = withContext(Dispatchers.Default) { SessionAnalysis.of(d.file, d.timeline, t) }
            val msg = when {
                a.hasTiming && a.detection.laps.isEmpty() -> "No complete lap: a lap needs two crossings of this line. If you went round more than once, put the line across the track where every lap passes."
                a.detection.reversed -> "The line was crossed the other way round; it was turned to match."
                else -> _ui.value.message
            }
            _ui.update { it.copy(analysis = a, message = msg) }
        }
    }

    fun toggleTool(t: LineTool) = _ui.update { it.copy(tool = if (it.tool == t) null else t, message = null) }

    /** Places the active line across the driving line at timeline index [idx]. */
    fun placeAt(idx: Int) {
        val s = _ui.value
        val tool = s.tool ?: return
        val d = s.data ?: return
        val line = lineAt(d, idx) ?: return
        val timing = when (tool) {
            LineTool.START_FINISH -> s.timing.copy(startFinish = line)
            LineTool.SECTOR -> s.timing.copy(sectors = s.timing.sectors + line)
        }
        _ui.update { it.copy(timing = timing, tool = null, dirty = true, message = null) }
        recompute()
    }

    fun removeLastSector() {
        val t = _ui.value.timing
        if (t.sectors.isEmpty()) return
        _ui.update { it.copy(timing = t.copy(sectors = t.sectors.dropLast(1)), dirty = true) }
        recompute()
    }

    fun clearLines() { _ui.update { it.copy(timing = Timing(), dirty = true, tool = null) }; recompute() }

    fun revert() { _ui.update { it.copy(timing = savedTiming, dirty = false, tool = null, message = null) }; recompute() }

    /** Saves the lines into the file and as a saved track (reused by the next recording here). */
    fun save() {
        val s = _ui.value
        val a = s.analysis ?: return
        val d = s.data ?: return
        viewModelScope.launch {
            val summary = a.applyTo(d.summary, d.isKarting)
            runCatching {
                repository.saveTiming(id, a.timing, summary)
                if (a.timing.startFinish != null) withContext(Dispatchers.IO) { tracks.save(d.file.metadata.track.name, a.timing) }
            }.onSuccess {
                savedTiming = a.timing
                _ui.update { it.copy(timing = a.timing, dirty = false, message = "Saved. The lines are reused next time you record here.") }
            }.onFailure { e -> _ui.update { it.copy(message = "Could not save: ${e.message}") } }
        }
    }

    private fun lineAt(d: DetailData, idx: Int): TimingLine? {
        val tl = d.timeline
        fun valid(i: Int) = i in 0 until tl.size && !tl.lat[i].isNaN() && !tl.lon[i].isNaN()
        if (!valid(idx)) return null
        var a = idx; var b = idx
        while (valid(a - 1) && tl.distanceM[idx] - tl.distanceM[a - 1] < 6) a--
        while (valid(b + 1) && tl.distanceM[b + 1] - tl.distanceM[idx] < 6) b++
        if (a == b) return null
        val bearing = TimingLines.bearingDeg(tl.lat[a], tl.lon[a], tl.lat[b], tl.lon[b])
        return TimingLines.across(tl.lat[idx], tl.lon[idx], bearing, if (d.isKarting) 20.0 else 30.0)
    }
}
