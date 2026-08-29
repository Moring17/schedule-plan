package com.scheduleplan.ui.screens.notifications

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.repository.AiFeaturesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class NotificationSettingsUiState(
    val loading: Boolean = true,
    val heartbeatOn: Boolean = true,
    val pushOn: Boolean = true,
    val count: Int = 0,
    val max: Int = 2,
    val lastAt: String? = null,
    val provider: String? = null,
    val topicConfigured: Boolean = false,
    val testResult: String? = null,
    val error: String? = null
)

@HiltViewModel
class NotificationSettingsViewModel @Inject constructor(
    private val repository: AiFeaturesRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(NotificationSettingsUiState())
    val uiState: StateFlow<NotificationSettingsUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true) }
            runCatching { repository.getHeartbeatStatus() }
                .onSuccess { st ->
                    if (st != null) {
                        _uiState.update {
                            it.copy(
                                loading = false,
                                heartbeatOn = st.on,
                                pushOn = st.pushOn,
                                count = st.count,
                                max = st.max,
                                lastAt = st.lastAt,
                                provider = st.provider,
                                topicConfigured = st.topicConfigured,
                                error = null
                            )
                        }
                    }
                }
                .onFailure { e ->
                    _uiState.update { it.copy(loading = false, error = e.message) }
                }
        }
    }

    fun setHeartbeat(on: Boolean) {
        viewModelScope.launch {
            runCatching { repository.setHeartbeat(on) }
                .onFailure { e -> _uiState.update { it.copy(error = e.message) } }
            load()
        }
    }

    fun setPush(on: Boolean) {
        val heartbeatOn = _uiState.value.heartbeatOn
        viewModelScope.launch {
            runCatching { repository.setHeartbeat(heartbeatOn, on) }
                .onFailure { e -> _uiState.update { it.copy(error = e.message) } }
            load()
        }
    }

    /** 立即试一次（后端调试端点：跳过时间窗，仍遵守开关与每夜配额）。 */
    fun testHeartbeat() {
        viewModelScope.launch {
            runCatching { repository.triggerHeartbeat() }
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
}
