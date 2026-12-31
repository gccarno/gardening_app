package com.gardenapp.feature.garden.detail

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gardenapp.core.model.ClearablePlant
import com.gardenapp.core.model.Garden
import com.gardenapp.core.model.WeatherData
import com.gardenapp.core.network.NetworkResult
import com.gardenapp.feature.garden.GardenRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class GardenDetailUiState(
    val garden: Garden? = null,
    val weather: WeatherData? = null,
    /** Why weather failed to load, shown on the card instead of a guess. */
    val weatherError: String? = null,
    /** Backend said no_location: the garden has no coordinates yet. */
    val needsLocation: Boolean = false,
    val isSavingZip: Boolean = false,
    val zipError: String? = null,
    val isLoading: Boolean = false,
    val isWeatherLoading: Boolean = false,
    val isBulkCaring: Boolean = false,
    val isClearing: Boolean = false,
    val clearPreview: List<ClearablePlant>? = null,   // set while the clear dialog is open
    val error: String? = null,
    val bulkCareMessage: String? = null,
)

@HiltViewModel
class GardenDetailViewModel @Inject constructor(
    private val repository: GardenRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val gardenId: Int? = savedStateHandle.get<String>("gardenId")?.toIntOrNull()

    private val _uiState = MutableStateFlow(GardenDetailUiState())
    val uiState: StateFlow<GardenDetailUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load() {
        val gardenId = gardenId ?: run {
            _uiState.value = _uiState.value.copy(error = "Garden not found", isLoading = false)
            return
        }
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, isWeatherLoading = true, error = null)
            // Weather lands on its own so a slow provider can't hold up the garden.
            val weatherJob = launch { loadWeather(gardenId) }
            val gardenResult = repository.getGarden(gardenId)
            _uiState.value = _uiState.value.copy(
                garden = (gardenResult as? NetworkResult.Success)?.data
                    ?: _uiState.value.garden,
                error = (gardenResult as? NetworkResult.Error)?.message,
                isLoading = false,
            )
            weatherJob.join()
            awaitZipLookup(gardenId)
        }
    }

    /**
     * After a ZIP code is saved the server finds its city, zone and frost dates in the
     * background, and the garden has no latitude until then. Gives up after 24 seconds.
     * Returns false if no location was found.
     */
    private suspend fun awaitZipLookup(gardenId: Int): Boolean {
        val garden = _uiState.value.garden ?: return false
        if (garden.zipCode == null || garden.latitude != null) return garden.latitude != null
        _uiState.value = _uiState.value.copy(isWeatherLoading = true)
        repeat(8) {
            delay(3_000)
            val fresh = (repository.getGarden(gardenId) as? NetworkResult.Success)?.data
            if (fresh?.latitude != null) {
                _uiState.value = _uiState.value.copy(garden = fresh)
                loadWeather(gardenId)
                return true
            }
        }
        _uiState.value = _uiState.value.copy(isWeatherLoading = false)
        return false
    }

    private suspend fun loadWeather(gardenId: Int) {
        val result = repository.getWeather(gardenId)
        val failure = result as? NetworkResult.Error
        _uiState.value = _uiState.value.copy(
            weather = (result as? NetworkResult.Success)?.data,
            weatherError = failure?.let { f -> f.code?.let { "HTTP $it: ${f.message}" } ?: f.message },
            needsLocation = failure?.message?.contains("no_location") == true,
            isWeatherLoading = false,
        )
    }

    fun bulkCare(action: String) {
        val gardenId = gardenId ?: return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isBulkCaring = true)
            val label = when (action) {
                "water" -> "watered"
                "fertilize" -> "fertilized"
                "mulch" -> "mulched"
                else -> action
            }
            when (val r = repository.bulkCare(gardenId, action)) {
                is NetworkResult.Success ->
                    _uiState.value = _uiState.value.copy(bulkCareMessage = "All beds $label ✓")
                is NetworkResult.Error ->
                    _uiState.value = _uiState.value.copy(error = r.message)
                else -> Unit
            }
            _uiState.value = _uiState.value.copy(isBulkCaring = false)
        }
    }

    /** Save a ZIP, wait for the server to find its location, then reload the weather. */
    fun saveZip(zip: String) {
        val gardenId = gardenId ?: return
        val trimmed = zip.trim()
        if (trimmed.isEmpty()) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSavingZip = true, zipError = null)
            when (val r = repository.updateGarden(gardenId, mapOf("zip_code" to trimmed))) {
                is NetworkResult.Success -> {
                    _uiState.value = _uiState.value.copy(garden = r.data)
                    if (r.data.latitude != null) {
                        loadWeather(gardenId)
                    } else if (!awaitZipLookup(gardenId)) {
                        _uiState.value = _uiState.value.copy(
                            zipError = "Couldn't find a location for ZIP $trimmed",
                        )
                    }
                }
                is NetworkResult.Error ->
                    _uiState.value = _uiState.value.copy(zipError = r.message)
                else -> Unit
            }
            _uiState.value = _uiState.value.copy(isSavingZip = false)
        }
    }

    fun openClearDialog() {
        val gardenId = gardenId ?: return
        if (_uiState.value.isClearing) return
        _uiState.value = _uiState.value.copy(isClearing = true)
        viewModelScope.launch {
            val r = repository.getClearPreview(gardenId)
            val plants = (r as? NetworkResult.Success)?.data
            _uiState.value = _uiState.value.copy(
                isClearing = false,
                clearPreview = plants?.takeIf { it.isNotEmpty() },
                bulkCareMessage = "There are no plants to clear".takeIf { plants?.isEmpty() == true },
                error = (r as? NetworkResult.Error)?.let { "Couldn't check what's growing: ${it.message}" },
            )
        }
    }

    fun dismissClearDialog() { _uiState.value = _uiState.value.copy(clearPreview = null) }

    fun clearGarden(keep: Set<String>) {
        val gardenId = gardenId ?: return
        if (_uiState.value.isClearing) return
        _uiState.value = _uiState.value.copy(isClearing = true, clearPreview = null)
        viewModelScope.launch {
            val r = repository.clearGarden(gardenId, keep)
            _uiState.value = _uiState.value.copy(
                isClearing = false,
                bulkCareMessage = "Garden cleared".takeIf { r is NetworkResult.Success },
                error = (r as? NetworkResult.Error)?.let { "Couldn't clear the garden: ${it.message}" },
            )
        }
    }

    fun dismissError() = _uiState.value.let { _uiState.value = it.copy(error = null) }
    fun dismissBulkCareMessage() = _uiState.value.let { _uiState.value = it.copy(bulkCareMessage = null) }
}
