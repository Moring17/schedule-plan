package com.scheduleplan.ui.screens.focus

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.BuildConfig
import com.scheduleplan.data.focus.*
import com.scheduleplan.data.local.AppDatabase
import com.scheduleplan.data.local.entity.FocusAdviceApplicationEntity
import com.scheduleplan.data.local.entity.TagEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.launch

data class FocusReportUiState(
    val tags: List<TagEntity> = emptyList(), val selectedTagIds: Set<Long> = emptySet(),
    val firstDate: String = LocalDate.now(ZoneId.of("Asia/Shanghai")).minusDays(28).toString(),
    val lastDate: String = LocalDate.now(ZoneId.of("Asia/Shanghai")).minusDays(1).toString(),
    val busy: Boolean = false, val enabled: Boolean = BuildConfig.BACKEND_ENABLED && BuildConfig.FOCUS_LONGITUDINAL_ENABLED,
    val report: FocusTagReport? = null, val message: String? = null,
    val advice: List<FocusAdviceView> = emptyList(), val applications: List<FocusAdviceApplicationEntity> = emptyList()
)

@HiltViewModel
class FocusReportViewModel @Inject constructor(db: AppDatabase, private val client: FocusReportClient,
    private val advice: FocusAdviceRepository) : ViewModel() {
    private val state = MutableStateFlow(FocusReportUiState())
    val uiState = state.asStateFlow()
    init {
        viewModelScope.launch { db.tagDao().getAllTags().collect { tags ->
            state.update { old ->
                val valid = old.selectedTagIds.intersect(tags.mapNotNull { it.serverId?.takeIf { id -> id > 0 } }.toSet())
                old.copy(tags = tags, selectedTagIds = valid, report = old.report.takeIf { valid == old.selectedTagIds })
            }
        } }
        viewModelScope.launch { advice.observeAdvice().catch { state.update { it.copy(message = "本地建议记录暂不可读。") } }
            .collect { records -> state.update { it.copy(advice = records) } } }
        viewModelScope.launch { advice.observeApplications().collect { links -> state.update { it.copy(applications = links) } } }
    }
    fun toggleTag(serverId: Long) {
        if (state.value.busy || state.value.tags.none { it.serverId == serverId && serverId > 0 }) return
        state.update { old ->
            val ids = if (serverId in old.selectedTagIds) old.selectedTagIds - serverId else old.selectedTagIds + serverId
            if (ids.size > 5) old.copy(message = "最多选择 5 个服务端标签")
            else old.copy(selectedTagIds = ids, report = null, message = null)
        }
    }
    fun dates(first: String, last: String) {
        if (!state.value.busy) state.update { it.copy(firstDate = first, lastDate = last, report = null, message = null) }
    }
    fun load() = action {
        if (!state.value.enabled) throw FocusReportFailure("FEATURE_DISABLED", 503)
        val selected = state.value
        val scope = try { FocusReportScope.localDays(selected.selectedTagIds.toList(), LocalDate.parse(selected.firstDate), LocalDate.parse(selected.lastDate)) }
            catch (_: Exception) { throw FocusReportFailure("INVALID_SCOPE") }
        val report = client.report(scope)
        state.update { it.copy(report = report) }
    }
    fun decide(candidate: FocusCandidate, decision: String) = action {
        val report = state.value.report ?: return@action
        val saved = advice.decide(report, candidate, decision)
        state.update { it.copy(message = if (saved.state == "ACCEPTED") "已采纳，尚未应用。可手动选择用于下一次专注。" else "建议状态已保存：${adviceStateLabel(saved.state)}") }
    }
    fun refreshAdvice(id: Long) = action { advice.refresh(id) }
    private fun action(block: suspend () -> Unit) {
        if (state.value.busy) return
        state.update { it.copy(busy = true, message = null) }
        viewModelScope.launch {
            try { block() }
            catch (cancelled: CancellationException) { throw cancelled }
            catch (error: Exception) { state.update { it.copy(message = (error as? FocusReportFailure)?.userMessage() ?: "请求未完成，请重试；同一动作保留原请求身份。") } }
            finally { state.update { it.copy(busy = false) } }
        }
    }
}

fun adviceStateLabel(value: String) = when (value) {
    "PROPOSED" -> "待选择"; "ACCEPTED" -> "已采纳，尚未应用"; "IGNORED" -> "已忽略"; "APPLIED" -> "已记录实际应用（不证明效果）"; else -> value
}
