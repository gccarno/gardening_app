package com.gardenapp.feature.library

import androidx.paging.testing.asSnapshot
import com.gardenapp.core.model.LibraryListEntry
import com.gardenapp.core.model.LibraryListResponse
import com.gardenapp.core.network.ApiService
import com.gardenapp.feature.library.browser.LibraryBrowserViewModel
import io.mockk.coEvery
import io.mockk.mockk
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.StandardTestDispatcher
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Before
import org.junit.Test

@OptIn(ExperimentalCoroutinesApi::class)
class LibraryPagingTest {

    private val dispatcher = StandardTestDispatcher()

    @Before
    fun setUp() = Dispatchers.setMain(dispatcher)

    @After
    fun tearDown() = Dispatchers.resetMain()

    @Test
    fun `scrolling the library never repeats an entry`() = runTest(dispatcher) {
        val library = (1..100).map { LibraryListEntry(id = it, name = "Plant $it") }
        val api = mockk<ApiService>(relaxed = true)
        coEvery { api.getLibrary(any(), any(), any(), any()) } answers {
            val page = arg<Int>(2)
            val perPage = arg<Int>(3)
            LibraryListResponse(
                total = library.size,
                page = page,
                perPage = perPage,
                pages = (library.size + perPage - 1) / perPage,
                entries = library.drop((page - 1) * perPage).take(perPage),
            )
        }

        val shown = LibraryBrowserViewModel(api).pagedLibrary.asSnapshot { scrollTo(99) }

        assertEquals((1..100).toList(), shown.map { it.id })
    }
}
