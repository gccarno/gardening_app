package com.gardenapp.feature.seeds

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.gardenapp.core.model.Seed
import com.gardenapp.core.ui.components.EmptyState
import com.gardenapp.feature.plant.list.components.PlantPicture
import java.time.LocalDate

internal val AMOUNTS = listOf("plenty" to "Plenty left", "some" to "Some left", "low" to "Nearly out")

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SeedsScreen(
    onBack: () -> Unit,
    viewModel: SeedsViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    val form = uiState.form
    var deleting by remember { mutableStateOf<Seed?>(null) }

    LaunchedEffect(uiState.message) {
        uiState.message?.let {
            snackbarHostState.showSnackbar(it, duration = SnackbarDuration.Long)
            viewModel.dismissMessage()
        }
    }
    BackHandler(enabled = form != null, onBack = viewModel::closeForm)

    deleting?.let { seed ->
        AlertDialog(
            onDismissRequest = { deleting = null },
            title = { Text("Delete these seeds?") },
            text = { Text("${seed.fullName} will be removed from your seeds. Plants already in a garden stay.") },
            confirmButton = {
                TextButton(onClick = { deleting = null; viewModel.delete(seed) }) {
                    Text("Delete", color = MaterialTheme.colorScheme.error)
                }
            },
            dismissButton = { TextButton(onClick = { deleting = null }) { Text("Cancel") } },
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = {
                    Text(
                        when {
                            form == null -> "My Seeds"
                            form.id == null -> "Add seeds"
                            else -> "Edit seeds"
                        },
                        fontWeight = FontWeight.Bold,
                    )
                },
                navigationIcon = {
                    IconButton(onClick = if (form == null) onBack else viewModel::closeForm) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back")
                    }
                },
            )
        },
        floatingActionButton = {
            if (form == null && uiState.loadError == null) {
                FloatingActionButton(onClick = { viewModel.openForm() }) { Icon(Icons.Default.Add, "Add seeds") }
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(Modifier.fillMaxSize().padding(innerPadding)) {
            when {
                form != null -> SeedFormContent(form, uiState.matches, uiState.isSaving, viewModel)
                uiState.seeds.isNotEmpty() -> SeedListContent(
                    uiState, viewModel::addToGarden, { viewModel.openForm(it) }, { deleting = it })
                uiState.isLoading -> CircularProgressIndicator(Modifier.align(Alignment.Center))
                uiState.loadError != null -> EmptyState(
                    title = "Your seeds couldn't be loaded",
                    subtitle = "This needs signal.",
                    actionLabel = "Try again",
                    onAction = viewModel::load,
                    modifier = Modifier.align(Alignment.Center),
                )
                else -> EmptyState(
                    title = "No seeds yet",
                    subtitle = "Add the packets you have, and see when to sow each one.",
                    modifier = Modifier.align(Alignment.Center),
                )
            }
        }
    }
}

private val Seed.fullName get() = if (variety == null) name else "$name ($variety)"

@Composable
private fun SeedListContent(
    uiState: SeedsUiState,
    onAdd: (Seed) -> Unit,
    onEdit: (Seed) -> Unit,
    onDelete: (Seed) -> Unit,
) {
    val today = LocalDate.now()
    val groups = remember(uiState.seeds, today) { groupSeeds(uiState.seeds, today) }
    LazyColumn(
        modifier = Modifier.testTag("seed-list"),
        // Room for the add button below the last card.
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 88.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        if (!uiState.hasFrostDate) {
            item { Hint("Sowing dates need this garden's last frost date. You can add it by editing the garden.") }
        }
        groups.forEach { group ->
            if (uiState.hasFrostDate) {
                item(key = group.title) {
                    Text(group.title, style = MaterialTheme.typography.titleMedium, modifier = Modifier.padding(top = 8.dp))
                    if (group.title == NO_DATES) {
                        Hint("Edit one to pick its plant from the library, or to add the dates on its packet.")
                    }
                }
            }
            items(group.seeds, key = { it.id }) { seed ->
                SeedCard(seed, sowingText(seed, today), uiState.busySeedId == null, onAdd, onEdit, onDelete)
            }
        }
    }
}

@Composable
internal fun Hint(text: String) =
    Text(text, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.onSurfaceVariant)

@Composable
private fun SeedCard(
    seed: Seed,
    sowing: String?,
    enabled: Boolean,
    onAdd: (Seed) -> Unit,
    onEdit: (Seed) -> Unit,
    onDelete: (Seed) -> Unit,
) {
    Card(Modifier.fillMaxWidth()) {
        Column(Modifier.padding(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                PlantPicture(seed.imageFilename)
                Column(Modifier.weight(1f)) {
                    Text(seed.fullName, style = MaterialTheme.typography.titleSmall)
                    sowing?.let { Text(it, style = MaterialTheme.typography.bodyMedium) }
                    Hint(
                        listOfNotNull(
                            AMOUNTS.toMap()[seed.amount],
                            seed.packetYear?.let { "packed for $it" },
                            seed.notes,
                        ).joinToString(" · "),
                    )
                }
            }
            Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
                TextButton(onClick = { onAdd(seed) }, enabled = enabled, modifier = Modifier.testTag("add-seed-${seed.id}")) { Text("Add to garden") }
                Spacer(Modifier.weight(1f))
                IconButton(onClick = { onEdit(seed) }) { Icon(Icons.Default.Edit, "Edit ${seed.name}") }
                IconButton(onClick = { onDelete(seed) }, enabled = enabled) {
                    Icon(Icons.Default.Delete, "Delete ${seed.name}")
                }
            }
        }
    }
}
