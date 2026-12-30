package com.gardenapp.feature.task

import com.gardenapp.core.database.dao.TaskDao
import com.gardenapp.core.database.entities.PendingChangeEntity
import com.gardenapp.core.database.entities.toEntity
import com.gardenapp.core.database.entities.toTask
import com.gardenapp.core.model.Task
import com.gardenapp.core.network.ApiService
import com.gardenapp.core.network.NetworkResult
import com.gardenapp.core.network.toNetworkError
import com.gardenapp.core.offline.Outbox
import com.gardenapp.core.offline.isUnsent
import com.gardenapp.core.offline.newTask
import com.gardenapp.core.offline.newTaskChange
import com.gardenapp.core.offline.newTasks
import com.gardenapp.core.offline.taskChange
import com.gardenapp.core.offline.with
import com.gardenapp.core.offline.withTask
import com.gardenapp.core.util.DateUtil
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import java.time.LocalDate
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class TaskRepository @Inject constructor(
    private val api: ApiService,
    private val taskDao: TaskDao,
    private val outbox: Outbox,
) {
    val tasks: Flow<List<Task>> =
        taskDao.getAllTasks().combine(outbox.waiting) { list, changes -> 
            // In date order, as the query has them.
            (list.map { it.toTask().with(changes) } + changes.newTasks())
                .sortedWith(compareBy(nullsFirst()) { it.dueDate })
        }

    suspend fun refresh(): NetworkResult<List<Task>> = try {
        val fresh = api.getTasks()
        taskDao.replaceAll(fresh.map { it.toEntity() })
        NetworkResult.Success(fresh)
    } catch (e: Exception) {
        e.toNetworkError("TaskRepository")
    }

    /** As it was last seen, when the server can't be reached. */
    suspend fun getTask(id: Int): Task? {
        if (id >= 0) refresh()
        return tasks.first().find { it.id == id }
    }

    /** Without signal this is kept and sent later, and still succeeds. */
    suspend fun setCompleted(task: Task, completed: Boolean): NetworkResult<Task> {
        val today = DateUtil.formatDate(LocalDate.now())
        if (task.isUnsent) return changeUnsent(task.id) {
            it.copy(completed = completed, completedDate = today.takeIf { completed })
        }
        val change = taskChange(task, completed, today)
        return when (val r = outbox.setTask(change)) {
            is NetworkResult.Success -> NetworkResult.Success(r.data ?: task.with(listOf(change)))
            is NetworkResult.Error -> r
            NetworkResult.Loading -> NetworkResult.Loading
        }
    }

    /** Without signal this is kept and sent later, and still succeeds. */
    suspend fun createTask(
        title: String,
        description: String?,
        taskType: String?,
        dueDate: String?,
        gardenId: Int?,
        bedId: Int?,
        plantId: Int?,
    ): NetworkResult<Task> = add(
        newTaskChange(
            Task(0, title, description, taskType, dueDate, plantId = plantId, gardenId = gardenId, bedId = bedId),
            DateUtil.formatDate(LocalDate.now()),
        )
    )

    private suspend fun add(change: PendingChangeEntity): NetworkResult<Task> =
        when (val r = outbox.addTask(change)) {
            is NetworkResult.Success -> NetworkResult.Success(r.data ?: change.newTask)
            is NetworkResult.Error -> r
            NetworkResult.Loading -> NetworkResult.Loading
        }

    /** Changes a new task that hasn't been sent, rather than sending a change of its own. */
    private suspend fun changeUnsent(localId: Int, edit: (Task) -> Task): NetworkResult<Task> {
        val change = outbox.findNew(localId) ?: return JUST_SENT
        return add(change.withTask(edit(change.newTask)))
    }

    suspend fun updateTask(
        id: Int,
        title: String,
        description: String?,
        taskType: String?,
        dueDate: String?,
        gardenId: Int?,
        bedId: Int?,
        plantId: Int?,
    ): NetworkResult<Task> = if (id < 0) changeUnsent(id) {
        it.copy(title = title, description = description, taskType = taskType, dueDate = dueDate,
            gardenId = gardenId, bedId = bedId, plantId = plantId)
    } else try {
        val body = buildMap<String, Any?> {
            put("title", title)
            put("description", description)
            put("task_type", taskType)
            put("due_date", dueDate)
            put("garden_id", gardenId)
            put("bed_id", bedId)
            put("plant_id", plantId)
        }
        val result = api.updateTask(id, body)
        taskDao.upsertAll(listOf(result.toEntity()))
        NetworkResult.Success(result)
    } catch (e: Exception) {
        e.toNetworkError("TaskRepository")
    }

    suspend fun deleteTask(id: Int): NetworkResult<Unit> = if (id < 0) {
        val change = outbox.findNew(id)
        if (change != null && outbox.cancel(change.key)) NetworkResult.Success(Unit) else JUST_SENT
    } else try {
        api.deleteTask(id)
        refresh()
        NetworkResult.Success(Unit)
    } catch (e: Exception) {
        e.toNetworkError("TaskRepository")
    }

    suspend fun quickTask(gardenId: Int, plantId: Int?, taskType: String?): NetworkResult<Unit> = try {
        val body = buildMap<String, Any?> {
            plantId?.let { put("plant_id", it) }
            taskType?.let { put("task_type", it) }
        }
        api.createQuickTask(gardenId, body)
        refresh()
        NetworkResult.Success(Unit)
    } catch (e: Exception) {
        e.toNetworkError("TaskRepository")
    }

    private companion object {
        /** The list is about to show it under its real id. */
        val JUST_SENT = NetworkResult.Error("It has just been sent. Please try again")
    }
}
