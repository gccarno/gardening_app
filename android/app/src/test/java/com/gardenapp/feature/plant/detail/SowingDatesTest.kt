package com.gardenapp.feature.plant.detail

import com.gardenapp.core.model.LibraryEntry
import com.gardenapp.feature.plant.detail.tabs.sowingSteps
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDate

class SowingDatesTest {

    private val frost = LocalDate.of(2027, 4, 6)

    @Test
    fun `steps come in date order, counted from the last frost`() {
        // Cabbage: hardy, so it goes out before the last frost
        val steps = sowingSteps(LibraryEntry(1, "Cabbage", sowIndoorWeeks = 8, directSowOffset = -4, transplantOffset = -5))
        assertEquals(
            listOf(
                Triple("Start indoors", LocalDate.of(2027, 2, 9), "8 weeks before the last frost"),
                Triple("Plant out", LocalDate.of(2027, 3, 2), "5 weeks before the last frost"),
                Triple("Sow outdoors", LocalDate.of(2027, 3, 9), "4 weeks before the last frost"),
            ),
            steps.map { Triple(it.label, it.date(frost), it.timing) },
        )
    }

    @Test
    fun `steps the library doesn't have are left out`() {
        val steps = sowingSteps(LibraryEntry(1, "Beans", directSowOffset = 1))
        assertEquals(listOf("Sow outdoors" to "1 week after the last frost"), steps.map { it.label to it.timing })
        assertEquals(emptyList<Any>(), sowingSteps(LibraryEntry(1, "Oak")))
        assertEquals(emptyList<Any>(), sowingSteps(null))
    }
}
