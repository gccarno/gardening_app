package com.gardenapp.feature.bed.detail

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.Info
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.gardenapp.core.ui.components.CacheStatusLine
import com.gardenapp.core.util.DateUtil
import java.time.LocalDate
import com.gardenapp.core.ui.components.SkeletonCard
import com.gardenapp.core.ui.components.SkeletonLine
import com.gardenapp.feature.bed.detail.components.CareTrackingSheet
import com.gardenapp.feature.bed.detail.components.PlantGrid
import com.gardenapp.feature.bed.detail.components.PlantPickerSheet

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun BedDetailScreen(
    onBack: () -> Unit,
    onEdit: (Int) -> Unit,
    viewModel: BedDetailViewModel = hiltViewModel(),
) {
    val uiState by viewModel.uiState.collectAsState()
    val snackbarHostState = remember { SnackbarHostState() }

    LaunchedEffect(uiState.error) {
        uiState.error?.let { snackbarHostState.showSnackbar(it); viewModel.dismissError() }
    }
    LaunchedEffect(uiState.message) {
        uiState.message?.let {
            val result = snackbarHostState.showSnackbar(
                message = it,
                actionLabel = "Undo".takeIf { uiState.wateringUndo != null },
                duration = if (uiState.wateringUndo != null) SnackbarDuration.Long else SnackbarDuration.Short,
            )
            if (result == SnackbarResult.ActionPerformed) viewModel.undoWatering() else viewModel.dismissMessage()
        }
    }

    // Plant picker sheet
    if (uiState.showPickerForCell != null) {
        PlantPickerSheet(
            query = uiState.pickerQuery,
            results = uiState.pickerResults,
            isLoading = uiState.pickerLoading,
            onlySeeds = uiState.pickerOnlySeeds,
            failed = uiState.pickerFailed,
            onQueryChange = viewModel::onPickerQueryChange,
            onOnlySeedsChange = viewModel::onPickerOnlySeedsChange,
            onSelect = viewModel::onLibraryEntrySelected,
            onDismiss = viewModel::dismissPicker,
        )
    }

    // Confirm plant removal (long press)
    uiState.pendingRemoval?.let { gp ->
        AlertDialog(
            onDismissRequest = viewModel::dismissRemoval,
            title = { Text("Remove Plant") },
            text = { Text("Remove \"${gp.plantName}\" from this bed?") },
            confirmButton = {
                TextButton(
                    onClick = viewModel::confirmRemoval,
                    colors = ButtonDefaults.textButtonColors(contentColor = MaterialTheme.colorScheme.error),
                ) { Text("Remove") }
            },
            dismissButton = { TextButton(onClick = viewModel::dismissRemoval) { Text("Cancel") } },
        )
    }

    // Crop-rotation or poor-neighbor conflict for the plant being placed
    uiState.pendingPlacement?.let { entry ->
        AlertDialog(
            onDismissRequest = viewModel::dismissPlacement,
            title = { Text("Check before planting") },
            text = { Text(uiState.placementWarning ?: "This family already grows in this bed.") },
            confirmButton = {
                TextButton(onClick = viewModel::confirmPlacement) { Text("Plant anyway") }
            },
            dismissButton = { TextButton(onClick = viewModel::dismissPlacement) { Text("Cancel") } },
        )
    }

    // Care tracking sheet
    uiState.careSheetPlant?.let { bp ->
        CareTrackingSheet(
            plant = bp,
            lastWatered = uiState.careLastWatered,
            lastFertilized = uiState.careLastFertilized,
            lastHarvest = uiState.careLastHarvest,
            healthNotes = uiState.careHealthNotes,
            stage = uiState.careStage,
            plantedDate = uiState.carePlantedDate,
            transplantDate = uiState.careTransplantDate,
            plantNotes = uiState.carePlantNotes,
            isSaving = uiState.isSavingCare,
            observations = uiState.observations,
            healthScore = uiState.healthScore,
            obsLoading = uiState.obsLoading,
            obsUnavailable = uiState.obsUnavailable,
            showObsForm = uiState.showObsForm,
            obsType = uiState.obsType,
            obsSeverity = uiState.obsSeverity,
            obsNotes = uiState.obsNotes,
            onWateredChange = viewModel::onCareWateredChange,
            onFertilizedChange = viewModel::onCareFertilizedChange,
            onHarvestChange = viewModel::onCareHarvestChange,
            onNotesChange = viewModel::onCareNotesChange,
            onStageChange = viewModel::onCareStageChange,
            onPlantedDateChange = viewModel::onCarePlantedDateChange,
            onTransplantDateChange = viewModel::onCareTransplantDateChange,
            onPlantNotesChange = viewModel::onCarePlantNotesChange,
            onSave = viewModel::saveCare,
            onDismiss = viewModel::dismissCareSheet,
            onShowObsForm = viewModel::showObsForm,
            onDismissObsForm = viewModel::dismissObsForm,
            onObsTypeChange = viewModel::setObsType,
            onObsSeverityChange = viewModel::setObsSeverity,
            onObsNotesChange = viewModel::setObsNotes,
            onSubmitObs = viewModel::submitObservation,
            onDeleteObs = viewModel::deleteObservation,
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text(uiState.bed?.name ?: "Bed", fontWeight = FontWeight.Bold) },
                navigationIcon = {
                    IconButton(onClick = onBack) { Icon(Icons.AutoMirrored.Filled.ArrowBack, "Back") }
                },
                actions = {
                    uiState.bed?.let { bed ->
                        IconButton(onClick = { onEdit(bed.id) }) { Icon(Icons.Default.Edit, "Edit") }
                    }
                    IconButton(onClick = { viewModel.loadGrid(force = true) }) {
                        Icon(Icons.Default.Info, "Refresh")
                    }
                },
            )
        },
        snackbarHost = { SnackbarHost(snackbarHostState) },
    ) { innerPadding ->
        Box(modifier = Modifier.fillMaxSize().padding(innerPadding)) {
            when {
                uiState.isLoading && uiState.bed == null ->
                    Column(
                        modifier = Modifier.fillMaxWidth().padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        SkeletonCard()
                        SkeletonLine(height = 220.dp)
                    }

                uiState.bed != null -> {
                    val bed = uiState.bed!!
                    Column(
                        modifier = Modifier
                            .fillMaxSize()
                            .verticalScroll(rememberScrollState())
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        // Bed summary
                        Card(modifier = Modifier.fillMaxWidth()) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(4.dp),
                            ) {
                                Text(
                                    "${bed.widthFt.toInt()}ft × ${bed.heightFt.toInt()}ft · ${uiState.placed.size} plants",
                                    style = MaterialTheme.typography.bodyMedium,
                                )
                                if (uiState.placed.isNotEmpty()) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically,
                                    ) {
                                        Text(
                                            bed.lastWatered?.let { "Last watered: ${DateUtil.relativeDate(it)}" }
                                                ?: "Not watered yet",
                                            style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                                            modifier = Modifier.weight(1f),
                                        )
                                        Button(
                                            onClick = viewModel::waterBed,
                                            enabled = !uiState.isWatering,
                                            modifier = Modifier.testTag("water-bed"),
                                        ) { Text("Water this bed") }
                                    }
                                }
                            }
                        }

                        CacheStatusLine(
                            fetchedAt = uiState.gridFetchedAt,
                            isRefreshing = uiState.isLoading,
                            refreshFailed = uiState.refreshFailed,
                        )

                        // The grid
                        if (uiState.isLoading || uiState.isPlacing) {
                            LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
                        }

                        PlantGrid(
                            widthFt = bed.widthFt.toInt().coerceAtLeast(1),
                            heightFt = bed.heightFt.toInt().coerceAtLeast(1),
                            placed = uiState.placed,
                            onCellTap = viewModel::onCellTap,
                            onCellLongPress = viewModel::onCellLongPress,
                            modifier = Modifier.fillMaxWidth(),
                        )

                        // Instructions
                        Surface(
                            shape = MaterialTheme.shapes.small,
                            color = MaterialTheme.colorScheme.secondaryContainer,
                            modifier = Modifier.fillMaxWidth(),
                        ) {
                            Text(
                                "Tap empty cell to place a plant  ·  Tap plant to log care  ·  Long press to remove",
                                modifier = Modifier.padding(10.dp),
                                style = MaterialTheme.typography.bodySmall,
                            )
                        }

                        // Legend
                        if (uiState.placed.isNotEmpty()) {
                            PlantLegend(placed = uiState.placed)
                        }

                        // Soil moisture check-in
                        val todayReading = uiState.moistureCheckins
                            .firstOrNull { it.checkDate == DateUtil.formatDate(LocalDate.now()) }
                        Card(modifier = Modifier.fillMaxWidth().testTag("soil-moisture")) {
                            Column(
                                modifier = Modifier.padding(12.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                Text("Soil moisture", style = MaterialTheme.typography.titleSmall)
                                Text(
                                    "Stick a finger in the soil. Your reading teaches the watering advice what \"dry\" means here.",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                )
                                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                    listOf("dry" to "Dry", "ok" to "OK", "wet" to "Wet").forEach { (level, label) ->
                                        val selected = todayReading?.level == level
                                        val onClick = { viewModel.saveMoisture(level) }
                                        val mod = Modifier.weight(1f).testTag("moisture-$level")
                                        if (selected) {
                                            Button(onClick = onClick, enabled = !uiState.isSavingMoisture, modifier = mod) {
                                                Text(label)
                                            }
                                        } else {
                                            OutlinedButton(onClick = onClick, enabled = !uiState.isSavingMoisture, modifier = mod) {
                                                Text(label)
                                            }
                                        }
                                    }
                                }
                                if (uiState.moistureCheckins.isNotEmpty()) {
                                    Text(
                                        "Recent: " + uiState.moistureCheckins.take(5)
                                            .joinToString(" · ") { "${it.checkDate.drop(5)} ${it.level}" },
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                            }
                        }

                        // Rotation warnings
                        uiState.rotationWarnings?.let { rw ->
                            if (rw.familiesInBed.isNotEmpty()) {
                                RotationWarningsCard(rw.familiesInBed.map { "${it.family} (${it.plantName})" })
                            }
                        }

                        // Soil details
                        if (bed.soilNotes != null || bed.soilPh != null) {
                            Card(modifier = Modifier.fillMaxWidth()) {
                                Column(
                                    modifier = Modifier.padding(12.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    Text("Soil", style = MaterialTheme.typography.titleSmall)
                                    bed.soilNotes?.let {
                                        Text(it, style = MaterialTheme.typography.bodySmall,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant)
                                    }
                                    bed.soilPh?.let {
                                        Text("Soil pH: $it", style = MaterialTheme.typography.bodySmall)
                                    }
                                }
                            }
                        }

                        Spacer(Modifier.height(32.dp))
                    }
                }

                else -> Column(
                    modifier = Modifier.align(Alignment.Center).padding(32.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Text("Could not load bed", style = MaterialTheme.typography.titleMedium)
                    Button(onClick = { viewModel.loadGrid(force = true) }) { Text("Retry") }
                }
            }
        }
    }
}

@Composable
private fun RotationWarningsCard(families: List<String>) {
    Card(
        modifier = Modifier.fillMaxWidth(),
        colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.tertiaryContainer),
    ) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text(
                "🔄 Families in this bed",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
            families.forEach { f ->
                Text("• $f", style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onTertiaryContainer)
            }
            Text(
                "Avoid repeating the same family for crop rotation.",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onTertiaryContainer,
            )
        }
    }
}

@Composable
private fun PlantLegend(placed: List<com.gardenapp.core.model.GridPlant>) {
    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            Text("Plants in this bed", style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant)
            // Distinct plants only
            placed.distinctBy { it.plantId }.forEach { gp ->
                val count = placed.count { it.plantId == gp.plantId }
                Text(
                    "• ${gp.plantName}${if (count > 1) " ×$count" else ""}",
                    style = MaterialTheme.typography.bodySmall,
                )
            }
        }
    }
}
