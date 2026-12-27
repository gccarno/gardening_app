package com.gardenapp.feature.plant.list.components

import com.gardenapp.core.model.Garden
import com.gardenapp.core.model.Plant
import java.time.LocalDate
import java.time.MonthDay

/** A line of the timeline: a bed's heading, or a plant under it. */
sealed interface TimelineRow {
    data class Heading(val text: String) : TimelineRow
    data class PlantLine(val plant: Plant) : TimelineRow
}

/**
 * Plants under the bed they grow in, earliest planted first; those without a bed come last.
 * A plant in two beds is listed under both. Bed names can repeat between gardens, so with
 * several gardens the heading names the garden too.
 */
fun timelineRows(plants: List<Plant>, gardens: List<Garden>): List<TimelineRow> {
    val gardenNames = gardens.associate { it.id to it.name }
    val (inBeds, loose) = plants.sortedBy { it.plantedDate }.partition { it.bedNames.isNotEmpty() }
    val beds = inBeds
        .flatMap { plant -> plant.bedNames.distinct().map { bed -> (bed to plant.gardenId) to plant } }
        .groupBy({ it.first }, { it.second })
        .map { (key, group) ->
            val (bed, gardenId) = key
            val garden = gardenNames[gardenId]?.takeIf { gardens.size > 1 }
            listOfNotNull(bed, garden).joinToString(" · ") to group
        }
        .sortedBy { it.first }
    val groups = if (loose.isEmpty()) beds else beds + ("Not in a bed" to loose)
    return groups.flatMap { (heading, group) ->
        listOf(TimelineRow.Heading(heading)) + group.map { TimelineRow.PlantLine(it) }
    }
}

/** Garden frost dates come as "2026-04-20" or "04-20"; only the day matters, it recurs every year. */
fun parseFrostDay(date: String?): MonthDay? = try {
    date?.let { MonthDay.parse("--" + it.takeLast(5)) }
} catch (e: Exception) {
    null
}

/** Each stretch from a first frost to the last frost that follows it, touching [from]..[to]. */
fun frostSeasons(lastFrost: MonthDay, firstFrost: MonthDay, from: LocalDate, to: LocalDate): List<ClosedRange<LocalDate>> =
    (from.year - 1..to.year).map { year ->
        firstFrost.atYear(year)..lastFrost.atYear(if (lastFrost < firstFrost) year + 1 else year)
    }.filter { it.endInclusive >= from && it.start <= to }
