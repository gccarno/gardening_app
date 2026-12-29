package com.gardenapp.feature.dashboard

import com.gardenapp.core.database.entities.Cached
import com.gardenapp.core.model.DashboardData
import com.gardenapp.core.model.DashboardMetrics
import com.gardenapp.core.model.BedWatering
import com.gardenapp.core.model.DashboardTask
import com.gardenapp.core.model.Garden
import com.gardenapp.core.model.Task
import com.gardenapp.core.model.WateringStatus
import com.gardenapp.core.model.WateringUndo
import com.gardenapp.core.model.WeatherData
import com.gardenapp.core.network.ApiService
import com.gardenapp.core.network.NetworkResult
import com.gardenapp.feature.bed.BedRepository
import com.gardenapp.feature.task.TaskRepository
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.awaitCancellation
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class DashboardViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private lateinit var repository: DashboardRepository
    private lateinit var api: ApiService
    private val beds = mockk<BedRepository>()
    private val tasks = mockk<TaskRepository>()

    private val garden = Garden(id = 3, name = "Backyard")
    private val cachedDash = DashboardData(metrics = DashboardMetrics(bedCount = 2), season = "Summer")
    private val freshDash = DashboardData(metrics = DashboardMetrics(bedCount = 9), season = "Summer")

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        repository = mockk(relaxed = true)
        api = mockk(relaxed = true)

        every { repository.gardens } returns flowOf(listOf(garden))
        coEvery { repository.refreshGardens() } returns NetworkResult.Success(listOf(garden))
        coEvery { repository.cachedDefaultGardenId() } returns 3
        coEvery { repository.refreshDefaultGardenId() } returns 3
        coEvery { repository.cachedTipForToday() } returns null
        coEvery { repository.refreshTipOfDay() } returns "Water deeply"
        coEvery { repository.cachedDashboard(any()) } returns null
        coEvery { repository.refreshDashboard(any(), any()) } returns
            NetworkResult.Success(Cached(freshDash, 5_000L))
        coEvery { repository.getWatering(any()) } returns null
    }

    @After
    fun tearDown() = Dispatchers.resetMain()

    private fun viewModel() = DashboardViewModel(repository, api, beds, tasks)

    @Test
    fun `cached dashboard is on screen while the refresh is still in flight`() =
        runTest(dispatcher) {
            coEvery { repository.cachedDashboard(3) } returns Cached(cachedDash, 1_000L)
            coEvery { repository.refreshDashboard(any(), any()) } coAnswers { awaitCancellation() }

            val vm = viewModel()
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals("cache must paint before the network answers", 2, state.dashboard?.metrics?.bedCount)
            assertEquals(1_000L, state.dashboardFetchedAt)
            assertTrue(state.isRefreshing)
        }

    @Test
    fun `a failed refresh keeps the cached dashboard instead of blanking it`() =
        runTest(dispatcher) {
            coEvery { repository.cachedDashboard(3) } returns Cached(cachedDash, 1_000L)
            coEvery { repository.refreshDashboard(any(), any()) } returns NetworkResult.Error("boom")

            val vm = viewModel()
            advanceUntilIdle()

            val state = vm.uiState.value
            assertEquals("cached content must survive a failed refresh", 2, state.dashboard?.metrics?.bedCount)
            assertEquals(1_000L, state.dashboardFetchedAt)
            assertTrue(state.refreshFailed)
            assertNull("with content on screen the failure belongs in the status line", state.error)
        }

    @Test
    fun `a failed refresh with nothing cached surfaces the error screen`() = runTest(dispatcher) {
        coEvery { repository.cachedDashboard(3) } returns null
        coEvery { repository.refreshDashboard(any(), any()) } returns NetworkResult.Error("boom")

        val vm = viewModel()
        advanceUntilIdle()

        assertNull(vm.uiState.value.dashboard)
        assertEquals("boom", vm.uiState.value.error)
    }

    @Test
    fun `a fresh refresh replaces the cached dashboard and its timestamp`() = runTest(dispatcher) {
        coEvery { repository.cachedDashboard(3) } returns Cached(cachedDash, 1_000L)

        val vm = viewModel()
        advanceUntilIdle()

        val state = vm.uiState.value
        assertEquals(9, state.dashboard?.metrics?.bedCount)
        assertEquals(5_000L, state.dashboardFetchedAt)
        assertFalse(state.isRefreshing)
        assertFalse(state.refreshFailed)
        assertEquals("Water deeply", state.tipOfDay)
    }

    @Test
    fun `startup fetches the dashboard exactly once`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.refreshDashboard(3, any()) }
        assertEquals(3, vm.uiState.value.selectedGardenId)
    }

    @Test
    fun `startup honours the TTL but the refresh button forces a fetch`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.refreshDashboard(3, false) }

        vm.refresh()
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.refreshDashboard(3, true) }
    }

    @Test
    fun `the dashboard call does not wait on the default-garden call`() = runTest(dispatcher) {
        // A cached id means the dashboard request can go out immediately; if it were
        // still sequenced behind this call it would never be made.
        coEvery { repository.refreshDefaultGardenId() } coAnswers { awaitCancellation() }

        val vm = viewModel()
        advanceUntilIdle()

        coVerify(exactly = 1) { repository.refreshDashboard(3, any()) }
        assertEquals(9, vm.uiState.value.dashboard?.metrics?.bedCount)
    }

    @Test
    fun `a cold start against an unreachable server reports the failure`() = runTest(dispatcher) {
        // Nothing cached and no id to be had -- caught on the phone showing a blank
        // dashboard, because the early return left error null.
        every { repository.gardens } returns flowOf(emptyList())
        coEvery { repository.cachedDefaultGardenId() } returns null
        coEvery { repository.refreshDefaultGardenId() } returns null
        coEvery { repository.refreshGardens() } returns NetworkResult.Error("Unable to resolve host")

        val vm = viewModel()
        advanceUntilIdle()

        assertNull(vm.uiState.value.dashboard)
        assertFalse(vm.uiState.value.isRefreshing)
        assertTrue(vm.uiState.value.refreshFailed)
        assertEquals("Unable to resolve host", vm.uiState.value.error)
    }

    @Test
    fun `having no gardens yet is not reported as an error`() = runTest(dispatcher) {
        every { repository.gardens } returns flowOf(emptyList())
        coEvery { repository.cachedDefaultGardenId() } returns null
        coEvery { repository.refreshDefaultGardenId() } returns null
        coEvery { repository.refreshGardens() } returns NetworkResult.Success(emptyList())

        val vm = viewModel()
        advanceUntilIdle()

        assertNull(vm.uiState.value.error)
        assertFalse(vm.uiState.value.refreshFailed)
    }

    @Test
    fun `selecting a garden paints its cache and remembers it`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()

        coEvery { repository.cachedDashboard(8) } returns Cached(cachedDash, 2_000L)
        vm.selectGarden(8)
        advanceUntilIdle()

        assertEquals(8, vm.uiState.value.selectedGardenId)
        coVerify { repository.setDefaultGardenIdLocally(8) }
        coVerify { repository.refreshDashboard(8, any()) }
    }

    @Test
    fun `slow weather does not hold up the dashboard`() = runTest(dispatcher) {
        coEvery { repository.getWeather(any()) } coAnswers { awaitCancellation() }

        val vm = viewModel()
        advanceUntilIdle()

        assertEquals(9, vm.uiState.value.dashboard?.metrics?.bedCount)
        assertFalse(vm.uiState.value.isRefreshing)
    }

    @Test
    fun `weather arriving after a garden switch is not shown on the new garden`() = runTest(dispatcher) {
        coEvery { repository.getWeather(3) } coAnswers {
            delay(5_000)
            NetworkResult.Success(WeatherData())
        }
        coEvery { repository.getWeather(8) } returns NetworkResult.Error("none")

        val vm = viewModel()
        runCurrent()
        vm.selectGarden(8)
        advanceUntilIdle()

        assertEquals(8, vm.uiState.value.selectedGardenId)
        assertNull(vm.uiState.value.weather)
    }

    private val tomatoBed = BedWatering(7, "Tomato Bed", "urgent")
    private val greens = BedWatering(8, "Greens", "water_today")

    @Test
    fun `watering a bed takes it off the list, and undo puts it back`() = runTest(dispatcher) {
        val undo = WateringUndo("2026-12-26", 4, emptyList())
        coEvery { repository.getWatering(3) } returns WateringStatus(true, listOf(tomatoBed, greens))
        coEvery { beds.waterBed(7, any()) } returns NetworkResult.Success(undo)
        coEvery { beds.undoWatering(7, undo) } returns NetworkResult.Success(Unit)
        val vm = viewModel()
        advanceUntilIdle()

        vm.waterBed(tomatoBed)
        vm.waterBed(tomatoBed)   // a double tap sends one request
        advanceUntilIdle()
        assertEquals(listOf(greens), vm.uiState.value.watering?.beds)
        coVerify(exactly = 1) { beds.waterBed(7, any()) }

        vm.uiState.value.notice!!.undo!!()
        advanceUntilIdle()
        coVerify { beds.undoWatering(7, undo) }
        assertEquals(listOf(tomatoBed, greens), vm.uiState.value.watering?.beds)
    }

    @Test
    fun `a watering that fails keeps the bed on the list and says so`() = runTest(dispatcher) {
        coEvery { repository.getWatering(3) } returns WateringStatus(true, listOf(tomatoBed))
        coEvery { beds.waterBed(any(), any()) } returns NetworkResult.Error("offline")
        val vm = viewModel()
        advanceUntilIdle()
        vm.waterBed(tomatoBed)
        advanceUntilIdle()
        assertEquals(listOf(tomatoBed), vm.uiState.value.watering?.beds)
        assertEquals("Couldn't save that watering: offline", vm.uiState.value.notice?.text)
        assertNull(vm.uiState.value.notice?.undo)
    }

    @Test
    fun `a completed task leaves the list even when the refresh fails`() = runTest(dispatcher) {
        val weed = DashboardTask(1, "Weed")
        val dash = freshDash.copy(upcomingTasks = listOf(weed, DashboardTask(2, "Mulch")))
        coEvery { repository.refreshDashboard(3, false) } returns NetworkResult.Success(Cached(dash, 5_000L))
        coEvery { repository.refreshDashboard(3, true) } returns NetworkResult.Error("offline")
        coEvery { tasks.setCompleted(any(), any()) } returns NetworkResult.Success(Task(id = 1, title = "Weed"))
        val vm = viewModel()
        advanceUntilIdle()

        vm.completeTask(weed)
        advanceUntilIdle()
        assertEquals(listOf(2), vm.uiState.value.dashboard?.upcomingTasks?.map { it.id })

        vm.uiState.value.notice!!.undo!!()
        advanceUntilIdle()
        coVerify(exactly = 1) { tasks.setCompleted(Task(id = 1, title = "Weed"), false) }
        assertEquals("back although the reload failed too",
            listOf(1, 2), vm.uiState.value.dashboard?.upcomingTasks?.map { it.id })
    }

    @Test
    fun `undoing an unsent watering puts the bed back without signal`() = runTest(dispatcher) {
        val undo = WateringUndo("2026-12-26", queued = true)
        coEvery { repository.getWatering(3) } returns WateringStatus(true, listOf(tomatoBed)) andThen null
        coEvery { beds.waterBed(7, any()) } returns NetworkResult.Success(undo)
        coEvery { beds.undoWatering(7, undo) } returns NetworkResult.Success(Unit)
        val vm = viewModel()
        advanceUntilIdle()
        vm.waterBed(tomatoBed)
        advanceUntilIdle()
        assertEquals(emptyList<BedWatering>(), vm.uiState.value.watering?.beds)

        vm.uiState.value.notice!!.undo!!()
        advanceUntilIdle()
        assertEquals(listOf(tomatoBed), vm.uiState.value.watering?.beds)
    }

    @Test
    fun `coming back to the screen reloads beds and tasks`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        vm.onReturn()
        advanceUntilIdle()
        coVerify(exactly = 1) { repository.refreshDashboard(3, true) }
        coVerify(exactly = 2) { repository.getWatering(3) }
    }
}
