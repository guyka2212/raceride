package com.raceride.app.ui.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raceride.app.sync.ActivityItem
import com.raceride.app.sync.ServerState
import com.raceride.app.sync.SyncManager
import com.raceride.shared.sync.server.PairingManager
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn

/** A paired computer as the Sync screen lists it. */
data class ComputerRow(val clientId: String, val name: String, val pairedAtMs: Long, val lastSeenMs: Long)

class SyncViewModel(private val manager: SyncManager) : ViewModel() {
    val server: StateFlow<ServerState> = manager.server
    val pairing: StateFlow<PairingManager.State> = manager.pairing
    val activity: StateFlow<List<ActivityItem>> = manager.activity
    val allowDelete: StateFlow<Boolean> = manager.allowDelete
    val keepOn: StateFlow<Boolean> = manager.keepOn
    val deviceName: String get() = manager.deviceName

    val computers: StateFlow<List<ComputerRow>> = manager.store.clients
        .map { list -> list.map { ComputerRow(it.clientId, it.clientName, it.pairedAtMs, it.lastSeenMs) }.sortedByDescending { it.lastSeenMs } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    /** Ticks once a second for the code countdown. */
    val now: StateFlow<Long> = flow { while (true) { emit(System.currentTimeMillis()); delay(1_000) } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(1_000), System.currentTimeMillis())

    /** The screen holds the server while it is visible (started / stopped by its lifecycle). */
    fun onVisible() = manager.acquire(SyncManager.HOLDER_SCREEN)
    fun onHidden() = manager.release(SyncManager.HOLDER_SCREEN)

    fun showCode() = manager.showPairingCode()
    fun hideCode() = manager.hidePairingCode()
    fun remove(clientId: String) = manager.removeComputer(clientId)
    fun setAllowDelete(on: Boolean) = manager.setAllowDelete(on)
    fun setKeepOn(on: Boolean) = manager.setKeepOn(on)

    override fun onCleared() {
        manager.release(SyncManager.HOLDER_SCREEN)
    }
}
