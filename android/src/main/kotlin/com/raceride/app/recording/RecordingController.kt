package com.raceride.app.recording

import android.content.Context
import androidx.core.content.ContextCompat
import com.raceride.app.domain.RecordingConfig
import com.raceride.app.domain.RecordingState
import com.raceride.app.domain.VehicleType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow

/** Process-wide entry point for the UI. The work happens in [RecordingService]. */
class RecordingController(private val context: Context) {
    private val _state = MutableStateFlow<RecordingState>(RecordingState.Idle)
    val state: StateFlow<RecordingState> = _state.asStateFlow()

    internal fun update(s: RecordingState) { _state.value = s }

    fun start(config: RecordingConfig) {
        if (_state.value.isActive) return
        _state.value = RecordingState.Calibrating(VehicleType.fromRrdf(config.type), 0f, true, "Starting sensors…")
        ContextCompat.startForegroundService(context, RecordingService.startIntent(context, config))
    }

    fun stop() {
        if (_state.value is RecordingState.Recording) _state.value = RecordingState.Stopping
        context.startService(RecordingService.actionIntent(context, RecordingService.ACTION_STOP))
    }

    fun marker() = context.startService(RecordingService.actionIntent(context, RecordingService.ACTION_MARKER))

    /** Start/finish line across the track where the phone is now. */
    fun setLineHere() = context.startService(RecordingService.actionIntent(context, RecordingService.ACTION_SET_LINE))

    /** Dismisses the Finished / Failed result. */
    fun acknowledge() {
        val s = _state.value
        if (s is RecordingState.Finished || s is RecordingState.Failed) _state.value = RecordingState.Idle
    }
}
