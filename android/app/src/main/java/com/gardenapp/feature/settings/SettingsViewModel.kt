package com.gardenapp.feature.settings

import android.content.Context
import androidx.datastore.preferences.core.edit
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.gardenapp.SERVER_URL_KEY
import com.gardenapp.core.database.CacheCleaner
import com.gardenapp.core.dataStore
import com.gardenapp.core.network.ServerConfig
import com.gardenapp.core.offline.Outbox
import com.gardenapp.feature.auth.AuthRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val serverUrl: String = ServerConfig.DEFAULT_BASE_URL,
    val savedMessage: String? = null,
    val unsent: Int = 0,
    /** What the user asked for, held back until they accept losing unsent changes. */
    val heldBack: (() -> Unit)? = null,
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    @ApplicationContext private val context: Context,
    private val authRepository: AuthRepository,
    private val cacheCleaner: CacheCleaner,
    outbox: Outbox,
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            outbox.waiting.collect { _uiState.value = _uiState.value.copy(unsent = it.size) }
        }
        viewModelScope.launch {
            context.dataStore.data
                .map { prefs -> prefs[SERVER_URL_KEY] ?: ServerConfig.DEFAULT_BASE_URL }
                .collect { url ->
                    _uiState.value = _uiState.value.copy(serverUrl = url)
                }
        }
    }

    fun updateUrl(url: String) {
        _uiState.value = _uiState.value.copy(serverUrl = url)
    }

    fun saveUrl() {
        val url = _uiState.value.serverUrl.trimEnd('/')
        if (url == ServerConfig.baseUrl) applyUrl(url) else warnIfUnsent { applyUrl(url) }
    }

    /** Both signing out and changing server clear everything stored on the phone. */
    private fun warnIfUnsent(action: () -> Unit) {
        if (_uiState.value.unsent == 0) action() else _uiState.value = _uiState.value.copy(heldBack = action)
    }

    fun answerWarning(goAhead: Boolean) {
        val action = _uiState.value.heldBack
        _uiState.value = _uiState.value.copy(heldBack = null)
        if (goAhead) action?.invoke()
    }

    private fun applyUrl(url: String) {
        viewModelScope.launch {
            if (url != ServerConfig.baseUrl) {
                // Ids are only unique per server, so anything cached from the old one
                // would show up under the new one's ids.
                cacheCleaner.clearAll()
            }
            context.dataStore.edit { prefs -> prefs[SERVER_URL_KEY] = url }
            ServerConfig.baseUrl = url
            _uiState.value = _uiState.value.copy(savedMessage = "Saved! Pointing to $url")
        }
    }

    fun clearSavedMessage() {
        _uiState.value = _uiState.value.copy(savedMessage = null)
    }

    fun signOut() = warnIfUnsent {
        viewModelScope.launch {
            authRepository.logout()
            // MainActivity observes the token and flips back to the login screen.
        }
    }
}
