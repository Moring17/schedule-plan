package com.scheduleplan.ui.screens.sync

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.BuildConfig
import com.scheduleplan.data.repository.PlanRepository
import com.scheduleplan.data.sync.SyncState
import com.scheduleplan.data.sync.SyncStatus
import com.scheduleplan.domain.model.Plan
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class PlanSyncUiState(
    val syncState: SyncState = SyncState(),
    val pendingCreates: List<Plan> = emptyList(),
    val syncing: Boolean = false,
    val message: String? = null
)

@HiltViewModel
class PlanSyncViewModel @Inject constructor(
    private val repository: PlanRepository
) : ViewModel() {
    private val _uiState = MutableStateFlow(PlanSyncUiState())
    val uiState: StateFlow<PlanSyncUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            _uiState.update { it.copy(syncState = repository.getSyncState()) }
        }
        viewModelScope.launch {
            repository.observePendingPlanCreates().collect { plans ->
                _uiState.update { it.copy(pendingCreates = plans) }
            }
        }
    }

    fun syncNow() {
        if (_uiState.value.syncing) return
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    syncing = true,
                    message = null,
                    syncState = it.syncState.copy(status = SyncStatus.SYNCING)
                )
            }
            val result = repository.syncFromServer()
            _uiState.update {
                it.copy(
                    syncing = false,
                    syncState = repository.getSyncState(),
                    message = when {
                        !BuildConfig.BACKEND_ENABLED -> "体验版仅使用本机数据，无需同步"
                        result.success -> "同步完成"
                        else -> "无法连接服务器，待补推计划已保留"
                    }
                )
            }
        }
    }
}
