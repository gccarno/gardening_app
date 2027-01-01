package com.gardenapp.feature.seeds

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import com.gardenapp.core.model.LibraryListEntry
import com.gardenapp.core.model.LibraryListResponse
import com.gardenapp.core.model.Seed
import com.gardenapp.core.model.SeedAdded
import com.gardenapp.core.model.SeedList
import com.gardenapp.core.model.Sowing
import com.gardenapp.core.network.ApiService
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException
import java.time.LocalDate

@OptIn(ExperimentalCoroutinesApi::class)
class SeedsViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val api = mockk<ApiService>()
    private val photos = mockk<SeedPhotoReader>()
    private val kale = Seed(1, "Kale", sowing = Sowing("2027-03-04", "indoors"))

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        mockkStatic(android.util.Log::class)
        every { android.util.Log.e(any(), any(), any()) } returns 0
        coEvery { api.getSeeds(3) } returns SeedList(true, listOf(kale))
        coEvery { api.createSeed(any()) } returns Seed(4, "Tomato")
        coEvery { api.updateSeed(any(), any()) } returns kale
    }

    @After
    fun tearDown() {
        unmockkStatic(android.util.Log::class)
        Dispatchers.resetMain()
    }

    private fun viewModel() = SeedsViewModel(SeedsRepository(api, photos), SavedStateHandle(mapOf("gardenId" to 3)))

    @Test
    fun `seeds are grouped by when to sow them`() {
        val today = LocalDate.of(2027, 1, 1)
        val late = Seed(2, "Pea", sowing = Sowing("2026-12-20", "outdoors"))
        val startsToday = Seed(3, "Leek", sowing = Sowing("2027-01-01", "indoors"))
        val none = Seed(5, "Mystery")
        val groups = groupSeeds(listOf(none, kale, startsToday, late), today)
        assertEquals(
            listOf("Sow now" to listOf("Pea", "Leek"), "Coming up" to listOf("Kale"), NO_DATES to listOf("Mystery")),
            groups.map { it.title to it.seeds.map(Seed::name) },
        )
        assertEquals("Sow indoors from Mar 4", sowingText(kale, today))
        assertEquals("Sow outdoors now (from Dec 20)", sowingText(late, today))
        assertNull(sowingText(none, today))
    }

    @Test
    fun `a plant picked from the library is saved with the packet's dates`() = runTest(dispatcher) {
        val tomato = LibraryListEntry(9, "Tomato")
        coEvery { api.getLibrary("tom", null, null, 6, true) } returns LibraryListResponse(1, 1, 6, 1, listOf(tomato))
        val vm = viewModel()
        vm.openForm()
        vm.setName("tom")
        advanceUntilIdle()
        assertEquals(listOf(tomato), vm.uiState.value.matches)
        vm.pickPlant(tomato)
        vm.editForm { it.copy(outdoorWeeks = "2", outdoorsBefore = true, amount = "low") }
        vm.save()
        advanceUntilIdle()
        assertNull(vm.uiState.value.form)
        coVerify {
            api.createSeed(match {
                it["name"] == "Tomato" && it["library_id"] == 9 && it["direct_sow_offset"] == -2 &&
                    it["sow_indoor_weeks"] == null && it["amount"] == "low"
            })
        }
    }

    @Test
    fun `typing over a picked plant unlinks it`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.openForm()
        vm.pickPlant(LibraryListEntry(9, "Tomato"))
        coEvery { api.getLibrary(any(), any(), any(), any(), any()) } throws IOException("offline")
        vm.setName("Tomatillo")
        advanceUntilIdle()
        assertNull(vm.uiState.value.form!!.libraryId)
    }

    @Test
    fun `editing and saving unchanged sends the same details back`() {
        val seed = Seed(1, "Kale", 7, "Red", "some", 2025, "From a friend", 6, -4, "seed_photos/a.jpg")
        val form = seed.toForm()
        assertEquals(
            mapOf(
                "name" to "Kale", "library_id" to 7, "variety" to "Red", "amount" to "some", "packet_year" to 2025,
                "notes" to "From a friend", "sow_indoor_weeks" to 6, "direct_sow_offset" to -4,
            ),
            form.fields(),
        )
    }

    @Test
    fun `numbers the server would refuse can't be saved`() {
        assertTrue(SeedForm(name = "Kale", packetYear = "2026", indoorWeeks = "26").canSave)
        assertFalse(SeedForm(name = " ").canSave)
        assertFalse(SeedForm(name = "Kale", packetYear = "26").canSave)
        assertFalse(SeedForm(name = "Kale", indoorWeeks = "27").canSave)
        assertFalse(SeedForm(name = "Kale", outdoorWeeks = "99").canSave)
    }

    @Test
    fun `a failed photo says the seed itself was saved`() = runTest(dispatcher) {
        val uri = mockk<Uri>()
        coEvery { photos.read(uri) } returns null
        val vm = viewModel()
        vm.openForm()
        vm.editForm { it.copy(name = "Tomato", newPhoto = uri) }
        vm.save()
        advanceUntilIdle()
        assertNull(vm.uiState.value.form)
        assertEquals(
            "Tomato was saved, but not the change to its photo: Could not read that photo",
            vm.uiState.value.message,
        )
    }

    @Test
    fun `a failed save keeps the form`() = runTest(dispatcher) {
        coEvery { api.createSeed(any()) } throws IOException("offline")
        val vm = viewModel()
        vm.openForm()
        vm.editForm { it.copy(name = "Tomato") }
        vm.save()
        advanceUntilIdle()
        assertEquals("Tomato", vm.uiState.value.form?.name)
        assertFalse(vm.uiState.value.isSaving)
        assertNotNull(vm.uiState.value.message)
    }

    @Test
    fun `a double tap adds the seed to the garden once`() = runTest(dispatcher) {
        coEvery { api.addSeedToGarden(1, any()) } returns SeedAdded("Kale", "2027-03-04")
        val vm = viewModel()
        advanceUntilIdle()
        vm.addToGarden(kale)
        vm.addToGarden(kale)
        advanceUntilIdle()
        coVerify(exactly = 1) { api.addSeedToGarden(1, mapOf("garden_id" to 3)) }
        assertEquals("Kale added to this garden, with a sowing task for Mar 4.", vm.uiState.value.message)
    }
}
