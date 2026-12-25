package com.gardenapp.feature.garden

import androidx.lifecycle.SavedStateHandle
import com.gardenapp.core.model.Garden
import com.gardenapp.core.model.WeatherData
import com.gardenapp.core.network.NetworkResult
import com.gardenapp.feature.garden.detail.GardenDetailViewModel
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

@OptIn(ExperimentalCoroutinesApi::class)
class GardenDetailViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val repository = mockk<GardenRepository>()
    private val pending = Garden(id = 3, name = "New", zipCode = "10001")
    private val located = pending.copy(city = "New York", latitude = 40.7)
    private val weather = WeatherData()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = GardenDetailViewModel(repository, SavedStateHandle(mapOf("gardenId" to "3")))

    @Test
    fun `city and weather appear once the server finishes the zip lookup`() = runTest(dispatcher) {
        coEvery { repository.getGarden(3) } returnsMany
            listOf(pending, pending, located).map { NetworkResult.Success(it) }
        coEvery { repository.getWeather(3) } returnsMany
            listOf(NetworkResult.Error("no location"), NetworkResult.Success(weather))

        val vm = viewModel()
        advanceUntilIdle()

        assertEquals("New York", vm.uiState.value.garden?.city)
        assertEquals(weather, vm.uiState.value.weather)
        coVerify(exactly = 3) { repository.getGarden(3) }
    }

    @Test
    fun `a zip that is never found stops being checked`() = runTest(dispatcher) {
        coEvery { repository.getGarden(3) } returns NetworkResult.Success(pending)
        coEvery { repository.getWeather(3) } returns NetworkResult.Error("no location")

        viewModel()
        advanceUntilIdle()

        coVerify(exactly = 9) { repository.getGarden(3) }
    }
}
