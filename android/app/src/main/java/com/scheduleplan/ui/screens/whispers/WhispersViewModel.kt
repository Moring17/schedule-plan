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
        if (text.isEmpty() || _uiState.value.loading) return
        viewModelScope.launch {
            val list = repository.postWhisper("her", text)
            _uiState.update { st ->
                if (list != null) {
                    st.copy(whispers = list, input = "", error = null)
                } else {
                    st.copy(error = "没发出去——网络不通，稍后再试")
                }
            }
        }
    }

    fun delete(id: Long) {
        viewModelScope.launch {
            val list = repository.deleteWhisper(id)
            _uiState.update { st ->
                if (list != null) {
                    st.copy(whispers = list, error = null)
                } else {
                    st.copy(error = "没删掉——网络不通，稍后再试")
                }
            }
        }
    }
}
