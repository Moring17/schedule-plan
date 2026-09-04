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
    val editor: MemoryItemDto? = null,
    val creating: Boolean = false,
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

    fun openCreate() {
        _uiState.update {
            it.copy(
                creating = true,
                editor = MemoryItemDto(
                    id = 0,
                    type = "memory",
                    title = "",
                    content = "",
                    importance = 2,
                    layer = "L1",
                    status = "pending",
                    injectionEnabled = false
                )
            )
        }
    }

    fun deleteMemory(id: Long) {
        viewModelScope.launch {
            runCatching { repository.deleteMemory(id) }
                .onSuccess { memories -> _uiState.update { it.copy(memories = memories) } }
                .onFailure { error -> _uiState.update { it.copy(error = error.message) } }
        }
    }

    fun setInjectionEnabled(memory: MemoryItemDto, enabled: Boolean) {
        if (enabled && _uiState.value.memories.count { it.status == "approved" && it.injectionEnabled } >= 200) {
            _uiState.update { it.copy(error = "已有 200 条记忆参与召回，请先停用一条再启用新记忆。") }
            return
        }
        val changed = memory.copy(
            injectionEnabled = enabled,
            status = if (enabled) "approved" else "pending"
        )
        viewModelScope.launch {
            runCatching { repository.updateMemory(changed) }
                .onSuccess { memories -> _uiState.update { it.copy(memories = memories) } }
                .onFailure { error -> _uiState.update { it.copy(error = error.message) } }
        }
    }

    fun openEditor(memory: MemoryItemDto) {
        _uiState.update { it.copy(editor = memory, creating = false) }
    }

    fun closeEditor() {
        _uiState.update { it.copy(editor = null, creating = false) }
    }

    fun editTitle(value: String) {
        _uiState.update { state -> state.copy(editor = state.editor?.copy(title = value)) }
    }

    fun editContent(value: String) {
        _uiState.update { state -> state.copy(editor = state.editor?.copy(content = value)) }
    }

    fun editLayer(value: String) {
        val importance = when (value) { "L1" -> 2; "L2" -> 4; else -> 5 }
        _uiState.update { state -> state.copy(editor = state.editor?.copy(layer = value, importance = importance)) }
    }

    fun editStatus(value: String) {
        _uiState.update { state ->
            state.copy(editor = state.editor?.copy(status = value, injectionEnabled = if (value == "pending") false else state.editor.injectionEnabled))
        }
    }

    fun editInjection(value: Boolean) {
        _uiState.update { state -> state.copy(editor = state.editor?.copy(injectionEnabled = value)) }
    }

    fun saveEditor() {
        val editor = _uiState.value.editor ?: return
        if (editor.title.isNullOrBlank() || editor.content.isBlank()) return
        val creating = _uiState.value.creating
        viewModelScope.launch {
            runCatching {
                if (creating) {
                    repository.createMemory(
                        title = editor.title.orEmpty().trim(),
                        content = editor.content.trim(),
                        importance = editor.importance,
                        layer = editor.layer,
                        status = "pending",
                        injectionEnabled = false
                    )
                } else {
                    repository.updateMemory(editor.copy(title = editor.title.orEmpty().trim(), content = editor.content.trim()))
                }
            }
                .onSuccess { memories -> _uiState.update { it.copy(memories = memories, editor = null, creating = false) } }
                .onFailure { error -> _uiState.update { it.copy(error = error.message) } }
        }
    }
}
