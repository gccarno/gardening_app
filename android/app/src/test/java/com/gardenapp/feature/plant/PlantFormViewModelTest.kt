package com.gardenapp.feature.plant

import androidx.lifecycle.SavedStateHandle
import com.gardenapp.core.database.entities.Cached
import com.gardenapp.core.model.Garden
import com.gardenapp.core.model.Plant
import com.gardenapp.core.model.PlantDetail
import com.gardenapp.feature.garden.GardenRepository
import com.gardenapp.feature.plant.form.PlantFormViewModel
import com.gardenapp.core.network.NetworkResult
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
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class PlantFormViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val gardens = mockk<GardenRepository> {
        every { gardens } returns flowOf(listOf(Garden(id = 1, name = "First"), Garden(id = 2, name = "Second")))
    }
    private val plants = mockk<PlantRepository> {
        coEvery { updatePlant(any(), any(), any(), any(), any()) } returns
            NetworkResult.Success(Plant(id = 5, name = "Fig"))
    }
    private fun viewModel() = PlantFormViewModel(SavedStateHandle(mapOf("plantId" to "5")), plants, gardens)

    private fun plantLoads(gardenId: Int?) {
        coEvery { plants.refreshDetail(5, any()) } returns
            NetworkResult.Success(Cached(PlantDetail(id = 5, name = "Fig", gardenId = gardenId), 0L))
    }

    @Test
    fun `the chosen garden is saved`() = runTest(dispatcher) {
        plantLoads(gardenId = 1)
        val vm = viewModel()
        advanceUntilIdle()
        vm.onGardenSelect(2)
        vm.save {}
        advanceUntilIdle()
        coVerify { plants.updatePlant(5, "Fig", 2, null, null) }
    }

    @Test
    fun `a plant without a garden is not moved into the first one`() = runTest(dispatcher) {
        plantLoads(gardenId = null)
        val vm = viewModel()
        advanceUntilIdle()
        vm.save {}
        advanceUntilIdle()
        coVerify { plants.updatePlant(5, "Fig", null, null, null) }
    }
}
