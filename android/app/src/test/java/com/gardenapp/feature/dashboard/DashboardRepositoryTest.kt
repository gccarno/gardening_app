package com.gardenapp.feature.dashboard

import com.gardenapp.core.database.dao.CacheDao
import com.gardenapp.core.database.entities.CacheMetaEntity
import com.gardenapp.core.model.BedWatering
import com.gardenapp.core.model.WateringStatus
import com.gardenapp.core.network.ApiService
import com.gardenapp.core.offline.Outbox
import com.gardenapp.core.offline.wateringChange
import io.mockk.coEvery
import io.mockk.every
import io.mockk.mockk
import io.mockk.mockkStatic
import io.mockk.unmockkStatic
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Before
import org.junit.Test
import java.io.IOException

class DashboardRepositoryTest {

    private val stored = mutableMapOf<String, CacheMetaEntity>()
    private val api = mockk<ApiService>()
    private val cacheDao = mockk<CacheDao>(relaxed = true)
    private val outbox = mockk<Outbox>()
    private val repository = DashboardRepository(api, mockk(relaxed = true), cacheDao, Json, outbox)
    private val herbs = BedWatering(7, "Herbs", "urgent")
    private val greens = BedWatering(8, "Greens", "urgent")

    @Before
    fun setUp() {
        mockkStatic(android.util.Log::class)
        every { android.util.Log.e(any(), any(), any()) } returns 0
        every { outbox.waiting } returns flowOf(emptyList())
        coEvery { cacheDao.upsertMeta(any()) } answers { firstArg<CacheMetaEntity>().let { stored[it.key] = it } }
        coEvery { cacheDao.getMeta(any()) } answers { stored[firstArg()] }
    }

    @After
    fun tearDown() = unmockkStatic(android.util.Log::class)

    @Test
    fun `without signal today's advice is still there, minus beds watered since`() = runTest {
        coEvery { api.getBedWatering(3) } returns WateringStatus(true, listOf(herbs, greens))
        repository.getWatering(3)
        coEvery { api.getBedWatering(3) } throws IOException("offline")
        every { outbox.waiting } returns flowOf(listOf(wateringChange(7, "Herbs", "2026-06-01")))
        assertEquals(listOf(greens), repository.getWatering(3)?.beds)
    }

    @Test
    fun `with nothing from today it says nothing rather than guess`() = runTest {
        stored["watering:3:2020-01-01"] = CacheMetaEntity("watering:3:2020-01-01", "{}")
        coEvery { api.getBedWatering(3) } throws IOException("offline")
        assertNull(repository.getWatering(3))
    }
}
