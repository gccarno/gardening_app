package com.gardenapp.feature.bed.detail

import android.util.Log
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gardenapp.core.model.Bed
import com.gardenapp.core.model.BedGridResponse
import com.gardenapp.core.model.BedPlantDetail
import com.gardenapp.core.model.GridPlant
import com.gardenapp.core.model.HealthScore
import com.gardenapp.core.model.LibraryListEntry
import com.gardenapp.core.model.MoistureCheckin
import com.gardenapp.core.model.PlantObservation
import com.gardenapp.core.model.RotationWarnings
import com.gardenapp.core.model.WateringUndo
import com.gardenapp.core.network.NetworkResult
import com.gardenapp.core.offline.wateringChange
import com.gardenapp.core.offline.with
import com.gardenapp.core.util.DateUtil
import java.time.LocalDate
import com.gardenapp.feature.bed.BedRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch
import javax.inject.Inject

data class BedDetailUiState(
    val bed: Bed? = null,
    val placed: List<GridPlant> = emptyList(),
    val gridFetchedAt: Long? = null,
    val refreshFailed: Boolean = false,
    val isLoading: Boolean = false,
    val isPlacing: Boolean = false,
    val error: String? = null,
    val message: String? = null,
    // Plant picker sheet
    val showPickerForCell: Pair<Int, Int>? = null,   // (gridX, gridY) in inches
    val pickerQuery: String = "",
    val pickerResults: List<LibraryListEntry> = emptyList(),
    val pickerLoading: Boolean = false,
    /** Only plants the person has seeds for. */
    val pickerOnlySeeds: Boolean = false,
    val pickerFailed: Boolean = false,
    // Pending plant removal (long press → confirm)
    val pendingRemoval: GridPlant? = null,
    // Rotation conflict confirmation before placing a picked plant
    val pendingPlacement: LibraryListEntry? = null,
    val placementWarning: String? = null,
    // Care tracking sheet
    val careSheetPlant: BedPlantDetail? = null,
    val careLastWatered: String = "",
    val careLastFertilized: String = "",
    val careLastHarvest: String = "",
    val careHealthNotes: String = "",
    val careStage: String = "",
    val carePlantedDate: String = "",
    val careTransplantDate: String = "",
    val carePlantNotes: String = "",
    val isSavingCare: Boolean = false,
    // Observations (shown in care sheet)
    val observations: List<PlantObservation> = emptyList(),
    val healthScore: HealthScore? = null,
    val obsLoading: Boolean = false,
    val obsUnavailable: Boolean = false,
    // Observation add form
    val showObsForm: Boolean = false,
    val obsType: String = "healthy",
    val obsSeverity: Int = 3,
    val obsNotes: String = "",
    // Rotation warnings
    val rotationWarnings: RotationWarnings? = null,
    // Soil moisture check-ins, newest first
    val moistureCheckins: List<MoistureCheckin> = emptyList(),
    val isSavingMoisture: Boolean = false,
    val isWatering: Boolean = false,
    val wateringUndo: WateringUndo? = null,   // set while [message] offers to undo
)

