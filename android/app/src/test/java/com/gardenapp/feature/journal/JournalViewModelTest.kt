package com.gardenapp.feature.journal

import androidx.lifecycle.SavedStateHandle
import com.gardenapp.core.database.dao.CacheDao
import com.gardenapp.core.database.entities.CacheMetaEntity
import com.gardenapp.core.database.entities.PendingChangeEntity
import com.gardenapp.core.model.JournalEntry
import com.gardenapp.core.model.JournalPage
import com.gardenapp.core.network.ApiService
import com.gardenapp.core.network.NetworkResult
import com.gardenapp.core.offline.Outbox
import com.gardenapp.core.offline.newNote
import io.mockk.coEvery
import io.mockk.coVerify
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.io.IOException

@OptIn(ExperimentalCoroutinesApi::class)
class JournalViewModelTest {

    private val dispatcher = StandardTestDispatcher()
    private val waiting = MutableStateFlow(emptyList<PendingChangeEntity>())
    private val api = mockk<ApiService>()
    private val cacheDao = mockk<CacheDao>(relaxed = true)
    private val outbox = mockk<Outbox>()
    private val stored = JournalPage(1, 1, listOf(JournalEntry(5, 3, null, "2026-05-01", "Old", createdAt = "")))

    @Before
    fun setUp() {
        Dispatchers.setMain(dispatcher)
        mockkStatic(android.util.Log::class)
        every { android.util.Log.e(any(), any(), any()) } returns 0
        every { outbox.waiting } returns waiting
        coEvery { outbox.addNote(any()) } coAnswers {
            waiting.value += firstArg<PendingChangeEntity>()
            NetworkResult.Success(null)
        }
        coEvery { api.getJournal(3, 1) } throws IOException("offline")
        coEvery { cacheDao.getMeta("journal:3") } returns CacheMetaEntity("journal:3", Json.encodeToString(stored))
    }

    @After
    fun tearDown() {
        Dispatchers.resetMain()
        unmockkStatic(android.util.Log::class)
    }

    private fun viewModel() = JournalViewModel(
        JournalRepository(api, cacheDao, Json, outbox), SavedStateHandle(mapOf("gardenId" to 3)))

    private fun titles(vm: JournalViewModel) = vm.uiState.value.entries.map { it.title }

    @Test
    fun `a note written without signal joins the stored ones, and gets its real id once sent`() = runTest(dispatcher) {
        val vm = viewModel()
        advanceUntilIdle()
        assertEquals(listOf("Old"), titles(vm))

        vm.showForm()
        vm.updateTitle("Bees")
        vm.saveEntry()
        advanceUntilIdle()
        assertFalse(vm.uiState.value.showForm)
        assertEquals(listOf("Bees", "Old"), titles(vm))
        assertEquals(waiting.value.single().newNote.id, vm.uiState.value.entries[0].id)

        coEvery { api.getJournal(3, 1) } returns
            JournalPage(2, 1, listOf(stored.entries[0].copy(id = 6, title = "Bees")) + stored.entries)
        waiting.value = emptyList()
        advanceUntilIdle()
        assertEquals(listOf(6, 5), vm.uiState.value.entries.map { it.id })
    }

    @Test
    fun `a date the server would refuse is caught while the note is still on screen`() = runTest(dispatcher) {
        val vm = viewModel()
        vm.showForm()
        vm.updateTitle("Bees")
        vm.updateDate("yesterday")
        vm.saveEntry()
        advanceUntilIdle()
        assertTrue(vm.uiState.value.dateError)
        assertTrue(vm.uiState.value.showForm)
        coVerify(exactly = 0) { outbox.addNote(any()) }
    }
}
