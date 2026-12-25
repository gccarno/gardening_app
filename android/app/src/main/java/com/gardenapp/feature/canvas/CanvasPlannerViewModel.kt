package com.gardenapp.feature.canvas

import android.util.Log
import androidx.compose.ui.geometry.Offset
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gardenapp.core.model.Bed
import com.gardenapp.core.model.CanvasPlant
import com.gardenapp.core.model.CanvasSnapshot
import com.gardenapp.core.model.ViewTransform
import com.gardenapp.core.network.NetworkResult
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import javax.inject.Inject

data class CanvasPlannerUiState(
    val gardenId: Int = 0,
    val sidebarBeds: List<Bed> = emptyList(),      // all beds in garden (for sidebar)
    val placedBeds: List<Bed> = emptyList(),        // beds with pos_x/pos_y set
    val canvasPlants: List<CanvasPlant> = emptyList(),
    val transform: ViewTransform = ViewTransform(scale = 1f, translateX = 32f, translateY = 32f),
    val selectedBedId: Int? = null,
    val selectedPlantId: Int? = null,
    val showRightPanel: Boolean = false,
    val isLoading: Boolean = false,
    val error: String? = null,
    val canUndo: Boolean = false,
    val canRedo: Boolean = false,
)

@HiltViewModel
class CanvasPlannerViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val repository: CanvasPlannerRepository,
) : ViewModel() {

    private val gardenId: Int = checkNotNull(savedStateHandle.get<String>("gardenId")?.toInt())

    private val _uiState = MutableStateFlow(CanvasPlannerUiState(gardenId = gardenId))
    val uiState: StateFlow<CanvasPlannerUiState> = _uiState

    private val undoStack = ArrayDeque<CanvasSnapshot>()
    private val redoStack = ArrayDeque<CanvasSnapshot>()

    /** The layout before the drag in progress, which is what undo goes back to. */
    private var beforeDrag: CanvasSnapshot? = null

    /** Keeps saves in order, so a quick undo can't be overtaken by the move it reverses. */
    private val saveLock = Mutex()

    init {
        Log.d(TAG, "init gardenId=$gardenId")
        load()
    }

    fun load() {
        viewModelScope.launch {
            Log.d(TAG, "load() gardenId=$gardenId")
            _uiState.value = _uiState.value.copy(isLoading = true, error = null)
            val bedsResult = repository.loadBeds(gardenId)
            val plantsResult = repository.loadCanvasPlants(gardenId)

            if (bedsResult is NetworkResult.Success) {
                val all = bedsResult.data
                Log.d(TAG, "load() beds=${all.size} placed=${all.count { it.posX != null }}")
                _uiState.value = _uiState.value.copy(
                    sidebarBeds = all,
                    placedBeds = all.filter { it.posX != null && it.posY != null },
                )
            } else if (bedsResult is NetworkResult.Error) {
                Log.e(TAG, "load() beds error: ${bedsResult.message}")
                _uiState.value = _uiState.value.copy(error = bedsResult.message)
            }

            if (plantsResult is NetworkResult.Success) {
                Log.d(TAG, "load() canvasPlants=${plantsResult.data.size}")
                _uiState.value = _uiState.value.copy(canvasPlants = plantsResult.data)
            } else if (plantsResult is NetworkResult.Error) {
                Log.e(TAG, "load() canvas plants error: ${plantsResult.message}")
            }

            _uiState.value = _uiState.value.copy(isLoading = false)
        }
    }

    companion object {
        private const val TAG = "CanvasVM"
    }

    fun setTransform(transform: ViewTransform) {
        _uiState.value = _uiState.value.copy(transform = transform)
    }

    fun selectBed(bedId: Int?) {
        _uiState.value = _uiState.value.copy(selectedBedId = bedId, selectedPlantId = null)
    }

    fun selectPlant(plantId: Int?) {
        _uiState.value = _uiState.value.copy(selectedPlantId = plantId, selectedBedId = null)
    }

    // Local move (during drag, no API call)
    fun moveBedLocal(bedId: Int, delta: Offset) {
        if (beforeDrag == null) beforeDrag = currentSnapshot()
        val beds = _uiState.value.placedBeds.map { bed ->
            if (bed.id == bedId) bed.copy(posX = (bed.posX ?: 0f) + delta.x, posY = (bed.posY ?: 0f) + delta.y)
            else bed
        }
        _uiState.value = _uiState.value.copy(placedBeds = beds)
    }

    fun movePlantLocal(plantId: Int, delta: Offset) {
        if (beforeDrag == null) beforeDrag = currentSnapshot()
        val plants = _uiState.value.canvasPlants.map { plant ->
            if (plant.id == plantId) plant.copy(posX = plant.posX + delta.x, posY = plant.posY + delta.y)
            else plant
        }
        _uiState.value = _uiState.value.copy(canvasPlants = plants)
    }

    // Commit after drag ends — sync to API and push undo
    fun commitMove() {
        val before = beforeDrag ?: return
        beforeDrag = null
        pushUndo(before)
        savePositionsChangedSince(before)
    }

    private fun savePositionsChangedSince(before: CanvasSnapshot) {
        val beds = _uiState.value.placedBeds.filter { bed ->
            before.beds.none { it.id == bed.id && it.posX == bed.posX && it.posY == bed.posY }
        }
        val plants = _uiState.value.canvasPlants.filter { plant ->
            before.canvasPlants.none { it.id == plant.id && it.posX == plant.posX && it.posY == plant.posY }
        }
        viewModelScope.launch {
            saveLock.withLock {
                val results = beds.map { repository.updateBedPosition(it.id, it.posX ?: 0f, it.posY ?: 0f) } +
                    plants.map { repository.updateCanvasPlantPosition(it.id, it.posX, it.posY) }
                if (results.any { it is NetworkResult.Error }) {
                    _uiState.value = _uiState.value.copy(error = "Couldn't save the new position")
                }
            }
        }
    }

    // Add a bed from sidebar to canvas at a default position
    fun addBedToCanvas(bed: Bed) {
        if (_uiState.value.placedBeds.any { it.id == bed.id }) return
        val newPosX = 2f
        val newPosY = (_uiState.value.placedBeds.size * 12f) + 2f
        val updatedBed = bed.copy(posX = newPosX, posY = newPosY)
        val newPlaced = _uiState.value.placedBeds + updatedBed
        val before = currentSnapshot()
        pushUndo(before)
        _uiState.value = _uiState.value.copy(placedBeds = newPlaced)
        savePositionsChangedSince(before)
    }

    fun toggleRightPanel() {
        _uiState.value = _uiState.value.copy(showRightPanel = !_uiState.value.showRightPanel)
    }

    fun undo() {
        val snapshot = undoStack.removeLastOrNull() ?: return
        redoStack.addLast(currentSnapshot())
        if (redoStack.size > 20) redoStack.removeFirst()
        restoreSnapshot(snapshot)
        updateUndoRedoState()
    }

    fun redo() {
        val snapshot = redoStack.removeLastOrNull() ?: return
        undoStack.addLast(currentSnapshot())
        restoreSnapshot(snapshot)
        updateUndoRedoState()
    }

    fun dismissError() { _uiState.value = _uiState.value.copy(error = null) }

    private fun pushUndo(before: CanvasSnapshot) {
        undoStack.addLast(before)
        if (undoStack.size > 20) undoStack.removeFirst()
        redoStack.clear()
        updateUndoRedoState()
    }

    private fun currentSnapshot() = CanvasSnapshot(
        beds = _uiState.value.placedBeds,
        canvasPlants = _uiState.value.canvasPlants,
    )

    private fun restoreSnapshot(snapshot: CanvasSnapshot) {
        val before = currentSnapshot()
        _uiState.value = _uiState.value.copy(
            placedBeds = snapshot.beds,
            canvasPlants = snapshot.canvasPlants,
        )
        savePositionsChangedSince(before)
    }

    private fun updateUndoRedoState() {
        _uiState.value = _uiState.value.copy(
            canUndo = undoStack.isNotEmpty(),
            canRedo = redoStack.isNotEmpty(),
        )
    }
}
