package com.scheduleplan.ui.screens.search

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.repository.PlanRepository
import com.scheduleplan.domain.model.Plan
import com.scheduleplan.domain.model.PlanStatus
import com.scheduleplan.domain.model.Priority
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import javax.inject.Inject

data class SearchUiState(
    val plans: List<Plan> = emptyList(),
    val query: String = "",
    val filterPriority: Priority? = null,
    val filterStatus: PlanStatus? = null,
    val filterTagId: Long? = null,
    val error: String? = null
)

@HiltViewModel
class SearchViewModel @Inject constructor(
    private val planRepository: PlanRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(SearchUiState())
    val uiState: StateFlow<SearchUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            planRepository.getAllPlans()
                .catch { e ->
                    _uiState.value = _uiState.value.copy(error = e.message)
                }
                .collect { plans ->
                    _uiState.value = _uiState.value.copy(plans = plans)
                }
        }
    }

    fun updateQuery(query: String) {
        _uiState.value = _uiState.value.copy(query = query)
    }

    fun togglePriority(priority: Priority?) {
        _uiState.value = _uiState.value.copy(
            filterPriority = if (_uiState.value.filterPriority == priority) null else priority
        )
    }

    fun toggleStatus(status: PlanStatus?) {
        _uiState.value = _uiState.value.copy(
            filterStatus = if (_uiState.value.filterStatus == status) null else status
        )
    }

    fun toggleTag(tagId: Long?) {
        _uiState.value = _uiState.value.copy(
            filterTagId = if (_uiState.value.filterTagId == tagId) null else tagId
        )
    }

    fun clearFilters() {
        _uiState.value = _uiState.value.copy(
            query = "",
            filterPriority = null,
            filterStatus = null,
            filterTagId = null
        )
    }

    fun toggleComplete(plan: Plan) {
        viewModelScope.launch {
            planRepository.setCompleted(plan.id, plan.status != PlanStatus.COMPLETED)
        }
    }

    fun deletePlan(id: Long) {
        viewModelScope.launch {
            planRepository.deletePlan(id)
        }
    }
}
