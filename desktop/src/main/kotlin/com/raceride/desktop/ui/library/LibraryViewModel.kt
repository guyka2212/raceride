package com.raceride.desktop.ui.library

import com.raceride.desktop.data.LibraryRepository
import com.raceride.desktop.domain.LibraryEntry
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.io.File

enum class TypeFilter(val label: String) { ALL("All"), KARTING("Karting"), DIRTBIKE("Dirt bike") }

enum class SortColumn { DATE, SESSION, DURATION, DISTANCE, TOP_SPEED }

data class Sort(val column: SortColumn = SortColumn.DATE, val descending: Boolean = true)

data class LibraryUi(
    val rows: List<LibraryEntry> = emptyList(),
    val totalCount: Int = 0,
    val problems: List<com.raceride.desktop.data.LibraryProblem> = emptyList(),
    val loading: Boolean = true,
    val filter: TypeFilter = TypeFilter.ALL,
    val query: String = "",
    val sort: Sort = Sort(),
)

class LibraryViewModel(private val repo: LibraryRepository, private val scope: CoroutineScope) {
    private val filter = MutableStateFlow(TypeFilter.ALL)
    private val query = MutableStateFlow("")
    private val sort = MutableStateFlow(Sort())

    /** One-line feedback after an action (import result, delete failure). */
    val message = MutableStateFlow<String?>(null)
    /** Every session in the library, unfiltered (the phone tab uses it to show what is already downloaded). */
    val libraryState = repo.state

    val ui: StateFlow<LibraryUi> = combine(repo.state, filter, query, sort) { st, f, q, s ->
        val rows = st.entries
            .filter { f == TypeFilter.ALL || (f == TypeFilter.KARTING) == it.isKarting }
            .filter { q.isBlank() || listOfNotNull(it.trackName, it.vehicleName, it.title).any { s2 -> s2.contains(q, ignoreCase = true) } }
            .let { sortRows(it, s) }
        LibraryUi(rows, st.entries.size, st.problems, st.loading, f, q, s)
    }.stateIn(scope, SharingStarted.Eagerly, LibraryUi())

    val folder: File get() = repo.folder
    val canMoveToTrash: Boolean get() = repo.canMoveToTrash

    fun refresh() { scope.launch { repo.refresh() } }
    fun setFilter(f: TypeFilter) { filter.value = f }
    fun setQuery(q: String) { query.value = q }

    fun sortBy(c: SortColumn) {
        val cur = sort.value
        sort.value = if (cur.column == c) cur.copy(descending = !cur.descending) else Sort(c, descending = c != SortColumn.SESSION)
    }

    fun import(files: List<File>) {
        if (files.isEmpty()) return
        scope.launch {
            val r = repo.import(files)
            message.value = buildString {
                append("Added ${r.added} session${if (r.added == 1) "" else "s"}")
                if (r.alreadyThere > 0) append(" · ${r.alreadyThere} already in the library")
                if (r.failed.isNotEmpty()) append(" · could not read: ${r.failed.joinToString { it.fileName }}")
            }
        }
    }

    fun addSamples() { scope.launch { repo.addSampleSessions() } }

    fun delete(entry: LibraryEntry) {
        scope.launch {
            if (!repo.delete(entry)) message.value = "Could not delete ${File(entry.path).name}"
        }
    }

    private fun sortRows(rows: List<LibraryEntry>, s: Sort): List<LibraryEntry> {
        val cmp: Comparator<LibraryEntry> = when (s.column) {
            SortColumn.DATE -> compareBy { it.start?.toInstant() }
            SortColumn.SESSION -> compareBy(String.CASE_INSENSITIVE_ORDER) { it.displayName }
            SortColumn.DURATION -> compareBy { it.durationNs }
            SortColumn.DISTANCE -> compareBy { it.distanceM ?: 0.0 }
            SortColumn.TOP_SPEED -> compareBy { it.maxSpeedMps ?: 0.0 }
        }
        return rows.sortedWith(if (s.descending) cmp.reversed() else cmp)
    }
}
