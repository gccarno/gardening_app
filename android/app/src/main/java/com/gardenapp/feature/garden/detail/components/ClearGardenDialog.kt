package com.gardenapp.feature.garden.detail.components

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.unit.dp
import com.gardenapp.core.model.ClearablePlant

/** Can't be undone, so the button stays off until the last box is ticked. */
@Composable
fun ClearGardenDialog(
    gardenName: String,
    plants: List<ClearablePlant>,
    onConfirm: (keep: Set<String>) -> Unit,
    onDismiss: () -> Unit,
) {
    var keep by remember { mutableStateOf(plants.filter { it.perennial }.map { it.name }.toSet()) }
    var sure by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Clear $gardenName?") },
        text = {
            Column {
                Column(
                    modifier = Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()),
                ) {
                    // First, so a long list can't push it out of sight
                    Text(
                        "Plants you don't tick come out of the beds and off the planner map, and are " +
                            "marked harvested. Their unfinished tasks, bed care details and health " +
                            "notes are deleted.",
                    )
                    Text(
                        "Keep these plants",
                        style = MaterialTheme.typography.titleSmall,
                        color = MaterialTheme.colorScheme.onSurface,
                        modifier = Modifier.padding(top = 16.dp),
                    )
                    Text("Ones that usually come back each year are ticked already.")
                    plants.forEach { plant ->
                        CheckRow(
                            text = if (plant.count > 1) "${plant.name} (${plant.count})" else plant.name,
                            checked = plant.name in keep,
                            onCheckedChange = { keep = if (it) keep + plant.name else keep - plant.name },
                        )
                    }
                    Text(
                        "Your beds, journal, seed trays and compost stay, and so do planned plants " +
                            "that aren't in a bed or on the map.",
                        modifier = Modifier.padding(vertical = 8.dp),
                    )
                }
                HorizontalDivider()
                CheckRow("I'm sure. This can't be undone.", sure) { sure = it }
            }
        },
        confirmButton = {
            TextButton(
                onClick = { onConfirm(keep) },
                enabled = sure,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text("Clear garden") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}

@Composable
private fun CheckRow(text: String, checked: Boolean, onCheckedChange: (Boolean) -> Unit) {
    Row(
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        modifier = Modifier
            .fillMaxWidth()
            .toggleable(value = checked, role = Role.Checkbox, onValueChange = onCheckedChange)
            .padding(vertical = 12.dp),
    ) {
        Checkbox(checked = checked, onCheckedChange = null)
        Text(text)
    }
}
