package com.gardenapp.feature.plant.list

import com.gardenapp.core.model.Plant
import com.gardenapp.feature.plant.list.components.HarvestCountdown
import com.gardenapp.feature.plant.list.components.harvestCountdown
import com.gardenapp.feature.plant.list.components.plantImageUrl
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate

class HarvestCountdownTest {

    private val today = LocalDate.of(2026, 6, 30)
    private fun plant(planted: String?, harvest: String? = null, days: Int? = null, status: String = "growing") =
        Plant(1, "Tomato", status = status, plantedDate = planted, expectedHarvest = harvest, daysToHarvest = days)

    @Test
    fun `counts down from planting to harvest`() {
        assertEquals(HarvestCountdown(0.75f, "10 days to harvest"), harvestCountdown(plant("2026-05-31", "2026-07-10"), today))
        assertEquals("1 day to harvest", harvestCountdown(plant("2026-05-31", "2026-07-01"), today)?.label)
        assertEquals(HarvestCountdown(1f, "Harvest due today"), harvestCountdown(plant("2026-05-31", "2026-06-30"), today))
        assertEquals(HarvestCountdown(1f, "Harvest due 2 days ago"), harvestCountdown(plant("2026-05-31", "2026-06-28"), today))
        assertEquals("a slip in the dates", 1f, harvestCountdown(plant("2026-06-01", "2026-05-01"), today)?.progress)
    }

    @Test
    fun `without a harvest date the library's days are used`() {
        assertEquals(HarvestCountdown(0.5f, "30 days to harvest"), harvestCountdown(plant("2026-05-31", days = 60), today))
    }

    @Test
    fun `nothing to count for plants not planted, already picked or without dates`() {
        assertNull(harvestCountdown(plant("2026-07-05", "2026-09-01"), today))
        assertNull(harvestCountdown(plant("2026-05-31", "2026-07-10", status = "harvested"), today))
        assertNull(harvestCountdown(plant("2026-05-31"), today))
        assertNull(harvestCountdown(plant(null, "2026-07-10"), today))
    }

    @Test
    fun `generated pictures live outside the plant_images folder`() {
        assertTrue(plantImageUrl("tomato.jpg").endsWith("/static/plant_images/tomato.jpg"))
        assertTrue(plantImageUrl("plant_ai_images/1_tomato.png").endsWith("/static/plant_ai_images/1_tomato.png"))
    }
}
