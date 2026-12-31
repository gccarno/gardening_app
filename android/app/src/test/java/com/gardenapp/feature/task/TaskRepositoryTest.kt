package com.gardenapp.feature.task

import com.gardenapp.core.database.dao.TaskDao
import com.gardenapp.core.database.entities.PendingChangeEntity
import com.gardenapp.core.database.entities.TaskEntity
import com.gardenapp.core.model.Task
import com.gardenapp.core.network.ApiService
import com.gardenapp.core.network.NetworkResult
import com.gardenapp.core.offline.Outbox
import io.mockk.coEvery
import io.mockk.confirmVerified
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TaskRepositoryTest {

    private val waiting = MutableStateFlow(emptyList<PendingChangeEntity>())
    private val api = mockk<ApiService>()
    private var stored = emptyList<TaskEntity>()
    private val taskDao = mockk<TaskDao> { every { getAllTasks() } answers { flowOf(stored) } }
    private val outbox = mockk<Outbox> {
        every { waiting } returns this@TaskRepositoryTest.waiting
        coEvery { addTask(any()) } coAnswers {
            val change = firstArg<PendingChangeEntity>()
            this@TaskRepositoryTest.waiting.value =
                this@TaskRepositoryTest.waiting.value.filter { it.key != change.key } + change
            NetworkResult.Success(null)
        }
        coEvery { findNew(any()) } coAnswers {
            this@TaskRepositoryTest.waiting.value.find { it.targetId == firstArg<Int>() }
        }
        coEvery { cancel(any()) } coAnswers {
            this@TaskRepositoryTest.waiting.value = emptyList()
            true
        }
    }
    private val repository by lazy { TaskRepository(api, taskDao, outbox) }

    private suspend fun shown() = repository.tasks.first()

    @Test
    fun `a task added without signal can be ticked off, edited and deleted before it is sent`() = runTest {
        val r = repository.createTask("Weed", null, "weeding", "2026-06-05", 3, null, null)
        val task = (r as NetworkResult.Success<Task>).data
        assertEquals(listOf(task), shown())

        repository.setCompleted(task, true)
        assertTrue(shown().single().completed)
        repository.updateTask(task.id, "Weed beds", "All of them", "weeding", null, 3, null, null)
        assertEquals(task.copy(title = "Weed beds", description = "All of them", dueDate = null, completed = true,
            completedDate = shown().single().completedDate), shown().single())
        assertEquals(1, waiting.value.size)

        repository.deleteTask(task.id)
        assertEquals(emptyList<Task>(), shown())
        assertTrue("already gone", repository.setCompleted(task, true) is NetworkResult.Error)
        confirmVerified(api)   // none of it went out on its own
    }

    @Test
    fun `an unsent task is listed by date among the others`() = runTest {
        stored = listOf(TaskEntity(1, "Early", dueDate = "2026-06-01"), TaskEntity(2, "Late", dueDate = "2026-06-09"))
        repository.createTask("Weed", null, null, "2026-06-05", null, null, null)
        assertEquals(listOf("Early", "Weed", "Late"), shown().map { it.title })
    }
}
