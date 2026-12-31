package com.gardenapp.feature.task.list

import com.gardenapp.core.model.Task
import com.gardenapp.core.network.NetworkResult
import com.gardenapp.feature.task.TaskRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class TaskListViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val repository = mockk<TaskRepository>()
    private val weed = Task(id = 1, title = "Weed")

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        every { repository.tasks } returns flowOf(listOf(weed))
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a double tap completes once, and reopening withdraws the undo`() = runTest(dispatcher) {
        val tasks = MutableStateFlow(listOf(weed))
        every { repository.tasks } returns tasks
        coEvery { repository.setCompleted(any(), any()) } answers {
            val saved = firstArg<Task>().copy(completed = secondArg())
            tasks.value = listOf(saved)
            NetworkResult.Success(saved)
        }
        val vm = TaskListViewModel(repository)
        advanceUntilIdle()

        vm.toggleComplete(1)
        vm.toggleComplete(1)
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.setCompleted(weed, true) }
        assertEquals("Weed", vm.uiState.value.justCompleted?.title)

        vm.toggleComplete(1)
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.setCompleted(weed.copy(completed = true), false) }
        assertNull(vm.uiState.value.justCompleted)
    }

    @Test
    fun `a failure is reported and the task can be tried again`() = runTest(dispatcher) {
        coEvery { repository.setCompleted(any(), any()) } returns NetworkResult.Error("offline")
        val vm = TaskListViewModel(repository)
        advanceUntilIdle()
        vm.toggleComplete(1)
        advanceUntilIdle()
        assertEquals("offline", vm.uiState.value.error)
        assertNull(vm.uiState.value.justCompleted)
        assertTrue(vm.uiState.value.busyIds.isEmpty())
    }
}
