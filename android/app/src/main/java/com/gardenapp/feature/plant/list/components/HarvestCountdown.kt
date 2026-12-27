package com.gardenapp.feature.plant.list.components

import com.gardenapp.core.model.Plant
import com.gardenapp.core.util.DateUtil
import java.time.LocalDate
import java.time.temporal.ChronoUnit

/** [progress] runs from 0 when planted to 1 at the expected harvest. */
data class HarvestCountdown(val progress: Float, val label: String)

/** Null when the plant isn't in the ground yet, is harvested, or has no known harvest date. */
fun harvestCountdown(plant: Plant, today: LocalDate): HarvestCountdown? {
    val planted = DateUtil.parseDate(plant.plantedDate) ?: return null
    if (plant.status == "harvested" || planted > today) return null
    val harvest = DateUtil.parseDate(plant.expectedHarvest)
        ?: plant.daysToHarvest?.let { planted.plusDays(it.toLong()) }
        ?: return null
    val left = ChronoUnit.DAYS.between(today, harvest)
    val total = ChronoUnit.DAYS.between(planted, harvest)
    fun days(n: Long) = if (n == 1L) "1 day" else "$n days"
    return HarvestCountdown(
        progress = if (left <= 0) 1f else 1f - left.toFloat() / total,
        label = when {
            left > 0 -> "${days(left)} to harvest"
            left == 0L -> "Harvest due today"
            else -> "Harvest due ${days(-left)} ago"
        },
    )
}
