package com.gardenapp.feature.seeds

import android.net.Uri
import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gardenapp.core.model.LibraryListEntry
import com.gardenapp.core.model.Seed
import com.gardenapp.core.network.NetworkResult
import com.gardenapp.core.util.DateUtil
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.format.DateTimeFormatter
import javax.inject.Inject
import kotlin.math.abs

data class SeedForm(
    val id: Int? = null,
    val name: String = "",
    val libraryId: Int? = null,
    val variety: String = "",
    val amount: String = "plenty",
    val packetYear: String = "",
    val notes: String = "",
    val indoorWeeks: String = "",
    val outdoorWeeks: String = "",
    val outdoorsBefore: Boolean = false,
    /** Already on the server. */
    val photo: String? = null,
    val newPhoto: Uri? = null,
    val removePhoto: Boolean = false,
) {
    val yearError get() = packetYear.isNotBlank() && packetYear.toIntOrNull() !in 1950..2100
    val indoorError get() = indoorWeeks.isNotBlank() && indoorWeeks.toIntOrNull() !in 0..26
    val outdoorError get() = outdoorWeeks.isNotBlank() && outdoorWeeks.toIntOrNull() !in 0..26
    val canSave get() = name.isNotBlank() && !yearError && !indoorError && !outdoorError

    fun fields(): Map<String, Any?> = mapOf(
        "name" to name.trim(),
        "library_id" to libraryId,
        "variety" to variety.ifBlank { null },
        "amount" to amount,
        "packet_year" to packetYear.toIntOrNull(),
        "notes" to notes.ifBlank { null },
        "sow_indoor_weeks" to indoorWeeks.toIntOrNull(),
        "direct_sow_offset" to outdoorWeeks.toIntOrNull()?.let { if (outdoorsBefore) -it else it },
    )
}

private operator fun IntRange.contains(value: Int?) = value != null && value in first..last

fun Seed.toForm() = SeedForm(
    id = id,
    name = name,
    libraryId = libraryId,
    variety = variety.orEmpty(),
    amount = amount,
    packetYear = packetYear?.toString().orEmpty(),
    notes = notes.orEmpty(),
    indoorWeeks = sowIndoorWeeks?.toString().orEmpty(),
    outdoorWeeks = directSowOffset?.let { abs(it).toString() }.orEmpty(),
    outdoorsBefore = (directSowOffset ?: 0) < 0,
    photo = photo,
)

data class SeedGroup(val title: String, val seeds: List<Seed>)

const val NO_DATES = "No sowing dates yet"

/** What to sow now, then what comes next, then the seeds without a date. */
fun groupSeeds(seeds: List<Seed>, today: LocalDate): List<SeedGroup> {
    val (now, later) = seeds.filter { it.sowing != null }.sortedBy { it.sowing!!.date }
        .partition { it.sowing!!.date <= today.toString() }
    return listOf(
        SeedGroup("Sow now", now),
        SeedGroup("Coming up", later),
        SeedGroup(NO_DATES, seeds.filter { it.sowing == null }),
    ).filter { it.seeds.isNotEmpty() }
}

fun sowingText(seed: Seed, today: LocalDate): String? = seed.sowing?.let {
    val day = shortDay(it.date)
    if (it.date <= today.toString()) "Sow ${it.where} now (from $day)" else "Sow ${it.where} from $day"
}

private fun shortDay(date: String) =
    DateUtil.parseDate(date)?.format(DateTimeFormatter.ofPattern("MMM d")) ?: date

data class SeedsUiState(
    val isLoading: Boolean = true,
    val loadError: String? = null,
    val seeds: List<Seed> = emptyList(),
    val hasFrostDate: Boolean = true,
    val form: SeedForm? = null,
    val matches: List<LibraryListEntry> = emptyList(),
    val isSaving: Boolean = false,
    /** Being added to the garden or deleted. */
    val busySeedId: Int? = null,
    val message: String? = null,
)

