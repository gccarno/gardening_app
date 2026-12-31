package com.gardenapp.feature.bed.list

import androidx.lifecycle.SavedStateHandle
import com.gardenapp.feature.bed.BedRepository
import com.gardenapp.feature.garden.GardenRepository
import com.gardenapp.feature.garden.list.GardenListViewModel
import com.gardenapp.core.network.NetworkResult
import io.mockk.coEvery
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
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DeleteErrorsTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `a bed that could not be deleted is reported`() = runTest(dispatcher) {
        val repository = mockk<BedRepository> {
            every { bedsForGarden(1) } returns flowOf(emptyList())
            coEvery { refreshBeds(1) } returns NetworkResult.Success(emptyList())
            coEvery { deleteBed(7) } returns NetworkResult.Error("HTTP 500")
        }
        val vm = BedListViewModel(repository, SavedStateHandle(mapOf("gardenId" to "1")))
        advanceUntilIdle()
        vm.deleteBed(7)
        advanceUntilIdle()
        assertEquals("Couldn't delete this bed", vm.uiState.value.error)
    }

    @Test
    fun `a garden that could not be deleted is reported`() = runTest(dispatcher) {
        val repository = mockk<GardenRepository> {
            every { gardens } returns flowOf(emptyList())
            coEvery { deleteGarden(1) } returns NetworkResult.Error("HTTP 500")
        }
        val vm = GardenListViewModel(repository)
        vm.deleteGarden(1)
        advanceUntilIdle()
        assertEquals("Couldn't delete this garden", vm.uiState.value.error)
    }
}
