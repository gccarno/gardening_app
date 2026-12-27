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

/** Can't be undone, so the button stays off until the box is ticked. */
@Composable
fun ClearGardenDialog(gardenName: String, onConfirm: () -> Unit, onDismiss: () -> Unit) {
    var sure by remember { mutableStateOf(false) }
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Clear $gardenName?") },
        text = {
            Column(
                modifier = Modifier.verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                Text(
                    "This takes every plant out of the beds and off the planner map, including ones " +
                        "that come back each year, and marks them harvested. Their unfinished tasks, " +
                        "bed care details and health notes are deleted.",
                )
                Text("Your beds, journal, seed trays and compost stay, and so do planned plants that aren't in a bed or on the map.")
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(12.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .toggleable(value = sure, role = Role.Checkbox, onValueChange = { sure = it })
                        .padding(vertical = 12.dp),
                ) {
                    Checkbox(checked = sure, onCheckedChange = null)
                    Text("I'm sure. This can't be undone.")
                }
            }
        },
        confirmButton = {
            TextButton(
                onClick = onConfirm,
                enabled = sure,
                colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
            ) { Text("Clear garden") }
        },
        dismissButton = { TextButton(onClick = onDismiss) { Text("Cancel") } },
    )
}
