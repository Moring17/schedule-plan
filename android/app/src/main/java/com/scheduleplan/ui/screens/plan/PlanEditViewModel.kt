package com.scheduleplan.ui.screens.plan

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.repository.PlanRepository
import com.scheduleplan.data.repository.TagRepository
import com.scheduleplan.domain.model.Plan
import com.scheduleplan.domain.model.PlanStatus
import com.scheduleplan.domain.model.Priority
import com.scheduleplan.domain.model.Tag
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import javax.inject.Inject

data class PlanEditUiState(
    val title: String = "",
    val description: String = "",
    val startDate: LocalDate = LocalDate.now(),
    val startTime: LocalTime? = null,
    val endDate: LocalDate = LocalDate.now(),
    val endTime: LocalTime? = null,
    val priority: Priority = Priority.MEDIUM,
    val selectedTagIds: Set<Long> = emptySet(),
    val availableTags: List<Tag> = emptyList(),
    val isEditMode: Boolean = false,
    val isLoading: Boolean = false,
    val isSaving: Boolean = false,
    val saveSuccess: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class PlanEditViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val planRepository: PlanRepository,
    private val tagRepository: TagRepository
) : ViewModel() {

    private val planId: Long = savedStateHandle.get<Long>("planId") ?: 0L

    private val _uiState = MutableStateFlow(PlanEditUiState())
    val uiState: StateFlow<PlanEditUiState> = _uiState.asStateFlow()

    /** 编辑模式下的原始完成状态，保存时保持（完成状态由列表页按钮控制）。 */
    private var originalCompleted: Boolean = false

    init {
        loadTags()
        if (planId > 0L) {
            loadExistingPlan()
        }
    }

    private fun loadTags() {
        viewModelScope.launch {
            tagRepository.getAllTags().collect { tags ->
                _uiState.value = _uiState.value.copy(availableTags = tags)
            }
        }
    }

    private fun loadExistingPlan() {
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isLoading = true, isEditMode = true)
            val plan = planRepository.getPlanById(planId)
            if (plan != null) {
                originalCompleted = plan.status == PlanStatus.COMPLETED
                _uiState.value = _uiState.value.copy(
                    title = plan.title,
                    description = plan.description,
                    startDate = plan.startTime?.toLocalDate() ?: LocalDate.now(),
                    startTime = plan.startTime?.toLocalTime(),
                    endDate = plan.endTime?.toLocalDate() ?: LocalDate.now(),
                    endTime = plan.endTime?.toLocalTime(),
                    priority = plan.priority,
                    selectedTagIds = plan.tags.map { it.id }.toSet(),
                    isLoading = false
                )
            } else {
                _uiState.value = _uiState.value.copy(isLoading = false, error = "计划不存在")
            }
        }
    }

    fun updateTitle(title: String) {
        _uiState.value = _uiState.value.copy(title = title)
    }

    fun updateDescription(description: String) {
        _uiState.value = _uiState.value.copy(description = description)
    }

    /** 滚轮选择开始时间（年月日时分）。 */
    fun updateStartDateTime(dateTime: LocalDateTime) {
        _uiState.value = _uiState.value.copy(
            startDate = dateTime.toLocalDate(),
            startTime = dateTime.toLocalTime()
        )
    }

    /** 滚轮选择结束时间（年月日时分）。 */
    fun updateEndDateTime(dateTime: LocalDateTime) {
        _uiState.value = _uiState.value.copy(
            endDate = dateTime.toLocalDate(),
            endTime = dateTime.toLocalTime()
        )
    }

    fun updatePriority(priority: Priority) {
        _uiState.value = _uiState.value.copy(priority = priority)
    }

    fun toggleTag(tagId: Long) {
        val current = _uiState.value.selectedTagIds
        val updated = if (tagId in current) current - tagId else current + tagId
        _uiState.value = _uiState.value.copy(selectedTagIds = updated)
    }

    fun save() {
        val state = _uiState.value
        if (state.title.isBlank()) {
            _uiState.value = state.copy(error = "标题不能为空")
            return
        }
        val endTime = state.endTime
        if (endTime == null) {
            _uiState.value = state.copy(error = "请设置结束时间")
            return
        }

        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(isSaving = true, error = null)
            try {
                val plan = Plan(
                    id = if (state.isEditMode) planId else 0L,
                    title = state.title,
                    description = state.description,
                    startTime = if (state.startTime != null) {
                        LocalDateTime.of(state.startDate, state.startTime)
                    } else {
                        state.startDate.atStartOfDay()
                    },
                    endTime = LocalDateTime.of(state.endDate, endTime),
                    priority = state.priority,
                    status = if (originalCompleted) PlanStatus.COMPLETED else PlanStatus.PENDING,
                    tags = state.availableTags.filter { it.id in state.selectedTagIds }
                )

                if (state.isEditMode) {
                    planRepository.updatePlan(plan)
                } else {
                    planRepository.createPlan(plan)
                }
                _uiState.value = _uiState.value.copy(isSaving = false, saveSuccess = true)
            } catch (e: Exception) {
                _uiState.value = _uiState.value.copy(isSaving = false, error = e.message ?: "保存失败")
            }
        }
    }
}
