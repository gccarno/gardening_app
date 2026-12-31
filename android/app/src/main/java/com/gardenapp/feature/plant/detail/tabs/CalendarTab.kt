package com.gardenapp.feature.plant.detail.tabs

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.gardenapp.core.model.Garden
import com.gardenapp.core.model.PlantDetail
import com.gardenapp.feature.plant.list.components.parseFrostDay
import java.time.LocalDate
import java.time.format.DateTimeFormatter

@Composable
fun CalendarTab(plant: PlantDetail, garden: Garden?) {
    val steps = sowingSteps(plant.library)
    if (steps.isEmpty() && plant.tasks.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                "No sowing dates or tasks for this plant",
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    val (completed, pending) = plant.tasks.partition { it.completed }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(16.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (steps.isNotEmpty()) {
            item { SowingCard(steps, garden) }
        }
        if (pending.isNotEmpty()) {
            item { Text("Upcoming", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold) }
            items(pending) { task ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(task.title, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                            task.taskType?.let { Text(it, style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant) }
                        }
                        task.dueDate?.let {
                            Text(it, style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.primary)
                        }
                    }
                }
            }
        }
        if (completed.isNotEmpty()) {
            item { Spacer(Modifier.height(8.dp)) }
            item { Text("Completed", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold) }
            items(completed) { task ->
                ListItem(
                    headlineContent = { Text(task.title, color = MaterialTheme.colorScheme.onSurfaceVariant) },
                    supportingContent = { task.dueDate?.let { Text(it) } },
                )
            }
        }
    }
}

@Composable
private fun SowingCard(steps: List<SowingStep>, garden: Garden?) {
    // Not the server's ready-made dates: those use one frost date per zone, weeks off this garden's own.
    val lastFrost = parseFrostDay(garden?.lastFrostDate)?.atYear(LocalDate.now().year)
    val format = DateTimeFormatter.ofPattern("MMM d")
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
            Text("When to sow", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
            steps.forEach { step ->
                Row(modifier = Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(step.label, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
                        Text(
                            step.timing.replaceFirstChar(Char::uppercase),
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                        )
                    }
                    lastFrost?.let {
                        Text(
                            step.date(it).format(format),
                            style = MaterialTheme.typography.titleSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
            Text(
                if (lastFrost != null) "Based on the average last frost in ${garden?.name}: ${lastFrost.format(format)}."
                else "To see dates, this plant needs a garden with a last frost date. Adding a ZIP code to the garden looks it up.",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}
