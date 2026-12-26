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
        coEvery { repository.completeTask(1) } returnsMany listOf(
            NetworkResult.Success(weed.copy(completed = true)), NetworkResult.Success(weed))
        val vm = TaskListViewModel(repository)

        vm.toggleComplete(1)
        vm.toggleComplete(1)
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.completeTask(1) }
        assertEquals("Weed", vm.uiState.value.justCompleted?.title)

        vm.toggleComplete(1)
        advanceUntilIdle()
        coVerify(exactly = 2) { repository.completeTask(1) }
        assertNull(vm.uiState.value.justCompleted)
    }

    @Test
    fun `a failure is reported and the task can be tried again`() = runTest(dispatcher) {
        coEvery { repository.completeTask(1) } returns NetworkResult.Error("offline")
        val vm = TaskListViewModel(repository)
        vm.toggleComplete(1)
        advanceUntilIdle()
        assertEquals("offline", vm.uiState.value.error)
        assertNull(vm.uiState.value.justCompleted)
        assertTrue(vm.uiState.value.busyIds.isEmpty())
    }
}
