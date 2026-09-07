package com.scheduleplan.ui.screens.model

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.BuildConfig
import com.scheduleplan.data.prefs.AiDirectPreferences
import com.scheduleplan.data.prefs.AiDirectSettings
import com.scheduleplan.data.prefs.AiProvider
import com.scheduleplan.data.prefs.AiRouteMode
import com.scheduleplan.data.remote.dto.AiProviderOption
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
    val backendProviders: List<AiProviderOption> = emptyList(),
    val switchingBackendProvider: String? = null,
    val modelDraft: String = AiProvider.DEEPSEEK.defaultModel,
    val baseUrlDraft: String = AiProvider.DEEPSEEK.defaultBaseUrl,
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
    private var draftProvider: AiProvider? = null

    init {
        viewModelScope.launch {
            preferences.settings.collect { settings ->
                if (draftProvider != settings.provider) {
                    draftProvider = settings.provider
                    _uiState.update {
                        it.copy(
                            modelDraft = settings.model,
                            baseUrlDraft = settings.baseUrl,
                            keyDraft = "",
                            saved = false,
                            error = null
                        )
                    }
                }
            }
        }
        if (BuildConfig.BACKEND_ENABLED) {
            checkBackend()
        } else {
            _uiState.update { it.copy(backendChecking = false) }
        }
    }

    fun checkBackend() {
        if (!BuildConfig.BACKEND_ENABLED) return
        viewModelScope.launch {
            _uiState.update { it.copy(backendChecking = true, error = null) }
            val healthy = repository.isBackendHealthy()
            val provider = if (healthy) runCatching { repository.getProvider() }.getOrNull() else null
            _uiState.update {
                it.copy(
                    backendChecking = false,
                    backendAvailable = healthy,
                    backendProvider = provider?.provider.orEmpty(),
                    backendModel = provider?.model.orEmpty(),
                    backendProviders = provider?.providers.orEmpty()
                )
            }
        }
    }

    fun setRouteMode(mode: AiRouteMode) {
        viewModelScope.launch {
            preferences.setRouteMode(if (BuildConfig.BACKEND_ENABLED) mode else AiRouteMode.DIRECT)
        }
    }

    fun selectDirectProvider(provider: AiProvider) {
        if (provider == directSettings.value.provider) return
        viewModelScope.launch { preferences.setProvider(provider) }
    }

    fun selectBackendProvider(provider: String) {
        if (!_uiState.value.backendAvailable || provider == _uiState.value.backendProvider) return
        viewModelScope.launch {
            _uiState.update { it.copy(switchingBackendProvider = provider, error = null) }
            runCatching { repository.setProvider(provider) }
                .onSuccess { result ->
                    _uiState.update {
                        it.copy(
                            backendProvider = result?.provider ?: provider,
                            backendModel = result?.model.orEmpty(),
                            backendProviders = result?.providers ?: it.backendProviders,
                            switchingBackendProvider = null
                        )
                    }
                }
                .onFailure { error ->
                    _uiState.update {
                        it.copy(
                            switchingBackendProvider = null,
                            error = error.message ?: "后端模型切换失败"
                        )
                    }
                }
        }
    }

    fun onModelChange(value: String) {
        _uiState.update { it.copy(modelDraft = value, saved = false, error = null) }
    }

    fun onBaseUrlChange(value: String) {
        _uiState.update { it.copy(baseUrlDraft = value, saved = false, error = null) }
    }

    fun onKeyChange(value: String) {
        _uiState.update { it.copy(keyDraft = value, saved = false, error = null) }
    }

    fun saveDirect() {
        val state = _uiState.value
        val current = directSettings.value
        when {
            state.modelDraft.isBlank() -> {
                _uiState.update { it.copy(error = "模型名称不能为空") }
                return
            }
            !state.baseUrlDraft.trim().startsWith("https://") -> {
                _uiState.update { it.copy(error = "直连接口必须使用 HTTPS") }
                return
            }
            state.keyDraft.isBlank() && current.apiKey.isBlank() -> {
                _uiState.update { it.copy(error = "请填写 ${current.provider.label} API Key") }
                return
            }
        }
        viewModelScope.launch {
            preferences.saveProvider(
                provider = current.provider,
                apiKey = state.keyDraft.takeIf { it.isNotBlank() },
                model = state.modelDraft,
                baseUrl = state.baseUrlDraft
            )
            _uiState.update { it.copy(keyDraft = "", saved = true, error = null) }
        }
    }

    fun clearKey() {
        val provider = directSettings.value.provider
        viewModelScope.launch {
            preferences.clearApiKey(provider)
            _uiState.update { it.copy(keyDraft = "", saved = true, error = null) }
        }
    }
}
