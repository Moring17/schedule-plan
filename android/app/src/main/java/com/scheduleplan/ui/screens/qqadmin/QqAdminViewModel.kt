package com.scheduleplan.ui.screens.qqadmin

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.google.gson.JsonObject
import com.scheduleplan.data.remote.dto.*
import com.scheduleplan.data.repository.QqAdminGateway
import com.scheduleplan.data.repository.QqAdminFailure
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.Job
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class QqAdminUiState(
    val loading: Boolean = true,
    val fresh: Boolean = false,
    val writing: Boolean = false,
    val available: Boolean? = null,
    val overview: JsonObject? = null,
    val targets: List<QqTarget> = emptyList(),
    val selectedKey: String? = null,
    val forms: Map<QqSection, QqForm> = emptyMap(),
    val ready: Set<QqSection> = emptySet(),
    val blocked: Set<QqSection> = emptySet(),
    val reading: Set<QqSection> = emptySet(),
    val details: Map<QqSection, JsonObject> = emptyMap(),
    val participation: JsonObject? = null,
    val participationLoading: Boolean = false,
    val runtime: QqRuntimeSnapshot? = null,
    val runtimeLoading: Boolean = false,
    val runtimeFailure: String? = null,
    val message: String? = null
) {
    val dirty get() = forms.values.any { it.dirty }
}

@HiltViewModel
class QqAdminViewModel @Inject constructor(private val gateway: QqAdminGateway) : ViewModel() {
    private val state = MutableStateFlow(QqAdminUiState())
    val uiState = state.asStateFlow()
    private var generation = 0L
    private var loadingJob: Job? = null
    private val detailJobs = mutableMapOf<QqSection, Job>()
    private var participationJob: Job? = null
    private var runtimeJob: Job? = null

    private fun cancelDetails() {
        detailJobs.values.forEach { it.cancel() }; detailJobs.clear()
        participationJob?.cancel()
        runtimeJob?.cancel()
    }

    init { refresh() }

    fun markStale() {
        if (!state.value.writing) {
            ++generation; loadingJob?.cancel(); cancelDetails()
        }
        state.update { it.copy(fresh = false, reading = emptySet(), participationLoading = false, loading = false,
            runtime = null, runtimeLoading = false, runtimeFailure = null) }
    }

    fun refresh() {
        if (state.value.writing) return
        val current = ++generation
        loadingJob?.cancel()
        cancelDetails()
        state.update { it.copy(loading = true, fresh = false, reading = emptySet(), ready = emptySet(),
            details = emptyMap(), participation = null, participationLoading = false, message = null,
            runtime = null, runtimeLoading = false, runtimeFailure = null) }
        loadingJob = viewModelScope.launch {
            try {
                val capabilities = gateway.capabilities()
                check(capabilities.requiredLong("schemaVersion") == 1L)
                if (!capabilities.requiredBoolean("available")) {
                    if (current == generation) state.update { it.copy(loading = false, available = false, message = "服务器尚未启用或配置 QQ 管理。") }
                    return@launch
                }
                val value = gateway.overview()
                val targets = QqForms.targets(value)
                // Never attach an existing scoped draft to a different target after refresh.
                val selected = state.value.selectedKey ?: targets?.firstOrNull { it.group }?.key ?: targets?.firstOrNull()?.key
                val forms = QqForms.overview(value, selected)
                if (current == generation) { state.update { it.copy(loading = false, available = true, fresh = true,
                    overview = value, targets = targets.orEmpty(), selectedKey = selected,
                    forms = merge(it.forms, forms), ready = forms.keys) }; loadRuntime() }
            } catch (error: CancellationException) { throw error
            } catch (error: Exception) {
                if (current == generation) state.update { it.copy(loading = false, fresh = false, message =
                    if ((error as? QqAdminFailure)?.code == "AUTH_REQUIRED") "App 后端认证失败，请到模型设置检查已有后端密钥。"
                    else "暂时无法读取 QQ 配置，请检查后端连接后刷新。") }
            }
        }
    }

