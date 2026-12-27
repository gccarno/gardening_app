package com.gardenapp.feature.plant.list

import com.gardenapp.core.model.Garden
import com.gardenapp.core.model.Plant
import com.gardenapp.feature.plant.list.components.BedGroup
import com.gardenapp.feature.plant.list.components.TimelineRow
import com.gardenapp.feature.plant.list.components.frostSeasons
import com.gardenapp.feature.plant.list.components.groupByBed
import com.gardenapp.feature.plant.list.components.matches
import com.gardenapp.feature.plant.list.components.parseFrostDay
import com.gardenapp.feature.plant.list.components.timelineRows
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.LocalDate
import java.time.MonthDay

class TimelineTest {

    private fun plant(name: String, date: String, garden: Int, vararg beds: String) =
        Plant(id = name.hashCode(), name = name, plantedDate = date, gardenId = garden, bedNames = beds.toList())

    private fun lines(plants: List<Plant>, gardens: List<Garden>) = timelineRows(plants, gardens).map {
        when (it) {
            is TimelineRow.Heading -> "# ${it.text}"
            is TimelineRow.PlantLine -> it.plant.name
        }
    }

    @Test
    fun `plants are grouped by bed, oldest first, with the bedless last`() {
        val plants = listOf(
            plant("Fig", "2026-01-01", 1),
            plant("Kale", "2026-05-01", 1, "Greens"),
            plant("Basil", "2026-04-01", 1, "Greens", "Greens", "Herbs"),
        )
        assertEquals(
            listOf("# Greens", "Basil", "Kale", "# Herbs", "Basil", "# Not in a bed", "Fig"),
            lines(plants, listOf(Garden(1, "Home"))),
        )
    }

    @Test
    fun `beds with the same name in two gardens stay apart`() {
        val plants = listOf(plant("Kale", "2026-05-01", 1, "Greens"), plant("Chard", "2026-05-01", 2, "Greens"))
        assertEquals(
            listOf("# Greens · Home", "Kale", "# Greens · Plot", "Chard"),
            lines(plants, listOf(Garden(1, "Home"), Garden(2, "Plot"))),
        )
    }

    @Test
    fun `the plant list keeps its own order inside a bed`() {
        val plants = listOf(plant("Basil", "2026-06-01", 1, "Greens"), plant("Kale", "2026-05-01", 1, "Greens"))
        assertEquals(listOf(BedGroup("Greens", plants)), groupByBed(plants, listOf(Garden(1, "Home"))))
    }

    @Test
    fun `search looks at name, type and beds, in any word order`() {
        val kale = plant("Red Kale", "2026-05-01", 1, "North Bed").copy(type = "vegetable")
        listOf("", "  ", "kale", "KALE red", "veg", "north kale").forEach { assertTrue(it, kale.matches(it)) }
        listOf("tomato", "kale south").forEach { assertFalse(it, kale.matches(it)) }
    }

    @Test
    fun `frost season runs over the new year`() {
        val seasons = frostSeasons(
            MonthDay.of(4, 20), MonthDay.of(10, 15), LocalDate.of(2025, 12, 1), LocalDate.of(2027, 1, 1))
        assertEquals(
            listOf(
                LocalDate.of(2025, 10, 15)..LocalDate.of(2026, 4, 20),
                LocalDate.of(2026, 10, 15)..LocalDate.of(2027, 4, 20),
            ),
            seasons,
        )
    }

    @Test
    fun `frost season stays within one year south of the equator`() {
        val seasons = frostSeasons(
            MonthDay.of(9, 10), MonthDay.of(5, 20), LocalDate.of(2026, 1, 1), LocalDate.of(2026, 12, 31))
        assertEquals(listOf(LocalDate.of(2026, 5, 20)..LocalDate.of(2026, 9, 10)), seasons)
    }

    @Test
    fun `frost dates parse with or without a year`() {
        assertEquals(MonthDay.of(4, 20), parseFrostDay("2026-04-20"))
        assertEquals(MonthDay.of(4, 20), parseFrostDay("04-20"))
        assertNull(parseFrostDay("spring"))
        assertNull(parseFrostDay(null))
    }
}
