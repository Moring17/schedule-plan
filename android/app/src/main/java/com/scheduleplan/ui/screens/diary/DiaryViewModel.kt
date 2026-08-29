package com.scheduleplan.ui.screens.diary

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.remote.dto.DiaryStoryItem
import com.scheduleplan.data.remote.dto.HerDiaryItem
import com.scheduleplan.data.remote.dto.NightNoteItem
import com.scheduleplan.data.remote.dto.QuoteItem
import com.scheduleplan.data.repository.AiFeaturesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class DiaryUiState(
    val view: String = "时间线",
    val stories: List<DiaryStoryItem> = emptyList(),
    val hers: List<HerDiaryItem> = emptyList(),
    val nights: List<NightNoteItem> = emptyList(),
    val quotes: List<QuoteItem> = emptyList(),
    val input: String = "",
    val error: String? = null
)

private data class DiaryAllData(
    val stories: List<DiaryStoryItem>,
    val hers: List<HerDiaryItem>,
    val nights: List<NightNoteItem>,
    val quotes: List<QuoteItem>
)

@HiltViewModel
class DiaryViewModel @Inject constructor(
    private val repository: AiFeaturesRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(DiaryUiState())
    val uiState: StateFlow<DiaryUiState> = _uiState.asStateFlow()

    init {
        loadAll()
    }

    fun loadAll() {
        viewModelScope.launch {
            runCatching {
                val stories = repository.getDiaryStories()
                val hers = repository.getHerDiary()
                val nights = repository.getNightNotes()
                val quotes = repository.getQuotes()
                DiaryAllData(stories, hers, nights, quotes)
            }.onSuccess { d ->
                _uiState.update {
                    it.copy(
                        stories = d.stories,
                        hers = d.hers,
                        nights = d.nights,
                        quotes = d.quotes
                    )
                }
            }
            refreshAll()
        }
    }

    /** 后台并行刷新四个视图；失败时仅在无缓存数据的情况下报错。 */
    private fun refreshAll() {
        viewModelScope.launch {
            runCatching { repository.refreshDiaryStories() }
                .onSuccess { list -> _uiState.update { it.copy(stories = list, error = null) } }
                .onFailure { e ->
                    _uiState.update { st ->
                        if (st.stories.isEmpty()) st.copy(error = e.message) else st
                    }
                }
        }
        viewModelScope.launch {
            runCatching { repository.refreshHerDiary() }
                .onSuccess { list -> _uiState.update { it.copy(hers = list, error = null) } }
                .onFailure { e ->
                    _uiState.update { st ->
                        if (st.hers.isEmpty()) st.copy(error = e.message) else st
                    }
                }
        }
        viewModelScope.launch {
            runCatching { repository.refreshNightNotes() }
                .onSuccess { list -> _uiState.update { it.copy(nights = list, error = null) } }
                .onFailure { e ->
                    _uiState.update { st ->
                        if (st.nights.isEmpty()) st.copy(error = e.message) else st
                    }
                }
        }
        viewModelScope.launch {
            runCatching { repository.refreshQuotes() }
                .onSuccess { list -> _uiState.update { it.copy(quotes = list, error = null) } }
                .onFailure { e ->
                    _uiState.update { st ->
                        if (st.quotes.isEmpty()) st.copy(error = e.message) else st
                    }
                }
        }
    }

    fun switchView(view: String) {
        _uiState.update { it.copy(view = view, input = "") }
    }

    fun onInputChange(text: String) {
        _uiState.update { it.copy(input = text) }
    }

    fun addHerDiary() {
        val text = _uiState.value.input.trim()
        if (text.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                repository.postHerDiary(text)
                repository.getHerDiary()
            }.onSuccess { list ->
                _uiState.update { it.copy(hers = list, input = "") }
            }.onFailure { e -> _uiState.update { it.copy(error = e.message) } }
        }
    }

    fun addQuote() {
        val text = _uiState.value.input.trim()
        if (text.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                repository.postQuote(text, null)
                repository.getQuotes()
            }.onSuccess { list ->
                _uiState.update { it.copy(quotes = list, input = "") }
            }.onFailure { e -> _uiState.update { it.copy(error = e.message) } }
        }
    }

    fun deleteQuote(id: Long) {
        viewModelScope.launch {
            runCatching {
                repository.deleteQuote(id)
                repository.getQuotes()
            }.onSuccess { list ->
                _uiState.update { it.copy(quotes = list) }
            }.onFailure { e -> _uiState.update { it.copy(error = e.message) } }
        }
    }
}