@HiltViewModel
class BedDetailViewModel @Inject constructor(
    private val repository: BedRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val bedId: Int = checkNotNull(savedStateHandle.get<String>("bedId")?.toInt())

    private val _uiState = MutableStateFlow(BedDetailUiState())
    val uiState: StateFlow<BedDetailUiState> = _uiState.asStateFlow()

    private var searchJob: Job? = null

    /** Cell (inches) the picker was opened for; survives the rotation-warning confirm step. */
    private var targetCell: Pair<Int, Int>? = null

    init {
        Log.d(TAG, "init bedId=$bedId")
        loadGrid()
    }

    fun loadGrid(force: Boolean = false) {
        viewModelScope.launch {
            Log.d(TAG, "loadGrid bedId=$bedId")
            // Paint whatever is on disk before going near the network.
            showCachedGrid()
            _uiState.value = _uiState.value.copy(
                isLoading = true, error = null, refreshFailed = false,
            )
            when (val r = repository.refreshBedGrid(bedId, force)) {
                is NetworkResult.Success -> {
                    Log.d(TAG, "loadGrid ok bed='${r.data.value.bed.name}' placed=${r.data.value.placed.size}")
                    _uiState.value = _uiState.value.copy(
                        bed = r.data.value.bed,
                        placed = r.data.value.placed,
                        gridFetchedAt = r.data.fetchedAt,
                        isLoading = false,
                    )
                }
                is NetworkResult.Error -> {
                    Log.e(TAG, "loadGrid error: ${r.message}")
                    // Keep the cached grid on screen; only claim failure outright when
                    // there is nothing to show.
                    _uiState.value = _uiState.value.copy(
                        isLoading = false,
                        refreshFailed = true,
                        error = r.message.takeIf { _uiState.value.bed == null },
                    )
                }
                else -> Unit
            }
            loadRotationWarnings()
            loadMoistureCheckins()
        }
    }

    private suspend fun showCachedGrid() {
        repository.cachedBedGrid(bedId)?.let { cached ->
            _uiState.value = _uiState.value.copy(
                bed = cached.value.bed,
                placed = cached.value.placed,
                gridFetchedAt = cached.fetchedAt,
            )
        }
    }

    private fun loadMoistureCheckins() {
        viewModelScope.launch {
            when (val r = repository.getMoistureCheckins(bedId)) {
                is NetworkResult.Success -> _uiState.value = _uiState.value.copy(moistureCheckins = r.data)
                else -> Unit
            }
        }
    }

    /** Records how wet the soil is today. [level] is "dry", "ok" or "wet". A second
     *  tap the same day replaces the first, matching the server. */
    fun saveMoisture(level: String) {
        if (_uiState.value.isSavingMoisture) return
        val today = DateUtil.formatDate(LocalDate.now())   // local date, not the server's UTC one
        _uiState.value = _uiState.value.copy(isSavingMoisture = true)
        viewModelScope.launch {
            when (val r = repository.saveMoistureCheckin(bedId, level, today)) {
                is NetworkResult.Success -> {
                    val saved = r.data
                    _uiState.value = _uiState.value.copy(
                        moistureCheckins = (listOf(saved) +
                            _uiState.value.moistureCheckins.filter { it.checkDate != saved.checkDate })
                            .sortedByDescending { it.checkDate },
                        isSavingMoisture = false,
                        message = "Soil marked ${saved.level}",
                    )
                }
                is NetworkResult.Error -> _uiState.value = _uiState.value.copy(
                    isSavingMoisture = false,
                    error = "Couldn't save that reading: ${r.message}",
                )
                else -> _uiState.value = _uiState.value.copy(isSavingMoisture = false)
            }
        }
    }

    fun waterBed() {
        if (_uiState.value.isWatering) return
        val today = DateUtil.formatDate(LocalDate.now())   // local date, not the server's UTC one
        _uiState.value = _uiState.value.copy(isWatering = true)
        viewModelScope.launch {
            when (val r = repository.waterBed(bedId, today)) {
                is NetworkResult.Success -> {
                    val s = _uiState.value
                    val watered = s.bed?.let {
                        BedGridResponse(it, s.placed).with(listOf(wateringChange(bedId, it.name, today)))
                    }
                    _uiState.value = s.copy(
                        bed = watered?.bed,
                        placed = watered?.placed ?: s.placed,
                        isWatering = false,
                        message = when {
                            r.data == null -> "Already watered today"
                            r.data.queued -> "Bed watered. Sending when there's signal"
                            else -> "Bed watered"
                        },
                        wateringUndo = r.data,
                    )
                    // The cache only holds what the server has accepted.
                    if (r.data?.queued != true) persistGrid(_uiState.value.placed)
                }
                is NetworkResult.Error -> _uiState.value = _uiState.value.copy(
                    isWatering = false,
                    error = "Couldn't save that watering: ${r.message}",
                )
                else -> _uiState.value = _uiState.value.copy(isWatering = false)
            }
        }
    }

    fun undoWatering() {
        val undo = _uiState.value.wateringUndo ?: return
        _uiState.value = _uiState.value.copy(message = null, wateringUndo = null)
        viewModelScope.launch {
            when (val r = repository.undoWatering(bedId, undo)) {
                is NetworkResult.Error -> _uiState.value = _uiState.value.copy(
                    error = "Couldn't undo that watering: ${r.message}",
                )
                else -> loadGrid(force = true)   // the date before this one may be any plant's
            }
        }
    }

    /** Keeps the cache in step with an edit the server has already accepted. */
    private suspend fun persistGrid(placed: List<GridPlant>) {
        val bed = _uiState.value.bed ?: return
        val fetchedAt = repository.cacheBedGrid(bedId, BedGridResponse(bed = bed, placed = placed))
        _uiState.value = _uiState.value.copy(gridFetchedAt = fetchedAt)
    }

    private fun loadRotationWarnings() {
        viewModelScope.launch {
            when (val r = repository.getRotationWarnings(bedId)) {
                is NetworkResult.Success -> _uiState.value = _uiState.value.copy(rotationWarnings = r.data)
                else -> Unit
            }
        }
    }

    // ── Plant placement ──────────────────────────────────────────────────────

    /** Resolves the plant covering this cell — a plant wider than 12in covers several. */
    private fun plantAt(gridX: Int, gridY: Int): GridPlant? =
        cellToPlantMap(_uiState.value.placed)[
            Pair(gridX / INCHES_PER_CELL, gridY / INCHES_PER_CELL)
        ]

    fun onCellTap(gridX: Int, gridY: Int) {
        val bp = plantAt(gridX, gridY)
        if (bp != null) {
            // Open care sheet
            openCareSheet(bp)
        } else {
            // Open plant picker
            _uiState.value = _uiState.value.copy(
                showPickerForCell = Pair(gridX, gridY),
                pickerQuery = "",
                pickerResults = emptyList(),
            )
            searchJob?.cancel()
            searchJob = viewModelScope.launch { searchLibrary("") }
        }
    }

    fun onCellLongPress(gridX: Int, gridY: Int) {
        val bp = plantAt(gridX, gridY) ?: return
        _uiState.value = _uiState.value.copy(pendingRemoval = bp)
    }

    fun dismissRemoval() { _uiState.value = _uiState.value.copy(pendingRemoval = null) }

    fun confirmRemoval() {
        val bp = _uiState.value.pendingRemoval ?: return
        _uiState.value = _uiState.value.copy(pendingRemoval = null)
        viewModelScope.launch {
            when (val r = repository.removePlant(bp.id)) {
                is NetworkResult.Success -> {
                    val remaining = _uiState.value.placed.filter { it.id != bp.id }
                    _uiState.value = _uiState.value.copy(
                        placed = remaining,
                        message = "${bp.plantName} removed",
                    )
                    persistGrid(remaining)
                }
                is NetworkResult.Error -> {
                    Log.e(TAG, "removePlant error: ${r.message}")
                    _uiState.value = _uiState.value.copy(
                        error = r.message ?: "Could not remove ${bp.plantName}",
                    )
                }
                else -> Unit
            }
        }
    }

    // ── Plant picker ─────────────────────────────────────────────────────────

    fun onPickerQueryChange(q: String) {
        _uiState.value = _uiState.value.copy(pickerQuery = q)
        searchJob?.cancel()
        searchJob = viewModelScope.launch {
            delay(300) // debounce
            searchLibrary(q)
        }
    }

    fun onPickerOnlySeedsChange(onlySeeds: Boolean) {
        _uiState.value = _uiState.value.copy(pickerOnlySeeds = onlySeeds, pickerResults = emptyList())
        searchJob?.cancel()
        searchJob = viewModelScope.launch { searchLibrary(_uiState.value.pickerQuery) }
    }

    private suspend fun searchLibrary(q: String) {
        _uiState.value = _uiState.value.copy(pickerLoading = true, pickerFailed = false)
        when (val r = repository.searchLibrary(q, _uiState.value.pickerOnlySeeds)) {
            is NetworkResult.Success ->
                _uiState.value = _uiState.value.copy(pickerResults = r.data.entries, pickerLoading = false)
            is NetworkResult.Error ->
                _uiState.value = _uiState.value.copy(pickerLoading = false, pickerFailed = true)
            else -> Unit
        }
    }

    /**
     * Checks crop rotation and poor neighbors for the candidate before placing. On a conflict the user
     * gets a confirm step (matching the web's pre-placement warning); otherwise the
     * plant goes straight in.
     */
    fun onLibraryEntrySelected(entry: LibraryListEntry) {
        val cell = _uiState.value.showPickerForCell ?: return
        targetCell = cell
        _uiState.value = _uiState.value.copy(showPickerForCell = null, isPlacing = true)
        viewModelScope.launch {
            val r = repository.getRotationWarnings(bedId, entry.id)
            val warning = (r as? NetworkResult.Success)
                ?.data?.takeIf { it.conflict }?.warning
            if (warning != null) {
                _uiState.value = _uiState.value.copy(
                    isPlacing = false, pendingPlacement = entry, placementWarning = warning,
                )
            } else {
                placePlant(entry)
            }
        }
    }

    fun dismissPlacement() {
        targetCell = null
        _uiState.value = _uiState.value.copy(pendingPlacement = null, placementWarning = null)
    }

    fun confirmPlacement() {
        val entry = _uiState.value.pendingPlacement ?: return
        _uiState.value = _uiState.value.copy(
            pendingPlacement = null, placementWarning = null, isPlacing = true,
        )
        viewModelScope.launch { placePlant(entry) }
    }

    private suspend fun placePlant(entry: LibraryListEntry) {
        val cell = targetCell ?: return
        val spacingIn = entry.spacingIn?.toInt()?.coerceAtLeast(6) ?: 12
        Log.d(TAG, "placePlant cell=${cell} libraryId=${entry.id} spacing=$spacingIn")
        when (val r = repository.placePlant(bedId, cell.first, cell.second, entry.id, spacingIn)) {
            is NetworkResult.Success -> {
                Log.d(TAG, "placePlant ok id=${r.data.id} name='${r.data.plantName}'")
                val newPlant = GridPlant(
                    id = r.data.id, gridX = cell.first, gridY = cell.second,
                    plantId = r.data.plantId, plantName = r.data.plantName,
                    imageFilename = r.data.imageFilename, spacingIn = r.data.spacingIn,
                )
                val updated = _uiState.value.placed + newPlant
                _uiState.value = _uiState.value.copy(
                    placed = updated,
                    isPlacing = false,
                    message = "${entry.name} placed",
                )
                persistGrid(updated)
                loadRotationWarnings()
            }
            is NetworkResult.Error -> {
                Log.e(TAG, "placePlant error: ${r.message}")
                _uiState.value = _uiState.value.copy(
                    isPlacing = false,
                    error = if (r.message?.contains("409") == true || r.message?.contains("overlap") == true)
                        "That cell is already occupied" else r.message,
                )
            }
            else -> Unit
        }
        targetCell = null
    }

    fun dismissPicker() { _uiState.value = _uiState.value.copy(showPickerForCell = null) }

    // ── Care tracking sheet ──────────────────────────────────────────────────

    private fun openCareSheet(plant: GridPlant) {
        viewModelScope.launch {
            // The bed came with the details, so this works without signal.
            when (val r = plant.care?.let { NetworkResult.Success(it) } ?: repository.getBedPlant(plant.id)) {
                is NetworkResult.Success -> {
                    val bp = r.data
                    _uiState.value = _uiState.value.copy(
                        careSheetPlant = bp,
                        careLastWatered = bp.lastWatered ?: "",
                        careLastFertilized = bp.lastFertilized ?: "",
                        careLastHarvest = bp.lastHarvest ?: "",
                        careHealthNotes = bp.healthNotes ?: "",
                        careStage = bp.stage ?: "",
                        carePlantedDate = bp.plantedDate ?: "",
                        careTransplantDate = bp.transplantDate ?: "",
                        carePlantNotes = bp.plantNotes ?: "",
                    )
                    loadObservations(plant.id)
                }
                is NetworkResult.Error -> _uiState.value = _uiState.value.copy(
                    error = "Couldn't open ${plant.plantName}: ${r.message}",
                )
                else -> Unit
            }
        }
    }

    fun onCareWateredChange(v: String) = _uiState.value.let {
        _uiState.value = it.copy(careLastWatered = v)
    }
    fun onCareFertilizedChange(v: String) = _uiState.value.let {
        _uiState.value = it.copy(careLastFertilized = v)
    }
    fun onCareHarvestChange(v: String) = _uiState.value.let {
        _uiState.value = it.copy(careLastHarvest = v)
    }
    fun onCareNotesChange(v: String) = _uiState.value.let {
        _uiState.value = it.copy(careHealthNotes = v)
    }
    fun onCareStageChange(v: String) = _uiState.value.let {
        _uiState.value = it.copy(careStage = v)
    }
    fun onCarePlantedDateChange(v: String) = _uiState.value.let {
        _uiState.value = it.copy(carePlantedDate = v)
    }
    fun onCareTransplantDateChange(v: String) = _uiState.value.let {
        _uiState.value = it.copy(careTransplantDate = v)
    }
    fun onCarePlantNotesChange(v: String) = _uiState.value.let {
        _uiState.value = it.copy(carePlantNotes = v)
    }

    fun saveCare() {
        val bp = _uiState.value.careSheetPlant ?: return
        val s = _uiState.value
        // Only what changed, so a newer value from elsewhere isn't overwritten.
        val changed = listOf(
            Triple("last_watered", bp.lastWatered, s.careLastWatered),
            Triple("last_fertilized", bp.lastFertilized, s.careLastFertilized),
            Triple("last_harvest", bp.lastHarvest, s.careLastHarvest),
            Triple("health_notes", bp.healthNotes, s.careHealthNotes),
            Triple("stage", bp.stage, s.careStage),
            Triple("planted_date", bp.plantedDate, s.carePlantedDate),
            Triple("transplant_date", bp.transplantDate, s.careTransplantDate),
            Triple("plant_notes", bp.plantNotes, s.carePlantNotes),
        ).filter { (_, old, new) -> (old ?: "") != new }
            .associate { (key, _, new) -> key to new.ifBlank { null } }
        if (changed.isEmpty()) return dismissCareSheet()
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSavingCare = true)
            val r = repository.saveCare(bp, changed)
            _uiState.value = when (r) {
                is NetworkResult.Error -> _uiState.value.copy(
                    isSavingCare = false, error = r.message ?: "Could not save care",
                )
                else -> _uiState.value.copy(
                    isSavingCare = false, careSheetPlant = null,
                    message = if ((r as? NetworkResult.Success)?.data == null) {
                        "Care saved. Sending when there's signal"
                    } else "Care saved",
                )
            }
            showCachedGrid()
            // The bed shows when it was last watered.
            if (r !is NetworkResult.Error && "last_watered" in changed) loadGrid(force = true)
        }
    }

    fun dismissCareSheet() {
        _uiState.value = _uiState.value.copy(
            careSheetPlant = null,
            careStage = "",
            observations = emptyList(),
            healthScore = null,
            showObsForm = false,
        )
    }
    fun dismissMessage() { _uiState.value = _uiState.value.copy(message = null, wateringUndo = null) }
    fun dismissError() { _uiState.value = _uiState.value.copy(error = null) }

    // ── Observations ─────────────────────────────────────────────────────────

    private fun loadObservations(bedPlantId: Int) {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(obsLoading = true, obsUnavailable = false)
            when (val r = repository.getObservations(bedPlantId)) {
                is NetworkResult.Success -> _uiState.value = _uiState.value.copy(observations = r.data, obsLoading = false)
                else -> _uiState.value = _uiState.value.copy(obsLoading = false, obsUnavailable = true)
            }
            when (val r = repository.getHealthScore(bedPlantId)) {
                is NetworkResult.Success -> _uiState.value = _uiState.value.copy(healthScore = r.data)
                else -> Unit
            }
        }
    }

    fun showObsForm() { _uiState.value = _uiState.value.copy(showObsForm = true, obsType = "healthy", obsSeverity = 3, obsNotes = "") }
    fun dismissObsForm() { _uiState.value = _uiState.value.copy(showObsForm = false) }
    fun setObsType(v: String) { _uiState.value = _uiState.value.copy(obsType = v) }
    fun setObsSeverity(v: Int) { _uiState.value = _uiState.value.copy(obsSeverity = v) }
    fun setObsNotes(v: String) { _uiState.value = _uiState.value.copy(obsNotes = v) }

    fun submitObservation() {
        val bp = _uiState.value.careSheetPlant ?: return
        val s = _uiState.value
        viewModelScope.launch {
            repository.createObservation(bp.id, s.obsType, s.obsSeverity, s.obsNotes.takeIf { it.isNotBlank() }, null)
            _uiState.value = _uiState.value.copy(showObsForm = false)
            loadObservations(bp.id)
        }
    }

    fun deleteObservation(obsId: Int) {
        val bpId = _uiState.value.careSheetPlant?.id ?: return
        viewModelScope.launch {
            repository.deleteObservation(obsId)
            loadObservations(bpId)
        }
    }

    companion object {
        private const val TAG = "BedDetailVM"
    }
}
