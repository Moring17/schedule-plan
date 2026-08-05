package com.scheduleplan.ui.screens.plan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.repository.PlanRepository
import com.scheduleplan.data.sync.SyncState
import com.scheduleplan.data.sync.SyncStatus
import com.scheduleplan.domain.model.Plan
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.catch
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject

/** Plan 页视图模式：日 / 月 / 列表。 */
enum class PlanViewMode(val label: String) {
    DAY("日"),
    MONTH("月"),
    LIST("列表")
}

data class PlanListUiState(
    val plans: List<Plan> = emptyList(),
    val viewMode: PlanViewMode = PlanViewMode.LIST,
    val selectedDate: LocalDate = LocalDate.now(),
    val dayPlans: List<Plan> = emptyList(),
    val isLoading: Boolean = true,
    val error: String? = null,
    val syncState: SyncState = SyncState()
)

@OptIn(ExperimentalCoroutinesApi::class)
@HiltViewModel
class PlanListViewModel @Inject constructor(
    private val planRepository: PlanRepository
) : ViewModel() {

    private val _uiState = MutableStateFlow(PlanListUiState())
    val uiState: StateFlow<PlanListUiState> = _uiState.asStateFlow()

    init {
        // 全量计划监听（列表视图）
        viewModelScope.launch {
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

        // 日视图监听：跟随选中日期变化，切换日期时自动重新查询
        viewModelScope.launch {
            _uiState.map { it.selectedDate }
                .distinctUntilChanged()
                .flatMapLatest { date ->
                    planRepository.getPlansByDay(
                        startOfDay = date.atStartOfDay()
                            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                        endOfDay = date.plusDays(1).atStartOfDay()
                            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    )
                }
                .catch { e ->
                    _uiState.value = _uiState.value.copy(error = e.message)
                }
                .collect { plans ->
                    _uiState.value = _uiState.value.copy(dayPlans = plans)
                }
        }

        loadPlans()
    }

    /** 同步 + 刷新同步状态；列表与日视图数据由上方 Flow 自动更新。 */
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
        }
    }

    fun selectViewMode(mode: PlanViewMode) {
        _uiState.value = _uiState.value.copy(viewMode = mode)
    }

    fun selectDate(date: LocalDate) {
        _uiState.value = _uiState.value.copy(selectedDate = date)
    }

    fun previousDay() = selectDate(_uiState.value.selectedDate.minusDays(1))

    fun nextDay() = selectDate(_uiState.value.selectedDate.plusDays(1))

    fun today() = selectDate(LocalDate.now())

    fun deletePlan(id: Long) {
        viewModelScope.launch {
            planRepository.deletePlan(id)
        }
    }
}
