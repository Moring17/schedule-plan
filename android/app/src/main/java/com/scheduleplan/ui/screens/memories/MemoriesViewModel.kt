package com.scheduleplan.ui.screens.memories

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.remote.dto.MemoryItemDto
import com.scheduleplan.data.repository.AiFeaturesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class MemoriesUiState(
    val loading: Boolean = false,
    val memories: List<MemoryItemDto> = emptyList(),
    val memoryInput: String = "",
    val error: String? = null
)

/** 记忆库仅管理长期记忆；用户资料和角色人设由 PeopleViewModel 单独负责。 */
@HiltViewModel
class MemoriesViewModel @Inject constructor(
    private val repository: AiFeaturesRepository
) : ViewModel() {
    private val _uiState = MutableStateFlow(MemoriesUiState())
    val uiState: StateFlow<MemoriesUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true, error = null) }
            runCatching { repository.getMemories(allowFetch = false) }
                .onSuccess { memories ->
                    _uiState.update { it.copy(loading = false, memories = memories) }
                }
            viewModelScope.launch { runCatching { repository.flushOfflineWrites() } }
            runCatching { repository.refreshMemories() }
                .onSuccess { memories ->
                    _uiState.update { it.copy(loading = false, memories = memories, error = null) }
                }
                .onFailure { error ->
                    _uiState.update { state ->
                        state.copy(
                            loading = false,
                            error = if (state.memories.isEmpty()) error.message else null
                        )
                    }
                }
        }
    }

    fun onMemoryInputChange(text: String) {
        _uiState.update { it.copy(memoryInput = text) }
    }

    fun addMemory() {
        val text = _uiState.value.memoryInput.trim()
        if (text.isEmpty()) return
        viewModelScope.launch {
            runCatching { repository.createMemory(text, 4) }
                .onSuccess { memories ->
                    _uiState.update { it.copy(memories = memories, memoryInput = "") }
                }
                .onFailure { error -> _uiState.update { it.copy(error = error.message) } }
        }
    }

    fun deleteMemory(id: Long) {
        viewModelScope.launch {
            runCatching { repository.deleteMemory(id) }
                .onSuccess { memories -> _uiState.update { it.copy(memories = memories) } }
                .onFailure { error -> _uiState.update { it.copy(error = error.message) } }
        }
    }
}
