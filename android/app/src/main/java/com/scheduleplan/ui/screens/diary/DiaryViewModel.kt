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
    val inputHers: String = "",
    val inputQuote: String = "",
    val initialized: Boolean = false,
    val busy: Boolean = false,
    val error: String? = null
) {
    val loading: Boolean get() = !initialized
}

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
            runCatching { repository.flushOfflineWrites() }
            // 缓存优先：本地有就先显示，再后台刷新
            runCatching {
                DiaryAllData(
                    repository.getDiaryStories(allowFetch = false),
                    repository.getHerDiary(allowFetch = false),
                    repository.getNightNotes(allowFetch = false),
                    repository.getQuotes(allowFetch = false)
                )
            }.onSuccess { d ->
                _uiState.update {
                    it.copy(
                        stories = d.stories,
                        hers = d.hers,
                        nights = d.nights,
                        quotes = d.quotes,
                        initialized = true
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
                .onSuccess { list -> _uiState.update { it.copy(stories = list, initialized = true) } }
                .onFailure { e ->
                    _uiState.update { st ->
                        if (st.stories.isEmpty()) st.copy(initialized = true, error = e.message) else st
                    }
                }
        }
        viewModelScope.launch {
            runCatching { repository.refreshHerDiary() }
                .onSuccess { list ->
                    val pending = runCatching { repository.pendingHerDiary() }.getOrDefault(emptyList())
                    _uiState.update { it.copy(hers = list + pending, initialized = true) }
                }
                .onFailure { e ->
                    _uiState.update { st ->
                        if (st.hers.isEmpty()) st.copy(initialized = true, error = e.message) else st
                    }
                }
        }
        viewModelScope.launch {
            runCatching { repository.refreshNightNotes() }
                .onSuccess { list -> _uiState.update { it.copy(nights = list, initialized = true) } }
                .onFailure { e ->
                    _uiState.update { st ->
                        if (st.nights.isEmpty()) st.copy(initialized = true, error = e.message) else st
                    }
                }
        }
        viewModelScope.launch {
            runCatching { repository.refreshQuotes() }
                .onSuccess { list ->
                    val pending = runCatching { repository.pendingQuotes() }.getOrDefault(emptyList())
                    _uiState.update { it.copy(quotes = list + pending, initialized = true) }
                }
                .onFailure { e ->
                    _uiState.update { st ->
                        if (st.quotes.isEmpty()) st.copy(initialized = true, error = e.message) else st
                    }
                }
        }
    }

    fun switchView(view: String) {
        _uiState.update { it.copy(view = view) }
    }

    fun onHersInput(text: String) {
        _uiState.update { it.copy(inputHers = text) }
    }

    fun onQuoteInput(text: String) {
        _uiState.update { it.copy(inputQuote = text) }
    }

    fun dismissError() {
        _uiState.update { it.copy(error = null) }
    }

    fun addHerDiary() {
        val text = _uiState.value.inputHers.trim()
        if (text.isEmpty() || _uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            val list = repository.postHerDiary(text)
            _uiState.update { st ->
                if (list != null) {
                    st.copy(hers = list, inputHers = "", busy = false, error = null)
                } else {
                    // 断网：已入离线队列，乐观展示一条（负 id），联网后自动补传
                    st.copy(
                        hers = st.hers.filterNot { it.id < 0 } +
                            runCatching { repository.pendingHerDiary() }.getOrDefault(emptyList()),
                        inputHers = "",
                        busy = false,
                        error = null
                    )
                }
            }
        }
    }

    fun addQuote() {
        val text = _uiState.value.inputQuote.trim()
        if (text.isEmpty() || _uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            val list = repository.postQuote(text, null)
            _uiState.update { st ->
                if (list != null) {
                    st.copy(quotes = list, inputQuote = "", busy = false, error = null)
                } else {
                    st.copy(
                        quotes = st.quotes.filterNot { it.id < 0 } +
                            runCatching { repository.pendingQuotes() }.getOrDefault(emptyList()),
                        inputQuote = "",
                        busy = false,
                        error = null
                    )
                }
            }
        }
    }

    fun deleteHerDiary(id: Long) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            if (id < 0) {
                runCatching { repository.removePendingWrite("hers", id) }
                _uiState.update { st -> st.copy(hers = st.hers.filterNot { it.id == id }) }
                return@launch
            }
            _uiState.update { it.copy(busy = true) }
            val list = repository.deleteHerDiary(id)
            _uiState.update { st ->
                if (list != null) {
                    st.copy(hers = list, busy = false, error = null)
                } else {
                    st.copy(busy = false, error = "没删掉——网络不通，稍后再试")
                }
            }
        }
    }

    fun deleteNightNote(id: Long) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true) }
            val list = repository.deleteNightNote(id)
            _uiState.update { st ->
                if (list != null) {
                    st.copy(nights = list, busy = false, error = null)
                } else {
                    st.copy(busy = false, error = "没删掉——网络不通，稍后再试")
                }
            }
        }
    }

    fun deleteQuote(id: Long) {
        if (_uiState.value.busy) return
        viewModelScope.launch {
            if (id < 0) {
                runCatching { repository.removePendingWrite("quote", id) }
                _uiState.update { st -> st.copy(quotes = st.quotes.filterNot { it.id == id }) }
                return@launch
            }
            _uiState.update { it.copy(busy = true) }
            val list = repository.deleteQuote(id)
            _uiState.update { st ->
                if (list != null) {
                    st.copy(quotes = list, busy = false, error = null)
                } else {
                    st.copy(busy = false, error = "没删掉——网络不通，稍后再试")
                }
            }
        }
    }
}
