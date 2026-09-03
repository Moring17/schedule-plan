package com.scheduleplan.ui.screens.model

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.BuildConfig
import com.scheduleplan.data.prefs.AiDirectPreferences
import com.scheduleplan.data.prefs.AiDirectSettings
import com.scheduleplan.data.repository.AiFeaturesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ModelSettingsUiState(
    val backendChecking: Boolean = true,
    val backendAvailable: Boolean = false,
    val backendProvider: String = "",
    val backendModel: String = "",
    val modelDraft: String = AiDirectSettings.DEFAULT_MODEL,
    val keyDraft: String = "",
    val saved: Boolean = false,
    val error: String? = null
) {
    val backendUrl: String get() = BuildConfig.API_BASE_URL
}

@HiltViewModel
class ModelSettingsViewModel @Inject constructor(
    private val repository: AiFeaturesRepository,
    private val preferences: AiDirectPreferences
) : ViewModel() {
    private val _uiState = MutableStateFlow(ModelSettingsUiState())
    val uiState: StateFlow<ModelSettingsUiState> = _uiState.asStateFlow()
    val directSettings: StateFlow<AiDirectSettings> = preferences.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        AiDirectSettings()
    )
    private var modelInitialized = false

    init {
        viewModelScope.launch {
            preferences.settings.collect { settings ->
                if (!modelInitialized) {
                    modelInitialized = true
                    _uiState.update { it.copy(modelDraft = settings.model) }
                }
            }
        }
        checkBackend()
    }

    fun checkBackend() {
        viewModelScope.launch {
            _uiState.update { it.copy(backendChecking = true, error = null) }
            val healthy = repository.isBackendHealthy()
            val provider = if (healthy) runCatching { repository.getProvider() }.getOrNull() else null
            _uiState.update {
                it.copy(
                    backendChecking = false,
                    backendAvailable = healthy,
                    backendProvider = provider?.provider.orEmpty(),
                    backendModel = provider?.model.orEmpty()
                )
            }
        }
    }

    fun setDirectEnabled(value: Boolean) {
        viewModelScope.launch { preferences.setEnabled(value) }
    }

    fun onModelChange(value: String) {
        _uiState.update { it.copy(modelDraft = value, saved = false) }
    }

    fun onKeyChange(value: String) {
        _uiState.update { it.copy(keyDraft = value, saved = false) }
    }

    fun saveDirect() {
        val state = _uiState.value
        viewModelScope.launch {
            if (state.keyDraft.isNotBlank()) preferences.setApiKey(state.keyDraft)
            preferences.setModel(state.modelDraft)
            _uiState.update { it.copy(keyDraft = "", saved = true, error = null) }
        }
    }

    fun clearKey() {
        viewModelScope.launch {
            preferences.setApiKey("")
            preferences.setEnabled(false)
            _uiState.update { it.copy(keyDraft = "", saved = true) }
        }
    }
}
