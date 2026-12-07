package com.raceride.app.ui.record

import androidx.lifecycle.ViewModel
import com.raceride.app.data.prefs.AppPrefs
import com.raceride.app.recording.RecordingController
import kotlinx.coroutines.flow.MutableStateFlow

class RecordingViewModel(private val controller: RecordingController, private val prefs: AppPrefs) : ViewModel() {
    val state = controller.state
    val keepScreenOn = MutableStateFlow(prefs.keepScreenOn)

    fun stop() = controller.stop()
    fun marker() = controller.marker()
    fun setLineHere() = controller.setLineHere()
    fun acknowledge() = controller.acknowledge()
    fun toggleKeepScreenOn() { prefs.keepScreenOn = !prefs.keepScreenOn; keepScreenOn.value = prefs.keepScreenOn }
}
