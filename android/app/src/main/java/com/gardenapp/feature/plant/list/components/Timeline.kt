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

/** Plants that share a bed, or have none. [heading] is unique within a list. */
data class BedGroup(val heading: String, val plants: List<Plant>)

/**
 * Plants under the bed they grow in, kept in the order given; those without a bed come last.
 * A plant in two beds is listed under both. Bed names can repeat between gardens, so with
 * several gardens the heading names the garden too.
 */
fun groupByBed(plants: List<Plant>, gardens: List<Garden>): List<BedGroup> {
    val gardenNames = gardens.associate { it.id to it.name }
    val (inBeds, loose) = plants.partition { it.bedNames.isNotEmpty() }
    val beds = inBeds
        .flatMap { plant ->
            val garden = gardenNames[plant.gardenId]?.takeIf { gardens.size > 1 }
            plant.bedNames.distinct().map { bed -> listOfNotNull(bed, garden).joinToString(" · ") to plant }
        }
        .groupBy({ it.first }, { it.second })
        .map { (heading, group) -> BedGroup(heading, group) }
        .sortedBy { it.heading }
    return if (loose.isEmpty()) beds else beds + BedGroup("Not in a bed", loose)
}

/** The timeline's lines: each bed with its plants, earliest planted first. */
fun timelineRows(plants: List<Plant>, gardens: List<Garden>): List<TimelineRow> =
    groupByBed(plants.sortedBy { it.plantedDate }, gardens).flatMap { group ->
        listOf(TimelineRow.Heading(group.heading)) + group.plants.map { TimelineRow.PlantLine(it) }
    }

/** Whether every word of [query] appears in the plant's name, type or beds. */
fun Plant.matches(query: String): Boolean {
    val text = (listOfNotNull(name, type) + bedNames).joinToString(" ")
    return query.trim().split(Regex("\\s+")).all { text.contains(it, ignoreCase = true) }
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
