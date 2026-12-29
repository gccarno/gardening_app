package com.gardenapp.core.offline

import com.gardenapp.core.database.entities.PendingChangeEntity
import com.gardenapp.core.model.BedGridResponse
import com.gardenapp.core.model.BedPlantDetail
import com.gardenapp.core.model.DashboardData
import com.gardenapp.core.model.DashboardTask
import com.gardenapp.core.model.JournalEntry
import com.gardenapp.core.model.JournalPage
import com.gardenapp.core.model.Plant
import com.gardenapp.core.model.PlantDetail
import com.gardenapp.core.model.Task
import com.gardenapp.core.model.WateringStatus
import kotlinx.serialization.encodeToString
import kotlinx.serialization.json.Json
import java.util.UUID
import kotlin.random.Random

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
private const val NEW_TASK = "new-task"
private const val NEW_NOTE = "new-note"
private const val CARE = "care"
private const val SEEN = "last_watered_seen"

/** For what is stored in [PendingChangeEntity.value]. An update may have dropped a field. */
private val stored = Json { ignoreUnknownKeys = true }

/** Until the server gives a new task or note its id, it has one below zero. */
private fun localId() = -Random.nextInt(1, Int.MAX_VALUE)
val Task.isUnsent get() = id < 0
val JournalEntry.isUnsent get() = id < 0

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

fun newTaskChange(task: Task, day: String): PendingChangeEntity {
    val local = task.copy(id = localId())
    return PendingChangeEntity("$NEW_TASK/${UUID.randomUUID()}", NEW_TASK, local.id, "", day, "").withTask(local)
}

/** The same new task, changed before it was sent. */
fun PendingChangeEntity.withTask(task: Task) = copy(
    value = stored.encodeToString(task), label = "New task \"${task.title}\"",
    createdAt = System.currentTimeMillis(),
)

fun newNoteChange(note: JournalEntry): PendingChangeEntity {
    val local = note.copy(id = localId())
    return PendingChangeEntity(
        "$NEW_NOTE/${UUID.randomUUID()}", NEW_NOTE, local.id, stored.encodeToString(local), note.entryDate,
        label = "Journal entry \"${note.title}\"",
    )
}

/** [fields] as the care endpoint takes them; a null clears one. */
fun careChange(plant: BedPlantDetail, fields: Map<String, String?>, day: String): PendingChangeEntity {
    // Lets the server tell a late watering from a corrected one.
    val seen = if ("last_watered" in fields) mapOf(SEEN to plant.lastWatered) else emptyMap()
    return PendingChangeEntity(
        "$CARE/${plant.id}", CARE, plant.id, stored.encodeToString(fields + seen), day,
        label = "${plant.plantName} care details",
    )
}

/** Adds this to an [older] change of the same plant that is still waiting. */
fun PendingChangeEntity.onTopOf(older: PendingChangeEntity) = copy(
    value = stored.encodeToString(older.careFields + careFields + older.careFields.filterKeys { it == SEEN }),
)

val PendingChangeEntity.isNewTask get() = kind == NEW_TASK
val PendingChangeEntity.isNewNote get() = kind == NEW_NOTE
val PendingChangeEntity.isCare get() = kind == CARE
/** The server adds something with the same key only once. */
val PendingChangeEntity.clientKey get() = key.substringAfter('/')
val PendingChangeEntity.newTask get() = stored.decodeFromString<Task>(value)
val PendingChangeEntity.newNote get() = stored.decodeFromString<JournalEntry>(value)
val PendingChangeEntity.careFields get() = stored.decodeFromString<Map<String, String?>>(value)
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

/** In the order they were made: the bed may have been watered after a plant's date was changed. */
fun BedGridResponse.with(changes: List<PendingChangeEntity>) = changes.fold(this) { grid, change ->
    when {
        change.isWatering && change.targetId == bed.id -> grid.copy(
            bed = grid.bed.copy(lastWatered = latest(grid.bed.lastWatered, change.day)),
            placed = grid.placed.map { p ->
                p.copy(care = p.care?.let { it.copy(lastWatered = latest(it.lastWatered, change.day)) })
            },
        )
        change.isCare && grid.placed.any { it.id == change.targetId } -> grid.copy(
            bed = grid.bed.copy(lastWatered = latest(grid.bed.lastWatered, change.careFields["last_watered"])),
            placed = grid.placed.map { p ->
                if (p.id == change.targetId) p.copy(care = p.care?.with(change.careFields)) else p
            },
        )
        else -> grid
    }
}

private fun latest(a: String?, b: String?) = listOfNotNull(a, b).maxOrNull()

private fun BedPlantDetail.with(fields: Map<String, String?>): BedPlantDetail {
    fun pick(field: String, current: String?) = if (field in fields) fields[field] else current
    return copy(
        lastWatered = pick("last_watered", lastWatered),
        lastFertilized = pick("last_fertilized", lastFertilized),
        lastHarvest = pick("last_harvest", lastHarvest),
        healthNotes = pick("health_notes", healthNotes),
        stage = pick("stage", stage),
        plantedDate = pick("planted_date", plantedDate),
        transplantDate = pick("transplant_date", transplantDate),
        plantNotes = pick("plant_notes", plantNotes),
    )
}

/** Tasks added without signal, for the end of a list from the server. */
fun List<PendingChangeEntity>.newTasks() = filter { it.isNewTask }.map { it.newTask }

fun DashboardData.with(changes: List<PendingChangeEntity>, gardenId: Int): DashboardData {
    val open = upcomingTasks.filterNot { changes.forTask(it.id)?.isDone == true }
    return changes.newTasks().fold(copy(upcomingTasks = open)) { data, task -> data.adding(task, gardenId) }
}

fun DashboardData.adding(task: Task, gardenId: Int): DashboardData {
    if (task.gardenId != gardenId || task.completed) return this
    val all = upcomingTasks.filter { it.id != task.id } + DashboardTask(task.id, task.title, task.taskType, task.dueDate)
    // As the server does it: the next five, undated ones last.
    return copy(upcomingTasks = all.sortedWith(compareBy(nullsLast()) { it.dueDate }).take(5))
}

/** New notes go on the first page, by date like the rest. */
fun JournalPage.with(changes: List<PendingChangeEntity>, gardenId: Int): JournalPage {
    val new = changes.filter { it.isNewNote }.map { it.newNote }.filter { it.gardenId == gardenId }
    if (page != 1 || new.isEmpty()) return this
    return copy(total = total + new.size, entries = (new.reversed() + entries).sortedByDescending { it.entryDate })
}

fun WateringStatus.with(changes: List<PendingChangeEntity>) =
    copy(beds = beds.filterNot { bed -> changes.any { it.isWatering && it.targetId == bed.bedId } })
