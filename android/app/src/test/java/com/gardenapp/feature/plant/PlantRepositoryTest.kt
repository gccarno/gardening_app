package com.gardenapp.feature.plant

import com.gardenapp.core.database.dao.CacheDao
import com.gardenapp.core.database.dao.PlantDao
import com.gardenapp.core.model.Plant
import com.gardenapp.core.network.ApiService
import com.gardenapp.core.offline.Outbox
import io.mockk.coEvery
import io.mockk.mockk
import io.mockk.slot
import kotlinx.coroutines.test.runTest
import kotlinx.serialization.json.Json
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Test

class PlantRepositoryTest {

    private val api = mockk<ApiService>()
    private val repository = PlantRepository(
        api,
        mockk<PlantDao>(relaxed = true),
        mockk<CacheDao>(relaxed = true),
        Json,
        mockk<Outbox>(relaxed = true),
    )

    /** The server clears any date sent as null, and the edit form has no harvest field. */
    @Test
    fun `editing a plant leaves its harvest date alone`() = runTest {
        val body = slot<Map<String, Any?>>()
        coEvery { api.updatePlant(1, capture(body)) } returns Plant(id = 1, name = "Basil")

        repository.updatePlant(1, "Basil", 2, null, "2026-12-01")

        assertFalse(body.captured.containsKey("expected_harvest"))
        assertEquals(2, body.captured["garden_id"])
    }
}
