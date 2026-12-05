package com.raceride.app.ui.history

import android.content.Intent
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.raceride.app.data.repo.SessionRepository
import com.raceride.app.domain.SessionInfo
import com.raceride.app.domain.VehicleType
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

enum class SortBy(val label: String) { DATE("Date"), TOP_SPEED("Top speed"), DURATION("Duration") }

class HistoryViewModel(private val repository: SessionRepository) : ViewModel() {
    val query = MutableStateFlow("")
    val filter = MutableStateFlow<VehicleType?>(null)
    val sort = MutableStateFlow(SortBy.DATE)
    val message = MutableStateFlow<String?>(null)

    val sessions: StateFlow<List<SessionInfo>> = combine(repository.observeSessions(), query, filter, sort) { all, q, f, s ->
        all.asSequence()
            .filter { f == null || it.type == f }
            .filter { q.isBlank() || listOfNotNull(it.trackName, it.title, it.vehicleName).any { n -> n.contains(q.trim(), ignoreCase = true) } }
            .sortedWith(when (s) {
                SortBy.DATE -> compareByDescending { it.startEpochMs }
                SortBy.TOP_SPEED -> compareByDescending { it.maxSpeedMps ?: 0.0 }
                SortBy.DURATION -> compareByDescending { it.durationNs }
            })
            .toList()
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    init { viewModelScope.launch { repository.refresh() } }

    fun rename(id: String, title: String) = viewModelScope.launch {
        runCatching { repository.rename(id, title) }.onFailure { message.value = "Rename failed: ${it.message}" }
    }

    fun delete(id: String) = viewModelScope.launch { repository.delete(id) }

    suspend fun shareIntent(id: String): Intent? = repository.shareIntent(id)
}
