package com.scheduleplan.ui.screens.settings

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.prefs.AiDirectPreferences
import com.scheduleplan.data.prefs.AiDirectSettings
import com.scheduleplan.data.prefs.ThemeMode
import com.scheduleplan.data.prefs.ThemePreferences
import com.scheduleplan.data.prefs.ThemeSettings
import com.scheduleplan.data.prefs.ThemeStyle
import com.scheduleplan.data.repository.AiFeaturesRepository
import com.scheduleplan.data.repository.PlanRepository
import com.scheduleplan.data.sync.SyncState
import com.scheduleplan.data.sync.SyncStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SettingsUiState(
    val loading: Boolean = true,
    val heartbeatOn: Boolean = true,
    val pushOn: Boolean = true,
    val count: Int = 0,
    val max: Int = 2,
    val lastAt: String? = null,
    val provider: String? = null,
    val topicConfigured: Boolean = false,
    val testResult: String? = null,
    val syncState: SyncState = SyncState(),
    val syncing: Boolean = false,
    val directKeyDraft: String = "",
    val directModelDraft: String = AiDirectSettings.DEFAULT_MODEL,
    val directSaved: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val aiFeaturesRepository: AiFeaturesRepository,
    private val planRepository: PlanRepository,
    private val themePreferences: ThemePreferences,
    private val aiDirectPreferences: AiDirectPreferences
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    val themeSettings: StateFlow<ThemeSettings> = themePreferences.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ThemeSettings())

    val directSettings: StateFlow<AiDirectSettings> = aiDirectPreferences.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AiDirectSettings())

    init {
        load()
        viewModelScope.launch {
            // 首次把已存的 Key/模型灌入草稿
            aiDirectPreferences.settings.collect { s ->
                _uiState.update { st ->
                    if (st.directKeyDraft.isEmpty() && st.directModelDraft == AiDirectSettings.DEFAULT_MODEL) {
                        st.copy(directKeyDraft = s.apiKey, directModelDraft = s.model)
                    } else {
                        st
                    }
                }
            }
        }
    }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true) }
            runCatching { aiFeaturesRepository.getHeartbeatStatus() to planRepository.getSyncState() }
                .onSuccess { (st, sync) ->
                    _uiState.update {
                        it.copy(
                            loading = false,
                            heartbeatOn = st?.on ?: true,
                            pushOn = st?.pushOn ?: true,
                            count = st?.count ?: 0,
                            max = st?.max ?: 2,
                            lastAt = st?.lastAt,
                            provider = st?.provider,
                            topicConfigured = st?.topicConfigured ?: false,
                            syncState = sync,
                            error = null
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update { it.copy(loading = false, error = e.message) }
                }
        }
    }

    fun syncNow() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    syncing = true,
                    syncState = SyncState(
                        status = SyncStatus.SYNCING,
                        lastSyncAt = it.syncState.lastSyncAt
                    )
                )
            }
            val result = planRepository.syncFromServer()
            _uiState.update {
                it.copy(
                    syncing = false,
                    syncState = planRepository.getSyncState(),
                    error = if (result.success) null else "无法连接服务器，显示本地数据"
                )
            }
        }
    }

    fun setHeartbeat(on: Boolean) {
        viewModelScope.launch {
            runCatching { aiFeaturesRepository.setHeartbeat(on) }
                .onFailure { e -> _uiState.update { it.copy(error = e.message) } }
            load()
        }
    }

    fun setPush(on: Boolean) {
        val heartbeatOn = _uiState.value.heartbeatOn
        viewModelScope.launch {
            runCatching { aiFeaturesRepository.setHeartbeat(heartbeatOn, on) }
                .onFailure { e -> _uiState.update { it.copy(error = e.message) } }
            load()
        }
    }

    fun testHeartbeat() {
        viewModelScope.launch {
            runCatching { aiFeaturesRepository.triggerHeartbeat() }
                .onSuccess { r ->
                    _uiState.update {
                        it.copy(
                            testResult = if (r?.ok == true) {
                                "已唤醒，今晚第 ${r.count} 次"
                            } else {
                                r?.reason ?: "未执行"
                            }
                        )
                    }
                }
                .onFailure { e -> _uiState.update { it.copy(error = e.message) } }
            load()
        }
    }

    fun setThemeStyle(style: ThemeStyle) {
        viewModelScope.launch { themePreferences.setStyle(style) }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { themePreferences.setMode(mode) }
    }

    fun setDirectEnabled(enabled: Boolean) {
        viewModelScope.launch { aiDirectPreferences.setEnabled(enabled) }
    }

    fun onDirectKeyChange(key: String) {
        _uiState.update { it.copy(directKeyDraft = key, directSaved = false) }
    }

    fun onDirectModelChange(model: String) {
        _uiState.update { it.copy(directModelDraft = model, directSaved = false) }
    }

    fun saveDirect() {
        viewModelScope.launch {
            aiDirectPreferences.setApiKey(_uiState.value.directKeyDraft)
            aiDirectPreferences.setModel(_uiState.value.directModelDraft)
            _uiState.update { it.copy(directSaved = true) }
        }
    }
}
