package com.gardenapp.feature.dashboard.components

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gardenapp.core.model.BedWatering
import com.gardenapp.core.model.DashboardTask
import com.gardenapp.core.model.TaskType
import com.gardenapp.core.model.WateringStatus
import com.gardenapp.core.util.DateUtil

/** Beds the watering engine says to water today, most urgent first. */
@Composable
fun BedsToWaterCard(
    watering: WateringStatus,
    busyBedIds: Set<Int>,
    onWater: (BedWatering) -> Unit,
    onBedClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val beds = watering.beds.filter { it.needsWater }
    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("Water today", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            if (beds.isEmpty()) {
                Text(
                    "No beds need water today",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            } else if (!watering.hasWeatherData) {
                Text(
                    "No recent weather for this garden, so rain isn't counted.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            beds.forEach { bed ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Column(modifier = Modifier.weight(1f).clickable { onBedClick(bed.bedId) }.padding(vertical = 4.dp)) {
                        Text(bed.bedName, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(
                            bed.recommendation,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    Button(
                        onClick = { onWater(bed) },
                        enabled = bed.bedId !in busyBedIds,
                        modifier = Modifier.testTag("water-bed-${bed.bedId}"),
                    ) { Text("Water") }
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

/** Tasks due today or overdue, out of the next few in [tasks]. */
@Composable
fun TasksDueCard(
    tasks: List<DashboardTask>,
    busyTaskIds: Set<Int>,
    onComplete: (DashboardTask) -> Unit,
    onSeeAll: () -> Unit,
    onTaskClick: (Int) -> Unit,
    modifier: Modifier = Modifier,
) {
    val (due, later) = tasks.partition { task -> DateUtil.daysUntil(task.dueDate)?.let { it <= 0 } == true }
    Card(modifier = modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text("Tasks due", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                TextButton(onClick = onSeeAll) { Text("See all") }
            }

            if (due.isEmpty()) {
                val next = later.firstOrNull { it.dueDate != null }
                Text(
                    "Nothing due today" +
                        (next?.let { ". Next: ${it.title}, ${DateUtil.relativeDate(it.dueDate).lowercase()}" } ?: ""),
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            due.forEach { task ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(
                        checked = task.id in busyTaskIds,
                        onCheckedChange = { onComplete(task) },
                        enabled = task.id !in busyTaskIds,
                        modifier = Modifier.testTag("complete-task-${task.id}")
                            .semantics { contentDescription = "Complete ${task.title}" },
                    )
                    TaskRow(task = task, onClick = { onTaskClick(task.id) })
                }
                HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            }
        }
    }
}

@Composable
private fun TaskRow(task: DashboardTask, onClick: () -> Unit) {
    Row(
        modifier = Modifier.fillMaxWidth().clickable(onClick = onClick).padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        val taskType = TaskType.from(task.taskType)
        Surface(
            shape = MaterialTheme.shapes.extraSmall,
            color = MaterialTheme.colorScheme.secondaryContainer,
            modifier = Modifier.size(32.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Text(taskTypeEmoji(taskType), style = MaterialTheme.typography.bodyMedium)
            }
        }
        Column(modifier = Modifier.weight(1f)) {
            Text(task.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
            val subtitle = buildList {
                task.plantName?.let { add(it) }
                task.dueDate?.let { add(DateUtil.relativeDate(it)) }
            }.joinToString(" · ")
            if (subtitle.isNotEmpty()) {
                Text(subtitle, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
            }
        }
        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = MaterialTheme.colorScheme.onSurfaceVariant)
    }
}

private fun taskTypeEmoji(type: TaskType): String = when (type) {
    TaskType.SEEDING -> "🌱"
    TaskType.TRANSPLANTING -> "🌿"
    TaskType.WATERING -> "💧"
    TaskType.FERTILIZING -> "🪴"
    TaskType.MULCHING -> "🍂"
    TaskType.WEEDING -> "🌾"
    TaskType.HARVEST -> "🥕"
    TaskType.OTHER -> "📋"
}
