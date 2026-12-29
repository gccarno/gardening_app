package com.gardenapp.core.offline

import com.gardenapp.core.database.entities.PendingChangeEntity
import com.gardenapp.core.model.BedGridResponse
import com.gardenapp.core.model.DashboardData
import com.gardenapp.core.model.Plant
import com.gardenapp.core.model.PlantDetail
import com.gardenapp.core.model.Task
import com.gardenapp.core.model.WateringStatus

/**
 * What can be changed without signal, and how a waiting change looks on screen.
 *
 * The caches keep holding what the server said, with waiting changes laid over the top
 * when they are read. So a refresh can't hide one, and one the server turns down simply
 * stops showing.
 */
private const val TASK = "task"
private const val PLANT = "plant"
private const val BED = "bed"
private const val DONE = "done"

fun taskChange(task: Task, completed: Boolean, day: String) = PendingChangeEntity(
    "$TASK/${task.id}", TASK, task.id, if (completed) DONE else "open", day,
    label = "\"${task.title}\" ${if (completed) "done" else "reopened"}",
)

fun plantChange(id: Int, name: String, status: String, day: String) = PendingChangeEntity(
    "$PLANT/$id", PLANT, id, status, day, label = "$name marked as $status",
)

/** Keyed by day as well: watering on Monday and on Tuesday are two waterings. */
fun wateringChange(bedId: Int, bedName: String, day: String) = PendingChangeEntity(
    "$BED/$bedId/$day", BED, bedId, "", day, label = "$bedName watered",
)

val PendingChangeEntity.isTask get() = kind == TASK
val PendingChangeEntity.isPlant get() = kind == PLANT
val PendingChangeEntity.isWatering get() = kind == BED
val PendingChangeEntity.isDone get() = value == DONE

private fun List<PendingChangeEntity>.forTask(id: Int) = lastOrNull { it.isTask && it.targetId == id }
private fun List<PendingChangeEntity>.forPlant(id: Int) = lastOrNull { it.isPlant && it.targetId == id }

fun Task.with(changes: List<PendingChangeEntity>): Task {
    val change = changes.forTask(id) ?: return this
    return copy(completed = change.isDone, completedDate = change.day.takeIf { change.isDone })
}

fun Plant.with(changes: List<PendingChangeEntity>): Plant {
    val change = changes.forPlant(id) ?: return this
    return copy(status = change.value, plantedDate = change.plantedDate(plantedDate))
}

fun PlantDetail.with(changes: List<PendingChangeEntity>): PlantDetail {
    val change = changes.forPlant(id) ?: return this
    return copy(status = change.value, plantedDate = change.plantedDate(plantedDate))
}

/** The server fills this in the same way. */
private fun PendingChangeEntity.plantedDate(current: String?) =
    current ?: day.takeIf { value == "growing" }

fun BedGridResponse.with(changes: List<PendingChangeEntity>): BedGridResponse {
    val day = changes.filter { it.isWatering && it.targetId == bed.id }.maxOfOrNull { it.day } ?: return this
    return copy(bed = bed.copy(lastWatered = maxOf(bed.lastWatered ?: day, day)))
}

fun DashboardData.with(changes: List<PendingChangeEntity>) =
    copy(upcomingTasks = upcomingTasks.filterNot { changes.forTask(it.id)?.isDone == true })

fun WateringStatus.with(changes: List<PendingChangeEntity>) =
    copy(beds = beds.filterNot { bed -> changes.any { it.isWatering && it.targetId == bed.bedId } })
