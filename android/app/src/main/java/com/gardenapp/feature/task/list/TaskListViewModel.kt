package com.gardenapp.feature.task.list

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gardenapp.core.model.Task
import com.gardenapp.core.network.NetworkResult
import com.gardenapp.feature.task.TaskRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.launch
import java.time.LocalDate
import javax.inject.Inject

enum class TaskViewMode { List, Calendar }

data class TaskListUiState(
    val tasks: List<Task> = emptyList(),
    val mode: TaskViewMode = TaskViewMode.List,
    val isLoading: Boolean = false,
    val error: String? = null,
    val busyIds: Set<Int> = emptySet(),
    val justCompleted: Task? = null,   // offered for undo
    val showCompleted: Boolean = false,
    val selectedDay: String? = null,
    val currentMonthYear: Pair<Int, Int> = run {
        val now = LocalDate.now()
        now.monthValue to now.year
    },
)

@HiltViewModel
class TaskListViewModel @Inject constructor(
    private val repository: TaskRepository,
) : ViewModel() {

    private val _uiState = MutableStateFlow(TaskListUiState(isLoading = true))
    val uiState: StateFlow<TaskListUiState> = _uiState

    init {
        viewModelScope.launch {
            repository.tasks.collectLatest { tasks ->
                _uiState.value = _uiState.value.copy(tasks = tasks)
            }
        }
    }

    fun refresh() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            val result = repository.refresh()
            if (result is NetworkResult.Error) {
                _uiState.value = _uiState.value.copy(error = result.message)
            }
            _uiState.value = _uiState.value.copy(isLoading = false)
        }
    }

    fun toggleMode() {
        _uiState.value = _uiState.value.copy(
            mode = if (_uiState.value.mode == TaskViewMode.List) TaskViewMode.Calendar else TaskViewMode.List,
        )
    }

    fun toggleShowCompleted() {
        _uiState.value = _uiState.value.copy(showCompleted = !_uiState.value.showCompleted)
    }

    /** Completes an open task and reopens a completed one. */
    fun toggleComplete(id: Int) {
        // A double tap would reverse itself.
        if (id in _uiState.value.busyIds) return
        val task = _uiState.value.tasks.find { it.id == id } ?: return
        _uiState.value = _uiState.value.copy(busyIds = _uiState.value.busyIds + id, justCompleted = null)
        viewModelScope.launch {
            val result = repository.setCompleted(task, !task.completed)
            _uiState.value = _uiState.value.copy(
                busyIds = _uiState.value.busyIds - id,
                error = (result as? NetworkResult.Error)?.message ?: _uiState.value.error,
                justCompleted = (result as? NetworkResult.Success)?.data?.takeIf { it.completed },
            )
        }
    }

    fun dismissCompleted(shown: Task) {
        // Another one may have replaced it meanwhile.
        if (_uiState.value.justCompleted === shown) _uiState.value = _uiState.value.copy(justCompleted = null)
    }

    fun deleteTask(id: Int) {
        viewModelScope.launch {
            val result = repository.deleteTask(id)
            if (result is NetworkResult.Error) {
                _uiState.value = _uiState.value.copy(error = result.message)
            }
        }
    }

    fun selectDay(dateStr: String?) {
        _uiState.value = _uiState.value.copy(selectedDay = dateStr)
    }

    fun prevMonth() {
        val (month, year) = _uiState.value.currentMonthYear
        val newMonth = if (month == 1) 12 else month - 1
        val newYear = if (month == 1) year - 1 else year
        _uiState.value = _uiState.value.copy(currentMonthYear = newMonth to newYear)
    }

    fun nextMonth() {
        val (month, year) = _uiState.value.currentMonthYear
        val newMonth = if (month == 12) 1 else month + 1
        val newYear = if (month == 12) year + 1 else year
        _uiState.value = _uiState.value.copy(currentMonthYear = newMonth to newYear)
    }

    fun dismissError() { _uiState.value = _uiState.value.copy(error = null) }
}
