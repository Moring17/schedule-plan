package com.scheduleplan.ui.screens.focus

import androidx.lifecycle.SavedStateHandle
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.repository.PlanRepository
import com.scheduleplan.data.repository.TagRepository
import com.scheduleplan.domain.focus.FocusConfigPolicy
import com.scheduleplan.domain.focus.FocusConfigResult
import com.scheduleplan.domain.focus.FocusCommand
import com.scheduleplan.domain.focus.FocusCommandResult
import com.scheduleplan.domain.focus.FocusDurationOption
import com.scheduleplan.domain.focus.FocusSessionController
import com.scheduleplan.domain.focus.FocusSessionSnapshot
import com.scheduleplan.domain.focus.FocusStartRequest
import com.scheduleplan.domain.model.Plan
import com.scheduleplan.domain.model.Tag
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class FocusConfigUiState(
    val isLoading: Boolean = true,
    val plans: List<Plan> = emptyList(),
    val tags: List<Tag> = emptyList(),
    val selectedPlanId: Long? = null,
    val selectedMainTagId: Long? = null,
    val suggestedTagId: Long? = null,
    val durationOption: FocusDurationOption = FocusDurationOption.MINUTES_25,
    val customMinutes: String = "",
    val activeSession: FocusSessionSnapshot? = null,
    val preparedRequest: FocusStartRequest? = null,
    val message: String? = null,
    val showTagEditor: Boolean = false,
    val newTagDraft: String = "",
    val pendingNewTagName: String? = null,
    val isCreatingTag: Boolean = false,
    val userSelectedTag: Boolean = false,
    val isStarting: Boolean = false,
    val startedSessionId: Long? = null,
    val advice: com.scheduleplan.data.focus.FocusAdviceView? = null
) {
    val selectedPlan: Plan? get() = plans.firstOrNull { it.id == selectedPlanId }
    val selectedMainTag: Tag? get() = tags.firstOrNull { it.id == selectedMainTagId }
}

