package com.gardenapp.feature.bed.form

import androidx.lifecycle.SavedStateHandle
import com.gardenapp.core.model.Bed
import com.gardenapp.feature.bed.BedRepository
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
import io.mockk.slot

@OptIn(ExperimentalCoroutinesApi::class)
class BedFormViewModelTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    private val repository = mockk<BedRepository>()
    private fun viewModel() = BedFormViewModel(repository, SavedStateHandle(mapOf("bedId" to "7")))

    @Test
    fun `emptied soil fields are cleared and the rest kept`() = runTest(dispatcher) {
        coEvery { repository.getBed(7) } returns NetworkResult.Success(
            Bed(id = 7, name = "Bed", widthFt = 4f, heightFt = 8f, soilNotes = "Clay", soilPh = 6.5f, sandPct = 20f))
        val fields = slot<Map<String, Any?>>()
        coEvery { repository.updateBed(7, capture(fields)) } returns NetworkResult.Success(Unit)
        val vm = viewModel()
        advanceUntilIdle()

        vm.onSoilNotesChange("")
        vm.onSoilPhChange("")
        vm.save()
        advanceUntilIdle()

        assertEquals(true, "soil_notes" in fields.captured && "soil_ph" in fields.captured)
        assertEquals(null, fields.captured["soil_notes"])
        assertEquals(null, fields.captured["soil_ph"])
        assertEquals(20f, fields.captured["sand_pct"])
    }

    @Test
    fun `a bed that failed to load cannot be saved over`() = runTest(dispatcher) {
        coEvery { repository.getBed(7) } returns NetworkResult.Error("offline")
        val vm = viewModel()
        advanceUntilIdle()
        vm.onNameChange("Bed")
        vm.save()
        advanceUntilIdle()
        coVerify(exactly = 0) { repository.updateBed(any(), any()) }
    }
}