    /** UI asks before discarding scoped drafts. Global drafts survive a scope change. */
    fun select(key: String, discardScopedDrafts: Boolean = false) {
        val old = state.value
        val scoped = setOf(QqSection.TARGET, QqSection.AUTO, QqSection.CONTEXT)
        if (old.writing || !old.fresh || key == old.selectedKey || old.targets.none { it.key == key }) return
        if (old.blocked.any { it in scoped }) {
            state.update { it.copy(message = "请先刷新并核对此会话未完成的保存。") }; return
        }
        if (!discardScopedDrafts && scoped.any { old.forms[it]?.dirty == true }) return
        ++generation; cancelDetails()
        val forms = QqForms.overview(requireNotNull(old.overview), key)
        state.update { it.copy(selectedKey = key, forms = merge(it.forms - scoped, forms), ready = forms.keys,
            reading = emptySet(), details = emptyMap(), participation = null, participationLoading = false, message = null,
            runtime = null, runtimeLoading = false, runtimeFailure = null) }
        loadRuntime()
    }

    private fun loadRuntime() {
        val old = state.value
        val scope = old.selectedKey ?: return
        if (!old.fresh || old.writing || old.targets.none { it.key == scope }) return
        val current = generation
        runtimeJob?.cancel()
        state.update { it.copy(runtime = null, runtimeLoading = true, runtimeFailure = null) }
        runtimeJob = viewModelScope.launch {
            try {
                val value = QqRuntimeSnapshot.parse(gateway.runtime(scope), scope)
                if (current == generation && state.value.selectedKey == scope) state.update {
                    it.copy(runtime = value, runtimeLoading = false, runtimeFailure = null)
                }
            } catch (error: CancellationException) { throw error
            } catch (error: Exception) {
                if (current == generation && state.value.selectedKey == scope) state.update {
                    it.copy(runtime = null, runtimeLoading = false,
                        runtimeFailure = (error as? QqAdminFailure)?.code ?: "QQ_ADMIN_INVALID_RESPONSE")
                }
            }
        }
    }

    fun loadAdvanced(section: QqSection) {
        val old = state.value
        val scope = old.selectedKey ?: return
        if (section !in setOf(QqSection.AUTO, QqSection.CONTEXT) || old.writing || !old.fresh || section in old.reading) return
        if (section == QqSection.AUTO && !scope.startsWith("group:")) return
        val current = generation
        state.update { it.copy(reading = it.reading + section, message = null) }
        detailJobs[section] = viewModelScope.launch {
            try {
                val value = if (section == QqSection.AUTO) gateway.groupAuto(scope) else gateway.context(scope)
                val fields = QqForms.advanced(value, section)
                if (current == generation && state.value.selectedKey == scope) state.update {
                    it.copy(forms = merge(it.forms, mapOf(section to fields)), ready = it.ready + section,
                        details = it.details + (section to value), reading = it.reading - section)
                }
            } catch (error: CancellationException) { throw error
            } catch (_: Exception) {
                if (current == generation) state.update { it.copy(reading = it.reading - section,
                    ready = it.ready - section, message = "读取${section.title}失败，请重新读取。") }
            }
        }
    }

    fun loadParticipation() {
        val old = state.value
        val scope = old.selectedKey ?: return
        if (old.writing || !old.fresh || old.participationLoading || !scope.startsWith("group:")) return
        val current = generation
        state.update { it.copy(participationLoading = true, participation = null) }
        participationJob = viewModelScope.launch {
            try {
                val value = gateway.participation(scope)
                if (current == generation) state.update { it.copy(participation = value, participationLoading = false) }
            } catch (error: CancellationException) { throw error
            } catch (_: Exception) {
                if (current == generation) state.update { it.copy(participationLoading = false, message = "暂时无法读取参与统计。") }
            }
        }
    }

    fun ambient(mode: String) {
        if (mode !in setOf("off", "shadow", "live")) return
        val old = state.value
        if (old.writing || !old.fresh || QqSection.UPGRADE !in old.ready) return
        val form = old.forms[QqSection.UPGRADE] ?: return
        state.update { it.copy(forms = it.forms + (QqSection.UPGRADE to form.copy(draft = form.draft + mapOf(
            "features.probability" to (mode == "live").toString(), "features.shadow" to (mode == "shadow").toString())))) }
    }

    private fun merge(old: Map<QqSection, QqForm>, incoming: Map<QqSection, Map<String, String>>, reset: Set<QqSection> = emptySet()): Map<QqSection, QqForm> =
        old + incoming.mapValues { (section, fields) ->
            val form = old[section]
            if (section !in reset && form?.dirty == true) form.copy(remote = fields) else QqForm(fields)
        }

