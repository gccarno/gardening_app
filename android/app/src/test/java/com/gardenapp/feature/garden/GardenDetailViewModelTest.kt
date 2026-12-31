package com.gardenapp.feature.garden

import androidx.lifecycle.SavedStateHandle
import com.gardenapp.core.model.ClearablePlant
import com.gardenapp.core.model.Garden
import com.gardenapp.core.model.WeatherData
import com.gardenapp.core.network.NetworkResult
import com.gardenapp.feature.garden.detail.GardenDetailViewModel
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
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

        val vm = viewModel()
        advanceTimeBy(10_000)
        assertTrue("the lookup is still running", vm.uiState.value.isWeatherLoading)
        advanceUntilIdle()

        coVerify(exactly = 9) { repository.getGarden(3) }
        assertFalse(vm.uiState.value.isWeatherLoading)
    }

    @Test
    fun `saving a zip waits for the lookup instead of calling it unknown`() = runTest(dispatcher) {
        val noZip = pending.copy(zipCode = null)
        coEvery { repository.getGarden(3) } returnsMany
            listOf(noZip, pending, located).map { NetworkResult.Success(it) }
        coEvery { repository.getWeather(3) } returnsMany
            listOf(NetworkResult.Error("no_location", 404), NetworkResult.Success(weather))
        coEvery { repository.updateGarden(3, mapOf("zip_code" to "10001")) } returns NetworkResult.Success(pending)
        val vm = viewModel()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.needsLocation)

        vm.saveZip(" 10001 ")
        advanceTimeBy(4_000)
        assertTrue("the lookup is still running", vm.uiState.value.isSavingZip)
        assertEquals(null, vm.uiState.value.zipError)
        advanceUntilIdle()

        assertEquals(weather, vm.uiState.value.weather)
        assertEquals(null, vm.uiState.value.zipError)
        assertFalse(vm.uiState.value.needsLocation)
        assertFalse(vm.uiState.value.isSavingZip)
    }

    @Test
    fun `saving a zip that is never found says so`() = runTest(dispatcher) {
        coEvery { repository.getGarden(3) } returns NetworkResult.Success(pending.copy(zipCode = null))
        coEvery { repository.getWeather(3) } returns NetworkResult.Error("no_location", 404)
        coEvery { repository.updateGarden(3, any()) } returns NetworkResult.Success(pending.copy(zipCode = "00000"))
        val vm = viewModel()
        advanceUntilIdle()

        vm.saveZip("00000")
        advanceUntilIdle()

        assertEquals("Couldn't find a location for ZIP 00000", vm.uiState.value.zipError)
        assertFalse(vm.uiState.value.isSavingZip)
    }

    @Test
    fun `slow weather does not hold up the garden`() = runTest(dispatcher) {
        coEvery { repository.getGarden(3) } returns NetworkResult.Success(located)
        coEvery { repository.getWeather(3) } coAnswers { awaitCancellation() }

        val vm = viewModel()
        advanceUntilIdle()

        assertEquals(located, vm.uiState.value.garden)
        assertFalse(vm.uiState.value.isLoading)
        assertTrue("must not say weather is unavailable yet", vm.uiState.value.isWeatherLoading)
    }

    @Test
    fun `clearing reports success, or why it failed`() = runTest(dispatcher) {
        coEvery { repository.getGarden(3) } returns NetworkResult.Success(located)
        coEvery { repository.getWeather(3) } returns NetworkResult.Success(weather)
        coEvery { repository.clearGarden(3, setOf("Mint")) } returnsMany
            listOf(NetworkResult.Error("offline"), NetworkResult.Success(Unit))
        val vm = viewModel()
        advanceUntilIdle()

        vm.clearGarden(setOf("Mint"))
        advanceUntilIdle()
        assertEquals("Couldn't clear the garden: offline", vm.uiState.value.error)
        assertEquals(null, vm.uiState.value.bulkCareMessage)

        vm.clearGarden(setOf("Mint"))
        advanceUntilIdle()
        assertEquals("Garden cleared", vm.uiState.value.bulkCareMessage)
        assertFalse(vm.uiState.value.isClearing)
    }

    @Test
    fun `the clear dialog opens only when it can list the plants`() = runTest(dispatcher) {
        val mint = ClearablePlant("Mint", perennial = true)
        coEvery { repository.getGarden(3) } returns NetworkResult.Success(located)
        coEvery { repository.getWeather(3) } returns NetworkResult.Success(weather)
        coEvery { repository.getClearPreview(3) } returnsMany listOf(
            NetworkResult.Error("offline"), NetworkResult.Success(emptyList()), NetworkResult.Success(listOf(mint)),
        )
        val vm = viewModel()
        advanceUntilIdle()

        vm.openClearDialog()
        advanceUntilIdle()
        assertEquals(null, vm.uiState.value.clearPreview)
        assertEquals("Couldn't check what's growing: offline", vm.uiState.value.error)

        vm.openClearDialog()
        advanceUntilIdle()
        assertEquals(null, vm.uiState.value.clearPreview)
        assertEquals("There are no plants to clear", vm.uiState.value.bulkCareMessage)

        vm.openClearDialog()
        advanceUntilIdle()
        assertEquals(listOf(mint), vm.uiState.value.clearPreview)
    }
}
