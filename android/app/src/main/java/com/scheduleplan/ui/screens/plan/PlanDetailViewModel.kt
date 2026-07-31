package com.scheduleplan.ui.screens.plan

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.repository.PlanRepository
import com.scheduleplan.domain.model.Plan
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PlanDetailUiState(
    val plan: Plan? = null,
    val isLoading: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class PlanDetailViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val planRepository: PlanRepository
) : ViewModel() {

    private val planId: Long = savedStateHandle.get<Long>("planId") ?: 0L

    private val _uiState = MutableStateFlow(PlanDetailUiState())
    val uiState: StateFlow<PlanDetailUiState> = _uiState.asStateFlow()

    init {
        loadPlan()
    }

    private fun loadPlan() {
        if (planId <= 0L) {
            _uiState.value = PlanDetailUiState(error = "无效的计划 ID")
            return
        }
        viewModelScope.launch {
            _uiState.value = PlanDetailUiState(isLoading = true)
            val plan = planRepository.getPlanById(planId)
            _uiState.value = if (plan != null) {
                PlanDetailUiState(plan = plan)
            } else {
                PlanDetailUiState(error = "计划不存在")
            }
        }
    }

    fun deletePlan() {
        viewModelScope.launch {
            planRepository.deletePlan(planId)
        }
    }
}