@HiltViewModel
class FocusConfigViewModel @Inject constructor(
    savedStateHandle: SavedStateHandle,
    private val planRepository: PlanRepository,
    private val tagRepository: TagRepository,
    private val focusSessionController: FocusSessionController,
    private val adviceStore: com.scheduleplan.data.focus.RoomFocusAdviceStore,
    private val database: com.scheduleplan.data.local.AppDatabase
) : ViewModel() {
    private val routePlanId = savedStateHandle.get<Long>(ROUTE_PLAN_ID)?.takeIf { it > 0L }
    private var routePlanValidationReported = false
    private val savedState = savedStateHandle
    private val initialDurationOption = savedStateHandle.get<String>(KEY_DURATION_OPTION)
        ?.let { stored -> FocusDurationOption.entries.firstOrNull { it.name == stored } }
        ?: FocusDurationOption.MINUTES_25
    private val restoredRequest = savedStateHandle.get<Long>(KEY_PENDING_PLAN_ID)?.let { planId ->
        val tagId = savedStateHandle.get<Long>(KEY_PENDING_TAG_ID)
        val durationSec = savedStateHandle.get<Long>(KEY_PENDING_DURATION_SEC)
        if (tagId != null && durationSec != null) {
            FocusStartRequest(planId, tagId, durationSec, savedStateHandle.get<Long>(KEY_PENDING_ADVICE_ID))
        } else {
            null
        }
    }

    private val _uiState = MutableStateFlow(
        FocusConfigUiState(
            selectedPlanId = savedStateHandle.get<Long>(KEY_SELECTED_PLAN_ID) ?: routePlanId,
            selectedMainTagId = savedStateHandle.get<Long>(KEY_SELECTED_TAG_ID),
            durationOption = initialDurationOption,
            customMinutes = savedStateHandle.get<String>(KEY_CUSTOM_MINUTES).orEmpty(),
            userSelectedTag = savedStateHandle.get<Boolean>(KEY_USER_SELECTED_TAG) ?: false,
            preparedRequest = restoredRequest,
            isStarting = restoredRequest != null,
            startedSessionId = savedStateHandle.get<Long>(KEY_STARTED_SESSION_ID)
        )
    )
    val uiState: StateFlow<FocusConfigUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val adviceId = savedState.get<Long>("adviceId")?.takeIf { it > 0 }
            if (adviceId != null && savedState.get<Boolean>(KEY_ADVICE_REMOVED) != true) {
                try {
                    val choice = adviceStore.localAdvice(adviceId)
                    val localTag = choice?.let { database.tagDao().getTagByServerId(it.candidate.evidenceRef.primaryTagId) }
                    if (choice != null && choice.state in setOf("ACCEPTED", "APPLIED") && localTag != null) {
                        _uiState.update { it.copy(advice = choice,
                            selectedMainTagId = it.selectedMainTagId ?: localTag.id, userSelectedTag = true,
                            durationOption = if (savedState.get<String>(KEY_DURATION_OPTION) == null && choice.candidate.parameter != null)
                                FocusDurationOption.entries.first { option -> option.presetMinutes == choice.candidate.parameter } else it.durationOption) }
                    } else _uiState.update { it.copy(message = "建议或服务端标签映射不可用，未关联建议。") }
                } catch (cancelled: CancellationException) { throw cancelled }
                catch (_: Exception) { _uiState.update { it.copy(message = "建议暂不可读，未关联建议。") } }
            }
            combine(
                planRepository.getAllPlans(),
                tagRepository.getAllTags(),
                focusSessionController.observeActiveSession()
            ) { plans, tags, activeSession -> Triple(plans, tags, activeSession) }
                .collect { (allPlans, tags, activeSession) ->
                    val invalidRoutePlan = !routePlanValidationReported &&
                        routePlanId != null &&
                        FocusConfigPolicy.eligiblePlans(allPlans).none { it.id == routePlanId }
                    if (invalidRoutePlan) routePlanValidationReported = true
                    _uiState.update { previous ->
                        val eligiblePlans = FocusConfigPolicy.eligiblePlans(allPlans)
                        val selectedPlanId = previous.selectedPlanId
                            ?.takeIf { id -> eligiblePlans.any { it.id == id } }
                        val selectedPlan = eligiblePlans.firstOrNull { it.id == selectedPlanId }
                        val suggestedTag = FocusConfigPolicy.recommendTag(selectedPlan, tags)
                        val explicitTagId = previous.selectedMainTagId
                            ?.takeIf { id -> tags.any { it.id == id } }
                        val keepExplicitTag = previous.userSelectedTag && explicitTagId != null
                        previous.copy(
                            isLoading = false,
                            plans = eligiblePlans,
                            tags = tags,
                            selectedPlanId = selectedPlanId,
                            selectedMainTagId = if (keepExplicitTag) explicitTagId else suggestedTag?.id,
                            suggestedTagId = suggestedTag?.id,
                            activeSession = activeSession,
                            userSelectedTag = keepExplicitTag,
                            message = if (invalidRoutePlan) {
                                "原计划已完成、已取消或不存在，请重新选择"
                            } else {
                                previous.message
                            },
                            preparedRequest = previous.preparedRequest?.takeIf {
                                activeSession == null && it.planId == selectedPlanId &&
                                    it.mainTagId == (if (keepExplicitTag) explicitTagId else suggestedTag?.id)
                            }
                        )
                    }
                    persistSelections()
                }
        }
    }

    fun selectPlan(planId: Long) {
        _uiState.update { previous ->
            val plan = previous.plans.firstOrNull { it.id == planId }
            val suggestedTag = FocusConfigPolicy.recommendTag(plan, previous.tags)
            previous.copy(
                selectedPlanId = plan?.id,
                selectedMainTagId = if (previous.advice != null) previous.selectedMainTagId else suggestedTag?.id,
                suggestedTagId = suggestedTag?.id,
                userSelectedTag = previous.advice != null,
                preparedRequest = null,
                message = null
            )
        }
        persistSelections()
    }

    fun selectPresetDuration(option: FocusDurationOption) {
        if (option == FocusDurationOption.CUSTOM) return
        _uiState.update {
            it.copy(durationOption = option, preparedRequest = null, message = null)
        }
        persistSelections()
    }

    fun selectCustomDuration() {
        _uiState.update {
            it.copy(durationOption = FocusDurationOption.CUSTOM, preparedRequest = null, message = null)
        }
        persistSelections()
    }

    fun updateCustomDuration(value: String) {
        if (value.any { !it.isDigit() } || value.length > 3) return
        _uiState.update {
            it.copy(
                durationOption = FocusDurationOption.CUSTOM,
                customMinutes = value,
                preparedRequest = null,
                message = null
            )
        }
        persistSelections()
    }

    fun selectMainTag(tagId: Long) {
        _uiState.update { previous ->
            previous.copy(
                selectedMainTagId = tagId.takeIf { id -> previous.tags.any { it.id == id } },
                userSelectedTag = true,
                preparedRequest = null,
                message = null
            )
        }
        persistSelections()
    }

    fun openTagEditor() {
        _uiState.update { it.copy(showTagEditor = true, message = null) }
    }

    fun updateNewTagDraft(value: String) {
        _uiState.update { it.copy(newTagDraft = value.take(30), message = null) }
    }

    fun dismissTagEditor() {
        _uiState.update { it.copy(showTagEditor = false, newTagDraft = "") }
    }

    fun requestCreateTag() {
        val state = _uiState.value
        val name = state.newTagDraft.trim()
        if (name.isEmpty()) {
            _uiState.update { it.copy(message = "标签名称不能为空") }
            return
        }
        val duplicate = FocusConfigPolicy.findDuplicateTag(name, state.tags)
        if (duplicate != null) {
            _uiState.update {
                it.copy(
                    selectedMainTagId = duplicate.id,
                    userSelectedTag = true,
                    preparedRequest = null,
                    showTagEditor = false,
                    newTagDraft = "",
                    message = "已选择现有标签「${duplicate.name}」"
                )
            }
            persistSelections()
            return
        }
        _uiState.update {
            it.copy(showTagEditor = false, pendingNewTagName = name, message = null)
        }
    }

    fun cancelCreateTag() {
        _uiState.update {
            it.copy(
                showTagEditor = true,
                pendingNewTagName = null,
                isCreatingTag = false
            )
        }
    }

    fun confirmCreateTag() {
        val name = _uiState.value.pendingNewTagName ?: return
        if (_uiState.value.isCreatingTag) return
        viewModelScope.launch {
            _uiState.update { it.copy(isCreatingTag = true) }
            try {
                val id = tagRepository.createTag(Tag(name = name))
                _uiState.update { previous ->
                    val createdTag = Tag(id = id, name = name)
                    previous.copy(
                        tags = if (previous.tags.any { it.id == id }) {
                            previous.tags
                        } else {
                            previous.tags + createdTag
                        },
                        selectedMainTagId = id,
                        userSelectedTag = true,
                        preparedRequest = null,
                        showTagEditor = false,
                        newTagDraft = "",
                        pendingNewTagName = null,
                        isCreatingTag = false,
                        message = "已创建并选择标签「$name」"
                    )
                }
                persistSelections()
            } catch (e: CancellationException) {
                throw e
            } catch (e: Exception) {
                _uiState.update {
                    it.copy(isCreatingTag = false, message = e.message ?: "创建标签失败")
                }
            }
        }
    }

    fun startFocus() {
        val state = _uiState.value
        if (state.isStarting) return
        when (val result = FocusConfigPolicy.prepareStart(
            selectedPlanId = state.selectedPlanId,
            selectedTagId = state.selectedMainTagId,
            durationOption = state.durationOption,
            customMinutes = state.customMinutes,
            plans = state.plans,
            tags = state.tags,
            hasActiveSession = state.activeSession != null
        )) {
            is FocusConfigResult.Ready -> prepareStart(result.request)
            FocusConfigResult.ActiveSessionExists -> showMessage("已有进行中的专注，暂不能再次开始")
            FocusConfigResult.PlanRequired -> showMessage("请先选择计划")
            FocusConfigResult.PlanNotEligible -> showMessage("该计划已完成、已取消或不存在")
            FocusConfigResult.TagRequired -> showMessage("请选择一个主标签")
            FocusConfigResult.TagNotFound -> showMessage("所选标签不存在，请重新选择")
            FocusConfigResult.InvalidDuration -> showMessage("自定义时长需为 1–480 分钟")
        }
    }

    fun consumeStartedSession() {
        savedState[KEY_STARTED_SESSION_ID] = null
        _uiState.update { it.copy(startedSessionId = null) }
    }

    fun removeAdvice() {
        if (_uiState.value.isStarting) return
        savedState[KEY_ADVICE_REMOVED] = true
        _uiState.update { it.copy(advice = null, preparedRequest = null) }
        clearPreparedRequest()
    }

    fun consumeMessage() {
        _uiState.update { it.copy(message = null) }
    }

    fun onProtectionReady() {
        val request = _uiState.value.preparedRequest ?: return
        clearPreparedRequest()
        _uiState.update { it.copy(preparedRequest = null) }
        executeStart(request)
    }

    fun onProtectionFailed(message: String) {
        if (_uiState.value.preparedRequest == null) return
        clearPreparedRequest()
        showMessage(message)
    }

    private fun showMessage(message: String) {
        clearPreparedRequest()
        _uiState.update { it.copy(isStarting = false, preparedRequest = null, message = message) }
    }

    private fun prepareStart(request: FocusStartRequest) {
        val choice = _uiState.value.advice
        if (choice?.candidate?.kind == "TRY_TARGET_DURATION" &&
            request.targetDurationSec != choice.candidate.parameter!! * 60L) {
            showMessage("目标时长与建议不同，请先移除建议关联或恢复建议时长")
            return
        }
        savedState[KEY_PENDING_PLAN_ID] = request.planId
        savedState[KEY_PENDING_TAG_ID] = request.mainTagId
        savedState[KEY_PENDING_DURATION_SEC] = request.targetDurationSec
        savedState[KEY_PENDING_ADVICE_ID] = choice?.id
        _uiState.update {
            it.copy(isStarting = true, preparedRequest = request.copy(adviceId = choice?.id), message = null)
        }
    }

    private fun executeStart(request: FocusStartRequest) {
        viewModelScope.launch {
            when (val result = focusSessionController.execute(
                FocusCommand.Start(
                    planId = request.planId,
                    mainTagId = request.mainTagId,
                    targetDurationSec = request.targetDurationSec,
                    adviceId = request.adviceId
                )
            )) {
                is FocusCommandResult.Success -> {
                    val sessionId = result.snapshot.session.id
                    savedState[KEY_STARTED_SESSION_ID] = sessionId
                    _uiState.update {
                        it.copy(
                            isStarting = false,
                            preparedRequest = null,
                            startedSessionId = sessionId
                        )
                    }
                }
                FocusCommandResult.ActiveSessionExists ->
                    showMessage("已有进行中的专注，请恢复当前会话")
                FocusCommandResult.PlanNotFound,
                FocusCommandResult.PlanNotEligible ->
                    showMessage("计划已完成、已取消或不存在，请重新选择")
                FocusCommandResult.TagNotFound ->
                    showMessage("所选标签不存在，请重新选择")
                FocusCommandResult.InvalidDuration ->
                    showMessage("专注时长无效，请重新设置")
                is FocusCommandResult.PersistenceFailure ->
                    showMessage(result.message ?: "创建专注会话失败")
                FocusCommandResult.NoActiveSession,
                FocusCommandResult.InvalidTransition,
                FocusCommandResult.InvalidEventType,
                FocusCommandResult.InvalidTimestamp,
                is FocusCommandResult.NoChange ->
                    showMessage("当前状态无法开始专注")
            }
        }
    }

    private fun clearPreparedRequest() {
        savedState[KEY_PENDING_PLAN_ID] = null
        savedState[KEY_PENDING_TAG_ID] = null
        savedState[KEY_PENDING_DURATION_SEC] = null
        savedState[KEY_PENDING_ADVICE_ID] = null
    }

    private fun persistSelections() {
        val state = _uiState.value
        savedState[KEY_SELECTED_PLAN_ID] = state.selectedPlanId
        savedState[KEY_SELECTED_TAG_ID] = state.selectedMainTagId
        savedState[KEY_DURATION_OPTION] = state.durationOption.name
        savedState[KEY_CUSTOM_MINUTES] = state.customMinutes
        savedState[KEY_USER_SELECTED_TAG] = state.userSelectedTag
    }

    private companion object {
        const val ROUTE_PLAN_ID = "planId"
        const val KEY_SELECTED_PLAN_ID = "focus_selected_plan_id"
        const val KEY_SELECTED_TAG_ID = "focus_selected_tag_id"
        const val KEY_DURATION_OPTION = "focus_duration_option"
        const val KEY_CUSTOM_MINUTES = "focus_custom_minutes"
        const val KEY_USER_SELECTED_TAG = "focus_user_selected_tag"
        const val KEY_STARTED_SESSION_ID = "focus_started_session_id"
        const val KEY_PENDING_PLAN_ID = "focus_pending_plan_id"
        const val KEY_PENDING_TAG_ID = "focus_pending_tag_id"
        const val KEY_PENDING_DURATION_SEC = "focus_pending_duration_sec"
        const val KEY_PENDING_ADVICE_ID = "focus_pending_advice_id"
        const val KEY_ADVICE_REMOVED = "focus_advice_removed"
    }
}