    fun edit(section: QqSection, key: String, value: String) {
        val current = state.value
        if (current.writing || !current.fresh || section !in current.ready) return
        if (QqFields.forSection(section).none { it.key == key }) return
        val form = current.forms[section] ?: return
        state.update { it.copy(forms = it.forms + (section to form.copy(draft = form.draft + (key to value)))) }
    }

    fun acceptServer(section: QqSection) {
        val current = state.value
        if (current.writing || !current.fresh || section !in current.ready) return
        val form = current.forms[section] ?: return
        state.update { it.copy(forms = it.forms + (section to QqForm(form.remote)), blocked = it.blocked - section,
            message = "已采用服务器当前值；如仍需修改，请重新核对后保存。") }
    }

    fun save(section: QqSection) {
        val current = state.value
        if (current.writing || !current.fresh || section !in current.ready || current.blocked.isNotEmpty()) return
        val related = when(section) { QqSection.TARGET -> QqSection.AUTO; QqSection.AUTO -> QqSection.TARGET; else -> null }
        if (related != null && current.forms[related]?.dirty == true) {
            state.update { it.copy(message = "当前会话与旧自动参与共享版本，请先采用服务器值，分次修改。") }; return
        }
        val form = current.forms[section] ?: return
        if (form.remote != form.origin) {
            state.update { it.copy(message = "服务器配置已变化，请先核对并采用服务器值，再重新修改。") }; return
        }
        val body = try { QqForms.patch(section, form) } catch (error: IllegalArgumentException) {
            state.update { it.copy(message = error.message) }; return
        }
        ++generation; cancelDetails()
        state.update { it.copy(writing = true, reading = emptySet(), participationLoading = false, message = null,
            runtime = null, runtimeLoading = false, runtimeFailure = null) }
        viewModelScope.launch {
            try {
                val result = gateway.save(section, current.selectedKey, body)
                val overview = requireNotNull(state.value.overview).deepCopy()
                when (section) {
                    QqSection.GLOBAL -> overview.add("global", result)
                    QqSection.UPGRADE -> overview.add("upgrade", result)
                    QqSection.TARGET -> {
                        val targets = overview.getAsJsonArray("targets")
                        val index = targets.indexOfFirst { it.asJsonObject.requiredString("key") == current.selectedKey }
                        check(index >= 0); targets.set(index, result)
                    }
                    QqSection.AUTO -> {
                        val target = requireNotNull(result.objectOrNull("target"))
                        val targets = overview.getAsJsonArray("targets")
                        val index = targets.indexOfFirst { it.asJsonObject.requiredString("key") == current.selectedKey }
                        check(index >= 0); targets.set(index, target)
                    }
                    QqSection.CONTEXT -> Unit
                }
                val forms = QqForms.overview(overview, current.selectedKey).toMutableMap()
                if (section in setOf(QqSection.AUTO, QqSection.CONTEXT)) forms[section] = QqForms.advanced(result, section)
                val reset = if (section == QqSection.AUTO) setOf(section, QqSection.TARGET) else setOf(section)
                state.update { it.copy(overview = overview, targets = QqForms.targets(overview).orEmpty(),
                    forms = merge(it.forms, forms, reset),
                    ready = if (section == QqSection.TARGET) it.ready - QqSection.AUTO else it.ready,
                    details = if (section in setOf(QqSection.AUTO, QqSection.CONTEXT)) it.details + (section to result) else it.details,
                    message = "配置已保存并回读。QQ 离线时，恢复后按新配置处理。") }
            } catch (error: CancellationException) { throw error
            } catch (error: QqAdminFailure) {
                state.update { it.copy(fresh = false, blocked = it.blocked + section, message = if (error.uncertain) "写入结果待核对，请刷新；不会自动重试。" else "保存未完成（${error.code}），草稿已保留，请刷新核对。") }
            } catch (_: Exception) {
                state.update { it.copy(fresh = false, blocked = it.blocked + section, message = "回读格式异常，结果待核对，请刷新。") }
            } finally { state.update { it.copy(writing = false) }; loadRuntime() }
        }
    }
}
