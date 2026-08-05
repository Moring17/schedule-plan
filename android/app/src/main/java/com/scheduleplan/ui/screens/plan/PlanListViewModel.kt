package com.scheduleplan.ui.screens.plan

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.repository.PlanRepository
import com.scheduleplan.data.sync.SyncState
import com.scheduleplan.data.sync.SyncStatus
import com.scheduleplan.domain.model.Plan
import com.scheduleplan.domain.model.PlanStatus
import com.scheduleplan.domain.model.Priority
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
import java.time.YearMonth
import java.time.ZoneId
import javax.inject.Inject

/** Plan 页视图模式：日期（日历 + 选中日时间轴）/ 列表。 */
enum class PlanViewMode(val label: String) {
    DATE("日期"),
    LIST("列表")
}

data class PlanListUiState(
    val plans: List<Plan> = emptyList(),
    val viewMode: PlanViewMode = PlanViewMode.LIST,
    val selectedDate: LocalDate = LocalDate.now(),
    val dayPlans: List<Plan> = emptyList(),
    val selectedMonth: YearMonth = YearMonth.now(),
    val monthPlans: List<Plan> = emptyList(),
    val searchQuery: String = "",
    val filterPriority: Priority? = null,
    val filterStatus: PlanStatus? = null,
    val filterTagId: Long? = null,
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

        // 月视图监听：跟随选中月份变化，用于日历网格的月度标记
        viewModelScope.launch {
            _uiState.map { it.selectedMonth }
                .distinctUntilChanged()
                .flatMapLatest { month ->
                    planRepository.getPlansByMonth(
                        startOfMonth = month.atDay(1).atStartOfDay()
                            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli(),
                        endOfMonth = month.plusMonths(1).atDay(1).atStartOfDay()
                            .atZone(ZoneId.systemDefault()).toInstant().toEpochMilli()
                    )
                }
                .catch { e ->
                    _uiState.value = _uiState.value.copy(error = e.message)
                }
                .collect { plans ->
                    _uiState.value = _uiState.value.copy(monthPlans = plans)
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

    /** 日历点击日期：同时选中日期并切换到对应月份。 */
    fun selectDateWithMonth(date: LocalDate) {
        _uiState.value = _uiState.value.copy(
            selectedDate = date,
            selectedMonth = YearMonth.from(date)
        )
    }

    fun selectMonth(month: YearMonth) {
        _uiState.value = _uiState.value.copy(selectedMonth = month)
    }

    fun previousMonth() = selectMonth(_uiState.value.selectedMonth.minusMonths(1))

    fun nextMonth() = selectMonth(_uiState.value.selectedMonth.plusMonths(1))

    fun currentMonth() = selectMonth(YearMonth.now())

    fun updateSearchQuery(query: String) {
        _uiState.value = _uiState.value.copy(searchQuery = query)
    }

    /** 优先级筛选：点击同一项取消。 */
    fun toggleFilterPriority(priority: Priority?) {
        _uiState.value = _uiState.value.copy(
            filterPriority = if (_uiState.value.filterPriority == priority) null else priority
        )
    }

    /** 状态筛选：点击同一项取消。 */
    fun toggleFilterStatus(status: PlanStatus?) {
        _uiState.value = _uiState.value.copy(
            filterStatus = if (_uiState.value.filterStatus == status) null else status
        )
    }

    /** 标签筛选：点击同一项取消。 */
    fun toggleFilterTag(tagId: Long?) {
        _uiState.value = _uiState.value.copy(
            filterTagId = if (_uiState.value.filterTagId == tagId) null else tagId
        )
    }

    fun clearFilters() {
        _uiState.value = _uiState.value.copy(
            searchQuery = "",
            filterPriority = null,
            filterStatus = null,
            filterTagId = null
        )
    }

    fun deletePlan(id: Long) {
        viewModelScope.launch {
            planRepository.deletePlan(id)
        }
    }

    /** 完成/取消完成：按持久化状态取反。 */
    fun toggleComplete(plan: Plan) {
        viewModelScope.launch {
            planRepository.setCompleted(plan.id, plan.status != PlanStatus.COMPLETED)
        }
    }
}
