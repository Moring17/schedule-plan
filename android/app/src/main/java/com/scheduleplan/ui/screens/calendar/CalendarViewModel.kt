package com.scheduleplan.ui.screens.calendar

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.remote.dto.CalEventItem
import com.scheduleplan.data.repository.AiFeaturesRepository
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.YearMonth
import javax.inject.Inject

data class CalendarUiState(
    val yearMonth: YearMonth = YearMonth.now(),
    val events: List<CalEventItem> = emptyList(),
    val moods: Map<String, String> = emptyMap(),
    val selectedDate: LocalDate = LocalDate.now(),
    val input: String = "",
    val error: String? = null
) {
    val cells: List<CalendarDayCell> by lazy { buildCells() }

    private fun buildCells(): List<CalendarDayCell> {
        val first = yearMonth.atDay(1)
        val offset = (first.dayOfWeek.value + 6) % 7 // 周一开头
        val prevMonth = yearMonth.minusMonths(1)
        val prevDays = prevMonth.lengthOfMonth()
        val cells = mutableListOf<CalendarDayCell>()
        for (i in 0 until offset) {
            val d = prevMonth.atDay(prevDays - offset + 1 + i)
            cells.add(cell(d, inMonth = false))
        }
        for (d in 1..yearMonth.lengthOfMonth()) {
            cells.add(cell(yearMonth.atDay(d), inMonth = true))
        }
        var fill = 7 - cells.size % 7
        if (fill == 7) fill = 0
        val nextMonth = yearMonth.plusMonths(1)
        for (i in 1..fill) {
            cells.add(cell(nextMonth.atDay(i), inMonth = false))
        }
        return cells
    }

    private fun cell(d: LocalDate, inMonth: Boolean): CalendarDayCell {
        val dateKey = d.toString()
        return CalendarDayCell(
            date = d,
            dayLabel = d.dayOfMonth.toString(),
            inMonth = inMonth,
            hasEvent = events.any { it.date == dateKey },
            hasMood = moods.containsKey(dateKey)
        )
    }

    fun eventsOf(date: LocalDate): List<CalEventItem> =
        events.filter { it.date == date.toString() }

    fun moodOf(date: LocalDate): String? = moods[date.toString()]
}

@HiltViewModel
class CalendarViewModel @Inject constructor(
    private val repository: AiFeaturesRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(CalendarUiState())
    val uiState: StateFlow<CalendarUiState> = _uiState.asStateFlow()

    init {
        load()
    }

    fun load() {
        val ym = _uiState.value.yearMonth
        viewModelScope.launch {
            runCatching { repository.getCal(ym.year, ym.monthValue, allowFetch = false) }
                .onSuccess { data ->
                    _uiState.update {
                        it.copy(
                            events = data.events,
                            moods = data.moods.mapValues { e -> e.value.mood }
                        )
                    }
                }
            runCatching { repository.refreshCal(ym.year, ym.monthValue) }
                .onSuccess { data ->
                    _uiState.update {
                        it.copy(
                            events = data.events,
                            moods = data.moods.mapValues { e -> e.value.mood },
                            error = null
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update { st ->
                        if (st.events.isEmpty() && st.moods.isEmpty()) {
                            st.copy(error = e.message)
                        } else {
                            st
                        }
                    }
                }
        }
    }

    fun previousMonth() {
        _uiState.update { it.copy(yearMonth = it.yearMonth.minusMonths(1), selectedDate = it.yearMonth.minusMonths(1).atDay(1)) }
        load()
    }

    fun nextMonth() {
        _uiState.update { it.copy(yearMonth = it.yearMonth.plusMonths(1), selectedDate = it.yearMonth.plusMonths(1).atDay(1)) }
        load()
    }

    fun selectDate(date: LocalDate) {
        _uiState.update { it.copy(selectedDate = date) }
    }

    fun onInputChange(text: String) {
        _uiState.update { it.copy(input = text) }
    }

    fun addEvent() {
        val text = _uiState.value.input.trim()
        val date = _uiState.value.selectedDate
        if (text.isEmpty()) return
        viewModelScope.launch {
            runCatching {
                repository.addCalEvent(date.toString(), text, null)
                repository.getCal(_uiState.value.yearMonth.year, _uiState.value.yearMonth.monthValue)
            }.onSuccess { data ->
                _uiState.update {
                    it.copy(
                        events = data.events,
                        moods = data.moods.mapValues { e -> e.value.mood },
                        input = ""
                    )
                }
            }.onFailure { e -> _uiState.update { it.copy(error = e.message) } }
        }
    }

    fun deleteEvent(id: Long) {
        viewModelScope.launch {
            runCatching {
                repository.deleteCalEvent(id)
                repository.getCal(_uiState.value.yearMonth.year, _uiState.value.yearMonth.monthValue)
            }.onSuccess { data ->
                _uiState.update { it.copy(events = data.events, moods = data.moods.mapValues { e -> e.value.mood }) }
            }.onFailure { e -> _uiState.update { it.copy(error = e.message) } }
        }
    }

    fun setMood(mood: String) {
        val date = _uiState.value.selectedDate
        viewModelScope.launch {
            runCatching {
                repository.setMood(date.toString(), mood)
                repository.getCal(_uiState.value.yearMonth.year, _uiState.value.yearMonth.monthValue)
            }.onSuccess { data ->
                _uiState.update { it.copy(moods = data.moods.mapValues { e -> e.value.mood }) }
            }.onFailure { e -> _uiState.update { it.copy(error = e.message) } }
        }
    }
}
