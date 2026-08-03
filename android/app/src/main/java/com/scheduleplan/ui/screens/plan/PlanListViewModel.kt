package com.scheduleplan.ui.screens.plan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.repository.PlanRepository
import com.scheduleplan.data.sync.SyncState
import com.scheduleplan.data.sync.SyncStatus
import com.scheduleplan.domain.model.Plan
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PlanListUiState(
    val plans: List<Plan> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null,
    val syncState: SyncState = SyncState()
)

@HiltViewModel
class PlanListViewModel @Inject constructor(
    private val planRepository: PlanRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(PlanListUiState())
    val uiState: StateFlow<PlanListUiState> = _uiState.asStateFlow()

    init {
        loadPlans()
    }

    fun loadPlans() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(
                isLoading = _uiState.value.plans.isEmpty(),
                error = null,
                syncState = SyncState(
                    status = SyncStatus.SYNCING,
                    lastSyncAt = _uiState.value.syncState.lastSyncAt
                )
            )
            val result = planRepository.syncFromServer()
            _uiState.value = _uiState.value.copy(
                error = if (result.success) null else "无法连接服务器，显示本地数据",
                syncState = planRepository.getSyncState()
            )
            planRepository.getAllPlans()
                .catch { e ->
                    _uiState.value = _uiState.value.copy(
                        error = e.message,
                        isLoading = false
                    )
                }
                .collect { plans ->
                    _uiState.value = _uiState.value.copy(
                        plans = plans,
                        isLoading = false
                    )
                }
        }
    }

    fun deletePlan(id: Long) {
        viewModelScope.launch {
            planRepository.deletePlan(id)
        }
    }
}
