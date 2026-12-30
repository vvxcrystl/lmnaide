package dev.lmnaide.calendar.ui.main

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import dev.lmnaide.calendar.data.CalendarEntity
import dev.lmnaide.calendar.data.CalendarRepository
import dev.lmnaide.calendar.data.CalendarView
import dev.lmnaide.calendar.data.SettingsRepository
import dev.lmnaide.calendar.data.TaskListEntity
import dev.lmnaide.calendar.domain.EditScope
import dev.lmnaide.calendar.domain.EventIndex
import dev.lmnaide.calendar.domain.Occurrence
import dev.lmnaide.calendar.domain.TaskListFilter
import dev.lmnaide.calendar.ui.common.appViewModelFactory
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flowOn
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime

class MainViewModel(
    private val repository: CalendarRepository,
    private val settingsRepository: SettingsRepository,
) : ViewModel() {
    val settings = settingsRepository.settings

    val calendars: StateFlow<List<CalendarEntity>> = repository.calendars
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val taskLists: StateFlow<List<TaskListEntity>> = repository.taskLists
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _selectedTaskList = MutableStateFlow<TaskListFilter>(TaskListFilter.All)
    val selectedTaskList: StateFlow<TaskListFilter> = _selectedTaskList.asStateFlow()

    val index: StateFlow<EventIndex> =
        combine(repository.events, repository.calendars, settingsRepository.settings.map { it.showTasks }.distinctUntilChanged()) { events, calendars, showTasks ->
            EventIndex(events, calendars, showTasks)
        }
        .flowOn(Dispatchers.Default)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), EventIndex.Empty)

    private val _selectedDate = MutableStateFlow(LocalDate.now())
    val selectedDate: StateFlow<LocalDate> = _selectedDate.asStateFlow()

    fun selectDate(date: LocalDate) {
        _selectedDate.value = date
    }

    fun selectTaskList(filter: TaskListFilter) {
        _selectedTaskList.value = filter
    }

    fun createTaskList(name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            val order = (taskLists.value.maxOfOrNull { it.sortOrder } ?: -1) + 1
            val id = repository.saveTaskList(TaskListEntity(name = trimmed, sortOrder = order))
            _selectedTaskList.value = TaskListFilter.Custom(id)
        }
    }

    fun renameTaskList(list: TaskListEntity, name: String) {
        val trimmed = name.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            repository.saveTaskList(list.copy(name = trimmed))
        }
    }

    fun deleteTaskList(list: TaskListEntity) {
        viewModelScope.launch {
            repository.deleteTaskList(list)
            if (_selectedTaskList.value == TaskListFilter.Custom(list.id)) {
                _selectedTaskList.value = TaskListFilter.Default
            }
        }
    }

    fun setView(view: CalendarView) = settingsRepository.update { it.copy(view = view) }

    fun toggleCalendar(calendar: CalendarEntity) {
        viewModelScope.launch { repository.saveCalendar(calendar.copy(visible = !calendar.visible)) }
    }

    fun toggleTasks() = settingsRepository.update { it.copy(showTasks = !it.showTasks) }

    fun setTaskCompleted(occurrence: Occurrence, done: Boolean) {
        viewModelScope.launch { repository.setCompleted(occurrence.event.id, occurrence.startDate, done) }
    }

    /** Moves an occurrence to [start] and reports the moved event, or null if it no longer exists. */
    fun moveEvent(occurrence: Occurrence, start: LocalDateTime, scope: EditScope?, onMoved: (CalendarRepository.MovedEvent?) -> Unit) {
        viewModelScope.launch { onMoved(repository.moveOccurrence(occurrence, start, scope)) }
    }

    fun undoMove(moved: CalendarRepository.MovedEvent, onConflict: () -> Unit) {
        viewModelScope.launch { if (!moved.undo()) onConflict() }
    }

    companion object {
        val Factory = appViewModelFactory { container, _ ->
            MainViewModel(container.repository, container.settings)
        }
    }
}
