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
            runCatching { repository.getWhispers() }
                .onSuccess { list -> _uiState.update { it.copy(whispers = list, loading = false) } }
            runCatching { repository.refreshWhispers() }
                .onSuccess { list ->
                    _uiState.update { it.copy(whispers = list, loading = false, error = null) }
                }
                .onFailure { e ->
                    _uiState.update { st ->
                        if (st.whispers.isEmpty()) {
                            st.copy(loading = false, error = e.message)
                        } else {
                            st.copy(loading = false)
                        }
                    }
                }
        }
    }

    fun send() {
        val text = _uiState.value.input.trim()
        if (text.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                repository.postWhisper("her", text)
                repository.getWhispers()
            }.onSuccess { list ->
                _uiState.update { it.copy(whispers = list, input = "") }
            }.onFailure { e ->
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }

    fun delete(id: Long) {
        viewModelScope.launch {
            runCatching {
                repository.deleteWhisper(id)
                repository.getWhispers()
            }.onSuccess { list ->
                _uiState.update { it.copy(whispers = list) }
            }.onFailure { e ->
                _uiState.update { it.copy(error = e.message) }
            }
        }
    }
}
