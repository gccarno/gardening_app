package com.gardenapp.feature.plant.detail.tabs

import com.gardenapp.core.model.LibraryEntry
import java.time.LocalDate
import kotlin.math.abs

/** [weeks] counts from the last frost; negative is before it. */
data class SowingStep(val label: String, val weeks: Int) {
    fun date(lastFrost: LocalDate): LocalDate = lastFrost.plusWeeks(weeks.toLong())

    val timing: String
        get() = when {
            weeks == 0 -> "at the last frost"
            else -> "${abs(weeks)} ${if (abs(weeks) == 1) "week" else "weeks"} ${if (weeks < 0) "before" else "after"} the last frost"
        }
}

/** The steps the library knows for this plant, in the order they happen. */
fun sowingSteps(entry: LibraryEntry?): List<SowingStep> = listOfNotNull(
    entry?.sowIndoorWeeks?.let { SowingStep("Start indoors", -it) },
    entry?.directSowOffset?.let { SowingStep("Sow outdoors", it) },
    entry?.transplantOffset?.let { SowingStep("Plant out", it) },
).sortedBy { it.weeks }
