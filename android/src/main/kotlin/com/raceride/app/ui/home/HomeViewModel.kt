package com.raceride.app.ui.home

import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raceride.app.BuildConfig
import com.raceride.app.data.prefs.AppPrefs
import com.raceride.app.data.repo.SessionRepository
import com.raceride.app.data.storage.SimulatorImporter
import com.raceride.app.domain.RecordingConfig
import com.raceride.app.domain.SessionInfo
import com.raceride.app.domain.VehicleType
import com.raceride.app.recording.RecordingController
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

class HomeViewModel(
    private val prefs: AppPrefs,
    private val repository: SessionRepository,
    private val controller: RecordingController,
    private val importer: SimulatorImporter,
) : ViewModel() {
    val state = controller.state
    val recent: StateFlow<List<SessionInfo>> = repository.observeSessions().map { it.take(3) }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val simulatorAsset = MutableStateFlow(if (BuildConfig.DEBUG) prefs.simulatorAsset else null)

    init {
        viewModelScope.launch { repository.finalizeOrphans(isRecording = controller.state.value.isActive) }
    }

    val lastType get() = prefs.lastType
    fun lastTrack(t: VehicleType) = prefs.lastTrack(t)
    fun lastVehicle(t: VehicleType) = prefs.lastVehicle(t)

    fun setSimulator(asset: String?) {
        prefs.simulatorAsset = asset
        simulatorAsset.value = asset
    }

    /** Message about the last simulator import (or its error). */
    val simulatorNote = MutableStateFlow<String?>(null)

    /** Simulator sources: the bundled samples plus the last imported file, if any. */
    val simulatorSources: List<String> get() = SIMULATOR_ASSETS + listOfNotNull(simulatorAsset.value?.takeIf { it.startsWith(SimulatorImporter.FILE_PREFIX) })

    fun importSimulatorFile(uri: Uri) = viewModelScope.launch {
        runCatching { importer.import(uri) }
            .onSuccess { setSimulator(it.source); simulatorNote.value = it.note }
            .onFailure { simulatorNote.value = "Could not use this file: ${it.message}" }
    }

    fun start(type: VehicleType, track: String, vehicle: String) {
        prefs.rememberSetup(type, track, vehicle)
        controller.start(RecordingConfig(type.rrdfType, track, vehicle, simulatorAsset.value))
    }

    companion object {
        val SIMULATOR_ASSETS = listOf("karting_3min.rrdf", "dirtbike_3min.rrdf")
    }
}
