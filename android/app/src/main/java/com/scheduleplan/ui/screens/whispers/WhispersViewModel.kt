package com.scheduleplan.ui.screens.whispers

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.remote.dto.WhisperItem
import com.scheduleplan.data.repository.AiFeaturesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class WhispersUiState(
    val whispers: List<WhisperItem> = emptyList(),
    val input: String = "",
    val loading: Boolean = true,
    val error: String? = null
)

@HiltViewModel
class WhispersViewModel @Inject constructor(
    private val repository: AiFeaturesRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(WhispersUiState())
    val uiState: StateFlow<WhispersUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun onInputChange(text: String) {
        _uiState.update { it.copy(input = text) }
    }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            // 缓存优先，离线补传不能阻塞悄悄话页面首屏和输入。
            runCatching { repository.getWhispers(allowFetch = false) }
                .onSuccess { list -> _uiState.update { it.copy(whispers = list, loading = false) } }
            mergePending()
            viewModelScope.launch {
                runCatching { repository.flushOfflineWrites() }
                runCatching { repository.refreshWhispers() }
                    .onSuccess { list -> _uiState.update { it.copy(whispers = list, error = null) } }
                mergePending()
            }
        }
    }

    /** 服务端列表 + 未补传草稿（负数临时 id），草稿在网络恢复补传后自然消失。 */
    private suspend fun mergePending() {
        val pending = runCatching { repository.pendingWhispers() }.getOrDefault(emptyList())
        if (pending.isEmpty()) return
        _uiState.update { st ->
            val withoutPending = st.whispers.filterNot { it.id < 0 }
            st.copy(whispers = withoutPending + pending)
        }
    }

    fun send() {
        val text = _uiState.value.input.trim()
        if (text.isEmpty() || _uiState.value.loading) return
        viewModelScope.launch {
            val list = repository.postWhisper("her", text)
            _uiState.update { it.copy(whispers = list, input = "", error = null) }
        }
    }

    fun delete(id: Long) {
        viewModelScope.launch {
            val list = repository.deleteWhisper(id)
            _uiState.update { it.copy(whispers = list, error = null) }
        }
    }
}
