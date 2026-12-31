package com.gardenapp.feature.plant.list

import androidx.compose.foundation.ExperimentalFoundationApi
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.MoreVert
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Sync
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.gardenapp.core.ui.components.SkeletonList
import com.gardenapp.core.model.Garden
import com.gardenapp.core.model.Plant
import com.gardenapp.core.model.SyncChange
import com.gardenapp.feature.plant.list.components.FROST_SEASON_COLOR
import com.gardenapp.feature.plant.list.components.GanttChart
import com.gardenapp.feature.plant.list.components.PlantPicture
import com.gardenapp.feature.plant.list.components.groupByBed
import com.gardenapp.feature.plant.list.components.harvestCountdown
import com.gardenapp.feature.plant.list.components.matches
import java.time.LocalDate

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlantListScreen(
    onNavigateToDetail: (Int) -> Unit,
    onNavigateToCreate: () -> Unit,
    viewModel: PlantListViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }
    var query by rememberSaveable { mutableStateOf("") }

    // On every visit, not once per ViewModel: the tab bar keeps the ViewModel alive, so
    // changes made elsewhere would otherwise not show until the app restarts.
    LaunchedEffect(Unit) { viewModel.refresh() }

    LaunchedEffect(uiState.error) {
        uiState.error?.let { snackbarHostState.showSnackbar(it); viewModel.dismissError() }
    }

    // Sync dialog
    if (uiState.syncOpen) {
        SyncDialog(
            changes = uiState.syncChanges,
            selected = uiState.syncSelected,
            loading = uiState.syncLoading,
            applying = uiState.syncApplying,
            onToggle = viewModel::toggleSyncItem,
            onToggleAll = viewModel::toggleAllSync,
            onApply = viewModel::applySync,
            onDismiss = viewModel::dismissSync,
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("Plants", fontWeight = FontWeight.Bold) },
                actions = {
                    IconButton(onClick = viewModel::openSync) {
                        Icon(Icons.Default.Sync, "Sync with beds")
                    }
                },
            )
        },
        floatingActionButton = {
            FloatingActionButton(onClick = onNavigateToCreate) {
                Icon(Icons.Default.Add, "Add plant")
            }
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Column(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            val tabs = PlantTab.entries
            TabRow(selectedTabIndex = tabs.indexOf(uiState.tab)) {
                tabs.forEach { tab ->
                    Tab(
                        selected = uiState.tab == tab,
                        onClick = { viewModel.selectTab(tab) },
                        text = { Text(tab.name) },
                    )
                }
            }

            OutlinedTextField(
                value = query,
                onValueChange = { query = it },
                placeholder = { Text("Search by name, type or bed") },
                leadingIcon = { Icon(Icons.Default.Search, null) },
                trailingIcon = {
                    if (query.isNotEmpty()) {
                        IconButton(onClick = { query = "" }) { Icon(Icons.Default.Close, "Clear search") }
                    }
                },
                singleLine = true,
                modifier = Modifier.fillMaxWidth().padding(horizontal = 12.dp, vertical = 8.dp),
            )

            val found = remember(uiState.plants, query) { uiState.plants.filter { it.matches(query) } }
            when {
                uiState.isLoading && uiState.plants.isEmpty() -> {
                    SkeletonList()
                }
                else -> {
                    when (uiState.tab) {
                        PlantTab.Timeline -> GanttTab(
                            plants = found,
                            gardens = uiState.gardens,
                            searching = query.isNotBlank(),
                        )
                        else -> {
                            val filtered = found.filter { matchesTab(it, uiState.tab) }
                            PlantTabList(
                                plants = filtered,
                                gardens = uiState.gardens,
                                emptyMessage = if (query.isBlank()) emptyMessage(uiState.tab)
                                else "No match in ${uiState.tab.name}",
                                onPlantClick = onNavigateToDetail,
                                onDeletePlant = viewModel::deletePlant,
                            )
                        }
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalFoundationApi::class)
@Composable
private fun PlantTabList(
    plants: List<Plant>,
    gardens: List<Garden>,
    emptyMessage: String,
    onPlantClick: (Int) -> Unit,
    onDeletePlant: (Int) -> Unit,
) {
    if (plants.isEmpty()) {
        Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
            Text(
                emptyMessage,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        return
    }

    val groups = remember(plants, gardens) { groupByBed(plants, gardens) }
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 8.dp),
    ) {
        groups.forEach { group ->
            stickyHeader(key = group.heading) {
                Text(
                    group.heading,
                    style = MaterialTheme.typography.labelLarge,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier
                        .fillMaxWidth()
                        .background(MaterialTheme.colorScheme.surfaceVariant)
                        .padding(horizontal = 16.dp, vertical = 8.dp),
                )
            }
            // A plant in two beds is listed twice, so its id alone isn't a unique key.
            items(group.plants, key = { "${group.heading}/${it.id}" }) { plant ->
                PlantRow(plant = plant, onClick = { onPlantClick(plant.id) }, onDelete = { onDeletePlant(plant.id) })
                HorizontalDivider()
            }
        }
    }
}

@Composable
private fun PlantRow(plant: Plant, onClick: () -> Unit, onDelete: () -> Unit) {
    var showMenu by remember { mutableStateOf(false) }
    var showConfirm by remember { mutableStateOf(false) }

    if (showConfirm) {
        AlertDialog(
            onDismissRequest = { showConfirm = false },
            title = { Text("Remove plant?") },
            text = { Text("Delete \"${plant.name}\"?") },
            confirmButton = { TextButton(onClick = { showConfirm = false; onDelete() }) { Text("Delete") } },
            dismissButton = { TextButton(onClick = { showConfirm = false }) { Text("Cancel") } },
        )
    }

    ListItem(
        leadingContent = { PlantPicture(plant.imageFilename) },
        headlineContent = {
            Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                Text(plant.name, fontWeight = FontWeight.Medium)
                plant.successionLabel?.let { label ->
                    Badge(containerColor = MaterialTheme.colorScheme.secondaryContainer) {
                        Text(label, color = MaterialTheme.colorScheme.onSecondaryContainer)
                    }
                }
            }
        },
        supportingContent = {
            val parts = listOfNotNull(
                plant.type?.replaceFirstChar(Char::uppercase),
                plant.plantedDate?.let { "Planted $it" },
            )
            val harvest = harvestCountdown(plant, LocalDate.now())
            if (parts.isNotEmpty() || harvest != null) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    if (parts.isNotEmpty()) Text(parts.joinToString(" · "))
                    harvest?.let {
                        LinearProgressIndicator(
                            progress = { it.progress },
                            trackColor = MaterialTheme.colorScheme.surfaceVariant,
                            drawStopIndicator = {},
                            modifier = Modifier.fillMaxWidth(),
                        )
                        Text(it.label, style = MaterialTheme.typography.bodySmall)
                    }
                }
            }
        },
        trailingContent = {
            Row(verticalAlignment = Alignment.CenterVertically) {
                plant.status?.let {
                    Badge(containerColor = statusContainerColor(it)) { Text(it) }
                }
                Box {
                    IconButton(onClick = { showMenu = true }) {
                        Icon(Icons.Default.MoreVert, "More options for ${plant.name}")
                    }
                    DropdownMenu(expanded = showMenu, onDismissRequest = { showMenu = false }) {
                        DropdownMenuItem(
                            text = { Text("Delete plant", color = MaterialTheme.colorScheme.error) },
                            leadingIcon = { Icon(Icons.Default.Delete, null, tint = MaterialTheme.colorScheme.error) },
                            onClick = { showMenu = false; showConfirm = true },
                        )
                    }
                }
            }
        },
        modifier = Modifier.clickable(onClick = onClick),
    )
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun GanttTab(plants: List<Plant>, gardens: List<Garden>, searching: Boolean) {
    Column(modifier = Modifier.fillMaxSize().padding(8.dp)) {
        // Legend
        FlowRow(horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(bottom = 8.dp)) {
            LegendDot(color = androidx.compose.ui.graphics.Color(0xFFFF5722), label = "Today")
            if (gardens.any { it.lastFrostDate != null }) LegendDot(color = androidx.compose.ui.graphics.Color(0xFF2196F3), label = "Last frost")
            if (gardens.any { it.firstFrostDate != null }) LegendDot(color = androidx.compose.ui.graphics.Color(0xFFFF9800), label = "First frost")
            if (gardens.any { it.lastFrostDate != null && it.firstFrostDate != null }) {
                LegendDot(color = FROST_SEASON_COLOR, label = "Frost season")
            }
        }
        if (plants.none { it.plantedDate != null }) {
            Box(modifier = Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Text(
                    if (searching) "No match with a planted date" else "Add a planted date to plants to see them here",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        } else {
            GanttChart(
                plants = plants.filter { it.plantedDate != null },
                gardens = gardens,
                modifier = Modifier.fillMaxWidth(),
            )
        }
    }
}

@Composable
private fun LegendDot(color: androidx.compose.ui.graphics.Color, label: String) {
    Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
        Surface(modifier = Modifier.size(8.dp), shape = MaterialTheme.shapes.small, color = color) {}
        Text(label, style = MaterialTheme.typography.labelSmall)
    }
}

@Composable
private fun statusContainerColor(status: String) = when (status.lowercase()) {
    "growing", "active" -> MaterialTheme.colorScheme.primaryContainer
    "harvested" -> MaterialTheme.colorScheme.secondaryContainer
    "planning", "seeded" -> MaterialTheme.colorScheme.tertiaryContainer
    else -> MaterialTheme.colorScheme.surfaceVariant
}

private fun matchesTab(plant: Plant, tab: PlantTab): Boolean = when (tab) {
    PlantTab.Planning -> plant.status == null || plant.status in setOf("planning", "seeded", "germinated", "seedling")
    PlantTab.Growing -> plant.status in setOf("growing", "active", "transplanted")
    PlantTab.Reminders -> {
        val harvest = plant.expectedHarvest?.takeIf { plant.status != "harvested" } ?: return false
        try {
            val days = java.time.temporal.ChronoUnit.DAYS.between(LocalDate.now(), LocalDate.parse(harvest))
            days in 0..30
        } catch (e: Exception) { false }
    }
    PlantTab.Timeline -> true
}

private fun emptyMessage(tab: PlantTab) = when (tab) {
    PlantTab.Planning -> "No plants in planning — tap + to add one"
    PlantTab.Growing -> "No plants currently growing"
    PlantTab.Reminders -> "No harvests due in the next 30 days"
    PlantTab.Timeline -> ""
}

@Composable
private fun SyncDialog(
    changes: List<SyncChange>,
    selected: Set<Int>,
    loading: Boolean,
    applying: Boolean,
    onToggle: (Int) -> Unit,
    onToggleAll: () -> Unit,
    onApply: () -> Unit,
    onDismiss: () -> Unit,
) {
    AlertDialog(
        onDismissRequest = onDismiss,
        title = { Text("Sync with beds") },
        text = {
            when {
                loading -> Box(modifier = Modifier.fillMaxWidth(), contentAlignment = Alignment.Center) {
                    CircularProgressIndicator()
                }
                changes.isEmpty() -> Text("Everything is in sync — no differences found.")
                else -> Column(
                    modifier = Modifier.verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(4.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("${changes.size} difference${if (changes.size != 1) "s" else ""} found",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                        TextButton(onClick = onToggleAll) {
                            Text(if (selected.size == changes.size) "Deselect all" else "Select all",
                                style = MaterialTheme.typography.labelSmall)
                        }
                    }
                    changes.forEachIndexed { i, change ->
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            Checkbox(checked = selected.contains(i), onCheckedChange = { onToggle(i) })
                            Column(modifier = Modifier.weight(1f)) {
                                Text(change.plantName, style = MaterialTheme.typography.bodySmall, fontWeight = FontWeight.Medium)
                                val fieldLabel = if (change.field == "last_watered") "💧 Last watered" else "🌿 Last fertilized"
                                val dirLabel = if (change.direction == "bed_to_plant") "Bed → Plant" else "Plant → Beds"
                                Text("$fieldLabel · $dirLabel", style = MaterialTheme.typography.labelSmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant)
                                Text(
                                    "${change.plantValue ?: "—"} → ${change.proposedValue ?: "—"}",
                                    style = MaterialTheme.typography.labelSmall,
                                )
                            }
                        }
                    }
                }
            }
        },
        confirmButton = {
            if (changes.isNotEmpty()) {
                Button(
                    onClick = onApply,
                    enabled = selected.isNotEmpty() && !applying,
                ) {
                    if (applying) CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                    else Text("Apply ${selected.size}")
                }
            }
        },
        dismissButton = {
            TextButton(onClick = onDismiss) { Text("Close") }
        },
    )
}
