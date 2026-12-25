package com.gardenapp.feature.canvas

import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.SavedStateHandle
import com.gardenapp.core.model.Bed
import com.gardenapp.core.model.CanvasPlant
import com.gardenapp.core.network.ApiService
import com.gardenapp.core.network.NetworkResult
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test
import io.mockk.coVerifyOrder

@OptIn(ExperimentalCoroutinesApi::class)
class CanvasPlannerTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val repository = mockk<CanvasPlannerRepository> {
        coEvery { loadBeds(1) } returns
            NetworkResult.Success(listOf(Bed(id = 7, name = "Bed", widthFt = 4f, heightFt = 8f, posX = 1f, posY = 1f)))
        coEvery { loadCanvasPlants(1) } returns
            NetworkResult.Success(listOf(CanvasPlant(id = 9, name = "Fig", posX = 2f, posY = 2f)))
        coEvery { updateBedPosition(any(), any(), any()) } returns NetworkResult.Success(Unit)
        coEvery { updateCanvasPlantPosition(any(), any(), any()) } returns NetworkResult.Success(Unit)
    }

    private fun viewModel() = CanvasPlannerViewModel(SavedStateHandle(mapOf("gardenId" to "1")), repository)

    /** The server reads x and y; under other names it rejects a bed and ignores a plant. */
    @Test
    fun `positions are sent under the names the server reads`() = runTest(dispatcher) {
        val api = mockk<ApiService>(relaxed = true)
        CanvasPlannerRepository(api).updateBedPosition(7, 3f, 4f)
        CanvasPlannerRepository(api).updateCanvasPlantPosition(9, 5f, 6f)
        coVerify { api.updateBedPosition(7, mapOf("x" to 3f, "y" to 4f)) }
        coVerify { api.updateCanvasPlantPosition(9, mapOf("x" to 5f, "y" to 6f)) }
    }

    @Test
    fun `one undo reverses a whole drag and saves it, and redo repeats it`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        fun bedX() = vm.uiState.value.placedBeds.single().posX

        vm.moveBedLocal(7, Offset(1f, 0f))
        vm.moveBedLocal(7, Offset(2f, 0f))
        vm.commitMove()
        assertEquals(4f, bedX())
        vm.undo()
        assertEquals(1f, bedX())
        assertEquals(false, vm.uiState.value.canUndo)
        vm.redo()
        assertEquals(4f, bedX())
        advanceUntilIdle()

        coVerifyOrder {
            repository.updateBedPosition(7, 4f, 1f)
            repository.updateBedPosition(7, 1f, 1f)
            repository.updateBedPosition(7, 4f, 1f)
        }
        coVerify(exactly = 0) { repository.updateCanvasPlantPosition(any(), any(), any()) }
    }

    @Test
    fun `a plant move can be undone`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.movePlantLocal(9, Offset(3f, 0f))
        vm.commitMove()
        vm.undo()
        advanceUntilIdle()
        assertEquals(2f, vm.uiState.value.canvasPlants.single().posX)
        coVerifyOrder {
            repository.updateCanvasPlantPosition(9, 5f, 2f)
            repository.updateCanvasPlantPosition(9, 2f, 2f)
        }
    }

    @Test
    fun `a gesture that moved nothing adds no undo step`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.commitMove()
        assertEquals(false, vm.uiState.value.canUndo)
    }

    @Test
    fun `a move that could not be saved is reported`() = runTest(dispatcher) {
        coEvery { repository.updateBedPosition(any(), any(), any()) } returns NetworkResult.Error("offline")
        val vm = viewModel()
        advanceUntilIdle()
        vm.moveBedLocal(7, Offset(1f, 0f))
        vm.commitMove()
        advanceUntilIdle()
        assertEquals("Couldn't save the new position", vm.uiState.value.error)
    }
}
