package com.raceride.desktop.domain

import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.raceride.shared.analysis.SessionAnalysis
import com.raceride.shared.analysis.timing.TimingLines
import com.raceride.shared.format.SessionEditor
import com.raceride.shared.format.SessionSummary
import com.raceride.shared.format.Timing
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

enum class LineTool { START_FINISH, SECTOR }

/**
 * Laps, corners and jumps of an open session, and the timing lines they depend on. Lines can be
 * placed on the map and are kept in memory until [save] appends them to the file as a metadata patch.
 */
class AnalysisController(private val s: LoadedSession, private val scope: CoroutineScope, private val onSaved: () -> Unit = {}) {
    val session: LoadedSession get() = s

    var analysis by mutableStateOf<SessionAnalysis?>(null)
        private set
    var timing by mutableStateOf(s.meta.timing)
        private set
    /** Lines changed since the file was opened or last saved. */
    var dirty by mutableStateOf(false)
        private set
    var tool by mutableStateOf<LineTool?>(null)
    var message by mutableStateOf<String?>(null)
    var summary by mutableStateOf(s.summary)
        private set

    private var savedTiming = s.meta.timing
    private var job: Job? = null

    init { recompute() }

    private fun recompute() {
        job?.cancel()
        val t = timing
        job = scope.launch {
            analysis = withContext(Dispatchers.Default) { SessionAnalysis.of(s.rrdf, s.timeline, t) }
            analysis?.let { a ->
                if (a.hasTiming && a.detection.laps.isEmpty()) message = "No complete lap: a lap needs two crossings of this line. If you went round more than once, put the line across the track where every lap passes."
                else if (a.detection.reversed) message = "The line was crossed the other way round; it was turned to match."
            }
        }
    }

    /** Places the active tool's line across the track at timeline index [idx], square to the direction of travel. */
    fun placeAt(idx: Int) {
        val t = tool ?: return
        val line = lineAt(idx) ?: run { message = "No GPS position there."; return }
        timing = when (t) {
            LineTool.START_FINISH -> timing.copy(startFinish = line)
            LineTool.SECTOR -> timing.copy(sectors = timing.sectors + line)
        }
        tool = null
        changed()
    }

    fun toggle(t: LineTool) { tool = if (tool == t) null else t; message = null }

    fun removeLastSector() { if (timing.sectors.isNotEmpty()) { timing = timing.copy(sectors = timing.sectors.dropLast(1)); changed() } }

    fun clear() { timing = Timing(); changed() }

    fun revert() { timing = savedTiming; tool = null; changed(); dirty = false }

    private fun changed() { dirty = true; message = null; recompute() }

    /** Appends the lines and the re-timed summary to the file. The recorded data is not touched. */
    fun save() {
        val a = analysis ?: return
        scope.launch {
            val newSummary: SessionSummary = a.applyTo(summary, s.isKarting)
            val result = withContext(Dispatchers.IO) { runCatching { SessionEditor.setTiming(s.file, a.timing, newSummary) } }
            result.onSuccess {
                savedTiming = a.timing; timing = a.timing; summary = newSummary; dirty = false
                message = "Saved to ${s.file.name}"
                onSaved()
            }.onFailure { message = "Could not save: ${it.message}" }
        }
    }

    private fun lineAt(idx: Int): com.raceride.shared.format.TimingLine? {
        val tl = s.timeline
        if (idx !in 0 until tl.size || tl.lat[idx].isNaN()) return null
        // Direction of travel from points a few metres before and after.
        fun valid(i: Int) = i in 0 until tl.size && !tl.lat[i].isNaN() && !tl.lon[i].isNaN()
        var a = idx; var b = idx
        while (valid(a - 1) && tl.distanceM[idx] - tl.distanceM[a - 1] < 6) a--
        while (valid(b + 1) && tl.distanceM[b + 1] - tl.distanceM[idx] < 6) b++
        if (a == b) return null
        val bearing = TimingLines.bearingDeg(tl.lat[a], tl.lon[a], tl.lat[b], tl.lon[b])
        return TimingLines.across(tl.lat[idx], tl.lon[idx], bearing, if (s.isKarting) 20.0 else 30.0)
    }
}
