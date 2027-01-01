package com.gardenapp.feature.seeds

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.PickVisualMediaRequest
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import coil.compose.AsyncImage
import com.gardenapp.core.model.LibraryListEntry
import com.gardenapp.feature.plant.list.components.plantImageUrl

@Composable
internal fun SeedFormContent(
    form: SeedForm,
    matches: List<LibraryListEntry>,
    isSaving: Boolean,
    viewModel: SeedsViewModel,
) {
    val picker = rememberLauncherForActivityResult(ActivityResultContracts.PickVisualMedia()) { uri ->
        if (uri != null) viewModel.editForm { it.copy(newPhoto = uri, removePhoto = false) }
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .imePadding()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column {
            OutlinedTextField(
                value = form.name,
                onValueChange = viewModel::setName,
                label = { Text("Plant *") },
                supportingText = {
                    Text(
                        if (form.libraryId != null) "✓ Linked to the plant library"
                        else "Pick a match to get its sowing dates, or keep your own name.",
                    )
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth(),
            )
            matches.forEach { entry ->
                ListItem(
                    headlineContent = { Text(entry.name) },
                    trailingContent = { entry.type?.let { Text(it) } },
                    modifier = Modifier.clickable { viewModel.pickPlant(entry) },
                )
            }
        }
        OutlinedTextField(
            value = form.variety,
            onValueChange = { v -> viewModel.editForm { it.copy(variety = v.take(100)) } },
            label = { Text("Variety") },
            singleLine = true,
            modifier = Modifier.fillMaxWidth(),
        )
        Column {
            Text("How much is left", style = MaterialTheme.typography.labelLarge)
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                AMOUNTS.forEach { (value, label) ->
                    FilterChip(
                        selected = form.amount == value,
                        onClick = { viewModel.editForm { it.copy(amount = value) } },
                        label = { Text(label) },
                    )
                }
            }
        }
        NumberField("Year on the packet", form.packetYear, form.yearError, Modifier.fillMaxWidth()) { v ->
            viewModel.editForm { it.copy(packetYear = v) }
        }

        val picture = form.newPhoto ?: form.photo?.takeIf { !form.removePhoto }?.let(::plantImageUrl)
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
            if (picture != null) {
                AsyncImage(
                    model = picture,
                    contentDescription = "Seed packet",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier.size(88.dp).clip(MaterialTheme.shapes.medium),
                )
            }
            OutlinedButton(onClick = {
                picker.launch(PickVisualMediaRequest(ActivityResultContracts.PickVisualMedia.ImageOnly))
            }) { Text(if (picture == null) "Add a photo" else "Change photo") }
            if (picture != null) {
                TextButton(onClick = { viewModel.editForm { it.copy(newPhoto = null, removePhoto = true) } }) {
                    Text("Remove")
                }
            }
        }

        OutlinedTextField(
            value = form.notes,
            onValueChange = { v -> viewModel.editForm { it.copy(notes = v) } },
            label = { Text("Notes") },
            minLines = 2,
            modifier = Modifier.fillMaxWidth(),
        )

        HorizontalDivider()
        Text("Sowing dates from the packet", style = MaterialTheme.typography.titleSmall)
        Hint("Leave these empty to use the plant library's dates.")
        NumberField("Indoors: weeks before the last frost", form.indoorWeeks, form.indoorError, Modifier.fillMaxWidth()) { v ->
            viewModel.editForm { it.copy(indoorWeeks = v) }
        }
        NumberField("Outdoors: weeks from the last frost", form.outdoorWeeks, form.outdoorError, Modifier.fillMaxWidth()) { v ->
            viewModel.editForm { it.copy(outdoorWeeks = v) }
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            listOf(true to "Before the frost", false to "After the frost").forEach { (before, label) ->
                FilterChip(
                    selected = form.outdoorsBefore == before,
                    onClick = { viewModel.editForm { it.copy(outdoorsBefore = before) } },
                    label = { Text(label) },
                )
            }
        }

        Button(
            onClick = viewModel::save,
            enabled = form.canSave && !isSaving,
            modifier = Modifier.fillMaxWidth(),
        ) { Text(if (isSaving) "Saving…" else "Save") }
    }
}

@Composable
private fun NumberField(
    label: String,
    value: String,
    isError: Boolean,
    modifier: Modifier,
    onChange: (String) -> Unit,
) {
    OutlinedTextField(
        value = value,
        onValueChange = { onChange(it.filter(Char::isDigit).take(4)) },
        label = { Text(label) },
        isError = isError,
        supportingText = if (isError) ({ Text("Check this number") }) else null,
        singleLine = true,
        keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
        modifier = modifier,
    )
}
