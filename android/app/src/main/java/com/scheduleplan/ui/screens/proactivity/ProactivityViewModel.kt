package com.scheduleplan.ui.screens.proactivity

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.repository.AiFeaturesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class ProactivityUiState(
    val loading: Boolean = true,
    val heartbeatOn: Boolean = true,
    val pushOn: Boolean = true,
    val count: Int = 0,
    val max: Int = 2,
    val lastAt: String? = null,
    val pushProvider: String? = null,
    val topic: String? = null,
    val heartbeatTestResult: String? = null,
    val pushTestResult: String? = null,
    val error: String? = null
)

@HiltViewModel
class ProactivityViewModel @Inject constructor(
    private val repository: AiFeaturesRepository
) : ViewModel() {
    private val _uiState = MutableStateFlow(ProactivityUiState())
    val uiState: StateFlow<ProactivityUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            runCatching { repository.getHeartbeatStatus() }
                .onSuccess { status ->
                    _uiState.update {
                        it.copy(
                            loading = false,
                            heartbeatOn = status?.on ?: true,
                            pushOn = status?.pushOn ?: true,
                            count = status?.count ?: 0,
                            max = status?.max ?: 2,
                            lastAt = status?.lastAt,
                            pushProvider = status?.provider,
                            topic = status?.topic
                        )
                    }
                }
                .onFailure { error ->
                    _uiState.update { it.copy(loading = false, error = error.message) }
                }
        }
    }

    fun setHeartbeat(value: Boolean) {
        viewModelScope.launch {
            runCatching { repository.setHeartbeat(value) }
                .onFailure { error -> _uiState.update { it.copy(error = error.message) } }
            load()
        }
    }

    fun setPush(value: Boolean) {
        viewModelScope.launch {
            runCatching { repository.setHeartbeat(_uiState.value.heartbeatOn, value) }
                .onFailure { error -> _uiState.update { it.copy(error = error.message) } }
            load()
        }
    }

    fun testHeartbeat() {
        viewModelScope.launch {
            runCatching { repository.triggerHeartbeat() }
                .onSuccess { result ->
                    _uiState.update {
                        it.copy(
                            heartbeatTestResult = if (result?.ok == true) {
                                "已唤醒，今晚第 ${result.count} 次"
                            } else {
                                result?.reason ?: "未执行"
                            }
                        )
                    }
                }
                .onFailure { error -> _uiState.update { it.copy(error = error.message) } }
            load()
        }
    }

    fun testPush() {
        viewModelScope.launch {
            _uiState.update { it.copy(pushTestResult = "发送中…") }
            runCatching { repository.testPush() }
                .onSuccess { result ->
                    _uiState.update {
                        it.copy(
                            pushTestResult = when {
                                result?.delivered == true -> "测试推送已发出"
                                result?.provider == "none" -> "推送通道未配置"
                                else -> "发送失败，请检查服务端日志与网络"
                            }
                        )
                    }
                }
                .onFailure { error -> _uiState.update { it.copy(error = error.message) } }
        }
    }
}