@HiltViewModel
class SeedsViewModel @Inject constructor(
    private val repository: SeedsRepository,
    savedStateHandle: SavedStateHandle,
) : ViewModel() {

    private val gardenId: Int = checkNotNull(savedStateHandle["gardenId"])
    private var search: Job? = null

    private val _uiState = MutableStateFlow(SeedsUiState())
    val uiState: StateFlow<SeedsUiState> = _uiState.asStateFlow()

    init { load() }

    fun load() {
        viewModelScope.launch { reload() }
    }

    private suspend fun reload() {
        _uiState.update { it.copy(isLoading = true, loadError = null) }
        when (val result = repository.getSeeds(gardenId)) {
            is NetworkResult.Success -> _uiState.update {
                it.copy(isLoading = false, seeds = result.data.seeds, hasFrostDate = result.data.hasFrostDate)
            }
            is NetworkResult.Error -> _uiState.update { it.copy(isLoading = false, loadError = result.message) }
            NetworkResult.Loading -> Unit
        }
    }

    fun openForm(seed: Seed? = null) =
        _uiState.update { it.copy(form = seed?.toForm() ?: SeedForm(), matches = emptyList()) }

    fun closeForm() {
        search?.cancel()
        _uiState.update { it.copy(form = null) }
    }

    fun editForm(change: (SeedForm) -> SeedForm) = _uiState.update { it.copy(form = it.form?.let(change)) }

    fun setName(name: String) {
        editForm { it.copy(name = name, libraryId = null) }
        search?.cancel()
        if (name.trim().length < 2) {
            _uiState.update { it.copy(matches = emptyList()) }
            return
        }
        search = viewModelScope.launch {
            delay(300)
            val found = repository.findPlants(name.trim())
            if (found is NetworkResult.Success) _uiState.update { it.copy(matches = found.data) }
        }
    }

    fun pickPlant(entry: LibraryListEntry) {
        search?.cancel()
        editForm { it.copy(name = entry.name, libraryId = entry.id) }
        _uiState.update { it.copy(matches = emptyList()) }
    }

    fun save() {
        val form = _uiState.value.form ?: return
        if (!form.canSave || _uiState.value.isSaving) return
        search?.cancel()
        _uiState.update { it.copy(isSaving = true) }
        viewModelScope.launch {
            when (val saved = repository.save(form.id, form.fields())) {
                is NetworkResult.Success -> {
                    // The seed is saved by now, so a photo that fails must not look like nothing was.
                    val photo = when {
                        form.newPhoto != null -> repository.setPhoto(saved.data.id, form.newPhoto)
                        form.removePhoto -> repository.removePhoto(saved.data.id)
                        else -> null
                    }
                    _uiState.update {
                        it.copy(
                            isSaving = false,
                            form = null,
                            message = (photo as? NetworkResult.Error)?.let { e ->
                                "${saved.data.name} was saved, but not the change to its photo: ${e.message}"
                            },
                        )
                    }
                    reload()
                }
                is NetworkResult.Error -> _uiState.update { it.copy(isSaving = false, message = saved.message) }
                NetworkResult.Loading -> Unit
            }
        }
    }

    fun addToGarden(seed: Seed) = withSeed(seed) {
        when (val result = repository.addToGarden(seed.id, gardenId)) {
            is NetworkResult.Success -> {
                val due = result.data.dueDate?.let { " for ${shortDay(it)}" }.orEmpty()
                "${result.data.plantName} added to this garden, with a sowing task$due."
            }
            is NetworkResult.Error -> result.message
            NetworkResult.Loading -> null
        }
    }

    fun delete(seed: Seed) = withSeed(seed) {
        val result = repository.delete(seed.id)
        if (result is NetworkResult.Success) reload()
        (result as? NetworkResult.Error)?.message
    }

    /** One at a time, so a second tap can't add a seed twice. */
    private fun withSeed(seed: Seed, action: suspend () -> String?) {
        if (_uiState.value.busySeedId != null) return
        _uiState.update { it.copy(busySeedId = seed.id) }
        viewModelScope.launch {
            val message = action()
            _uiState.update { it.copy(busySeedId = null, message = message) }
        }
    }

    fun dismissMessage() = _uiState.update { it.copy(message = null) }
}
