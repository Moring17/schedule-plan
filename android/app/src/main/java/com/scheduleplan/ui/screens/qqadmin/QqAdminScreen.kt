package com.scheduleplan.ui.screens.qqadmin

import android.app.Activity
import android.view.WindowManager
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.google.gson.JsonObject
import com.scheduleplan.data.remote.dto.*
import com.scheduleplan.ui.shell.FullscreenScaffold

@Composable
fun QqAdminScreen(onBack: () -> Unit, viewModel: QqAdminViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val owner = LocalLifecycleOwner.current
    val activity = LocalContext.current as? Activity
    // Partner keeps its chat above the IME; configuration fields need normal resize.
    DisposableEffect(activity) {
        val previous = activity?.window?.attributes?.softInputMode
        activity?.window?.setSoftInputMode(WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE)
        onDispose { previous?.let { activity.window.setSoftInputMode(it) } }
    }
    DisposableEffect(owner, viewModel) {
        var firstResume = true
        val observer = LifecycleEventObserver { _, event ->
            if (event == Lifecycle.Event.ON_RESUME) {
                if (!firstResume || (!viewModel.uiState.value.loading && !viewModel.uiState.value.fresh)) viewModel.refresh()
                firstResume = false
            }
            if (event == Lifecycle.Event.ON_STOP) viewModel.markStale()
        }
        owner.lifecycle.addObserver(observer)
        onDispose { owner.lifecycle.removeObserver(observer) }
    }
    var save by remember { mutableStateOf<QqSection?>(null) }
    var adopt by remember { mutableStateOf<QqSection?>(null) }
    var switchTo by remember { mutableStateOf<String?>(null) }
    var discardBack by remember { mutableStateOf(false) }
    val goBack = {
        if (!state.writing) {
            if (state.dirty || state.blocked.isNotEmpty()) discardBack = true else onBack()
        }
    }
    BackHandler { goBack() }
    FullscreenScaffold("QQ 管理", onBack = goBack) {
        LazyColumn(Modifier.fillMaxSize().imePadding().navigationBarsPadding(),
            verticalArrangement = Arrangement.spacedBy(12.dp), contentPadding = PaddingValues(bottom = 24.dp)) {
            item {
                QqCard("连接状态") {
                    val overview = state.overview
                    Text("App 后端：" + when { state.loading -> "读取中"; !state.fresh -> "待刷新";
                        state.available == false -> "管理未配置"; else -> "已连接" })
                    Text("QQ 服务：" + status(overview?.bool("serviceReachable")))
                    val gateway = overview?.objectOrNull("gateway")
                    val scoped = state.runtime?.takeIf { it.conversation == state.selectedKey }
                    Text("网关事件连接：" + when (scoped?.gatewayConnected ?: gateway?.bool("connected")) { true -> "已连接"; false -> "已断开"; null -> "未知" })
                    Text("QQ 账号：" + when (scoped?.qqOnline ?: gateway?.bool("online")) { true -> "在线"; false -> "离线"; null -> "未知" })
                    Text("状态快照：${scoped?.observedAt ?: overview?.string("fetchedAt") ?: "尚未读取"}", style = MaterialTheme.typography.bodySmall)
                    if (overview?.getAsJsonArray("errors")?.isEmpty == false) Text("部分概览读取失败；缺失状态显示为未知，未读到有效配置的组不可保存。")
                    if (!state.fresh && overview != null) Text("以上为旧快照，请先刷新。", color = MaterialTheme.colorScheme.error)
                    state.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
                    if (state.loading || state.writing) LinearProgressIndicator(Modifier.fillMaxWidth())
                    OutlinedButton(onClick = viewModel::refresh, enabled = !state.writing && !state.loading) { Text("刷新服务器状态") }
                    Text("QQ 离线时仍可保存配置；上线后按配置处理消息。", style = MaterialTheme.typography.bodySmall)
                }
            }
            if (state.targets.isNotEmpty()) item {
                QqCard("选择会话") {
                    var expanded by remember { mutableStateOf(false) }
                    Box {
                        OutlinedButton(onClick = { expanded = true }, enabled = state.fresh && !state.writing) {
                            val selected = state.targets.firstOrNull { it.key == state.selectedKey }
                            Text(selected?.let { "${it.name} · ${it.key}" } ?: "请选择")
                        }
                        DropdownMenu(expanded = expanded, onDismissRequest = { expanded = false }) {
                            state.targets.forEach { target -> DropdownMenuItem(text = { Text("${target.name}\n${target.key}") }, onClick = {
                                expanded = false
                                if (setOf(QqSection.TARGET, QqSection.AUTO, QqSection.CONTEXT).any { state.forms[it]?.dirty == true }) switchTo = target.key
                                else viewModel.select(target.key)
                            }) }
                        }
                    }
                    Text("会话选项只控制此处选中的对象；智能互动开关为范围内共享。", style = MaterialTheme.typography.bodySmall)
                    val upgrade = state.forms[QqSection.UPGRADE]?.remote
                    val target = state.targets.firstOrNull { it.key == state.selectedKey }
                    if (upgrade != null && target?.group == true) {
                        val covered = upgrade["enabled"] == "true" && target.key in upgrade["conversations"].orEmpty().split('，', ',') &&
                            QqFields.features.any { upgrade[it.key] == "true" }
                        Text("服务器当前策略：" + if (covered) "智能互动已覆盖；旧自动参与配置保留但不执行。" else "未被智能互动覆盖；旧自动参与可能生效。")
                    }
                }
            }
            item { QqRuntimeCard(state) }
            listOf(QqSection.GLOBAL, QqSection.TARGET, QqSection.UPGRADE).forEach { section -> item {
                QqFormCard(section, state, viewModel, onSave = { save = section }, onAdopt = { adopt = section })
            } }
            if (state.selectedKey != null) item {
                QqCard("高级设置") {
                    Text("按需读取当前会话。上下文容量不带版本；保存前请确认其他管理端没有同时修改。", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = { viewModel.loadAdvanced(QqSection.CONTEXT) }, enabled = state.fresh && !state.writing && QqSection.CONTEXT !in state.reading) {
                        Text(if (QqSection.CONTEXT in state.reading) "读取中…" else "读取上下文容量")
                    }
                    if (state.selectedKey?.startsWith("group:") == true) {
                        Text("旧自动参与：读取会整理过期缓冲；修改可能立即评估已有消息并调用模型、发言。")
                        OutlinedButton(onClick = { viewModel.loadAdvanced(QqSection.AUTO) }, enabled = state.fresh && !state.writing && QqSection.AUTO !in state.reading) {
                            Text(if (QqSection.AUTO in state.reading) "读取中…" else "读取旧自动参与")
                        }
                    }
                }
            }
            listOf(QqSection.CONTEXT, QqSection.AUTO).filter { it in state.forms }.forEach { section -> item {
                QqFormCard(section, state, viewModel, onSave = { save = section }, onAdopt = { adopt = section })
            } }
            if (state.selectedKey?.startsWith("group:") == true) item {
                QqCard("参与统计") {
                    Text("累计预算记录覆盖全部时间，不表示今日剩余额度。", style = MaterialTheme.typography.bodySmall)
                    OutlinedButton(onClick = viewModel::loadParticipation, enabled = state.fresh && !state.writing && !state.participationLoading) { Text(if (state.participationLoading) "读取中…" else "读取参与统计") }
                    state.participation?.let { value ->
                        Text("待合并消息：${value.objectOrNull("participation")?.number("pending") ?: "未知"}")
                        value.getAsJsonArray("budget")?.forEach { row ->
                            val budget = row.asJsonObject
                            Text("${callStatus(budget.string("status"))}：${budget.number("calls")} 次 · ${budget.number("tokens") ?: "未记录"} Token")
                        }
                    }
                }
            }
        }
    }
    save?.let { section ->
        val form = state.forms[section]
        AlertDialog(onDismissRequest = { save = null }, title = { Text("保存${section.title}？") }, text = {
            Column(Modifier.verticalScroll(rememberScrollState()), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(when (section) {
                    QqSection.GLOBAL -> "影响全部 QQ 会话。关闭回复暂停后，会按各会话配置恢复回复。此组设置没有版本保护。"
                    QqSection.UPGRADE -> "影响下列全部范围，四项记忆与自然接话开关共享：\n${form?.draft?.get("conversations").orEmpty().ifBlank { "空范围" }}\n关闭智能互动或移除范围后，旧自动参与仍可能生效。概率实发会增加自动发言。"
                    QqSection.AUTO -> "仅影响 ${state.selectedKey}。可能立即调用模型或在群中发言；同时更新会话版本。"
                    QqSection.CONTEXT -> "仅影响 ${state.selectedKey}。此设置没有版本保护。"
                    QqSection.TARGET -> "仅影响 ${state.selectedKey}。恢复或启用后可能处理后续消息。"
                })
                form?.let { QqFields.forSection(section).filter { field -> it.origin[field.key] != it.draft[field.key] }.forEach { field ->
                    Text("${field.title}：${display(it.origin[field.key])} → ${display(it.draft[field.key])}")
                } }
                Text("仅保存本组变化，不会自动重试。")
            }
        }, confirmButton = { TextButton(onClick = { save = null; viewModel.save(section) }, enabled = state.fresh && !state.writing && state.blocked.isEmpty()) { Text("确认保存") } },
            dismissButton = { TextButton(onClick = { save = null }) { Text("取消") } })
    }
    adopt?.let { section -> Confirm("采用服务器当前值？", "将放弃${section.title}的本地草稿，并解除该组保存阻止。请先核对刷新后的值。",
        onDismiss = { adopt = null }, onConfirm = { viewModel.acceptServer(section); adopt = null }) }
    switchTo?.let { key -> Confirm("切换会话？", "放弃当前会话、上下文及旧自动参与的未保存草稿。全局草稿保留。",
        onDismiss = { switchTo = null }, onConfirm = { viewModel.select(key, true); switchTo = null }) }
    if (discardBack) Confirm("离开 QQ 管理？", "未保存草稿会丢弃。已发送但结果未确认的写入不会被撤销，下次进入请刷新核对。",
        onDismiss = { discardBack = false }, onConfirm = onBack)
}

@Composable
private fun QqFormCard(section: QqSection, state: QqAdminUiState, model: QqAdminViewModel, onSave: () -> Unit, onAdopt: () -> Unit) {
    QqCard(section.title) {
        val form = state.forms[section]
        if (form == null) { Text("尚未读取到有效配置。"); return@QqCard }
        val active = state.fresh && !state.writing && section in state.ready
        val canSave = active && state.blocked.isEmpty() && form.dirty
        if (section !in state.ready) Text("此组为旧快照，请重新读取。", color = MaterialTheme.colorScheme.error)
        form.origin["version"]?.let { Text("版本 $it", style = MaterialTheme.typography.bodySmall) }
        if (form.remote != form.origin) Text("服务器值已变化；草稿仍基于旧值，请采用服务器值后重新修改。", color = MaterialTheme.colorScheme.error)
        if (section in state.blocked) Text("上次保存待核对。先刷新并读取此组，再采用服务器值。", color = MaterialTheme.colorScheme.error)
        if (section == QqSection.GLOBAL || section == QqSection.TARGET) {
            val key = if (section == QqSection.GLOBAL) "replyPaused" else "paused"
            OutlinedButton(onClick = { model.edit(section, key, "true"); onSave() }, enabled = active && state.blocked.isEmpty() && form.draft[key] != "true") {
                Text(if (section == QqSection.GLOBAL) "暂停全部回复…" else "暂停此会话回复…")
            }
        }
        if (section == QqSection.UPGRADE) {
            Text("以下开关对选定范围统一生效。关系与自然接话仅对群生效。关闭智能互动不会关闭旧自动参与；停止发言请用回复暂停。")
            val scopes = form.draft["conversations"].orEmpty().split('，', ',').filter { it.isNotBlank() }.toSet()
            FieldEditor(QqFields.upgrade.first(), form.draft["enabled"], active) { model.edit(section, "enabled", it) }
            Text("生效范围（最多 30 个）", style = MaterialTheme.typography.titleSmall)
            val choices = state.targets.associate { it.key to "${it.name} · ${it.key}" } + scopes.filter { key -> state.targets.none { it.key == key } }.associateWith { "已配置但未列出 · $it" }
            choices.forEach { (key, label) ->
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Checkbox(checked = key in scopes, enabled = active, onCheckedChange = { checked ->
                        model.edit(section, "conversations", (if (checked) scopes + key else scopes - key).joinToString("，"))
                    }); Text(label, Modifier.weight(1f))
                }
            }
            QqFields.features.take(4).forEach { field -> FieldEditor(field, form.draft[field.key], active) { model.edit(section, field.key, it) } }
            Text("旁观模式", style = MaterialTheme.typography.titleSmall)
            val mode = when { form.draft["features.probability"] == "true" -> "live"; form.draft["features.shadow"] == "true" -> "shadow"; else -> "off" }
            listOf("off" to "关闭旁观", "shadow" to "影子预测（仅记录，不额外调用模型）", "live" to "概率实发（会调用模型并可能发言）").forEach { (key, label) ->
                Row(verticalAlignment = Alignment.CenterVertically) { RadioButton(selected = mode == key, onClick = { model.ambient(key) }, enabled = active); Text(label, Modifier.weight(1f)) }
            }
            var policy by remember { mutableStateOf(false) }
            TextButton(onClick = { policy = !policy }) { Text(if (policy) "收起触发与预算参数" else "展开触发与预算参数") }
            if (policy) QqFields.policy.forEach { field -> FieldEditor(field, form.draft[field.key], active) { model.edit(section, field.key, it) } }
        } else if (section == QqSection.CONTEXT) {
            Text("容量还受单次输入/输出预算约束，不表示供应商实际支持的窗口。", style = MaterialTheme.typography.bodySmall)
            state.details[section]?.objectOrNull("config")?.let { config ->
                Text("输出预留 ${config.number("outputTokens") ?: "未知"} · 安全余量 ${config.number("headroomTokens") ?: "未知"} Token", style = MaterialTheme.typography.bodySmall)
            }
            listOf(32768L, 65536L, 131072L, 262144L).forEach { size -> Row(verticalAlignment = Alignment.CenterVertically) {
                RadioButton(selected = form.draft["contextTokens"] == size.toString(), enabled = active, onClick = { model.edit(section, "contextTokens", size.toString()) }); Text("${size / 1024} K Token")
            } }
        } else {
            if (section == QqSection.AUTO) Text("仅智能互动未覆盖的旧路径使用。修改可能立即评估和发言。")
            QqFields.forSection(section).forEach { field -> FieldEditor(field, form.draft[field.key], active) { model.edit(section, field.key, it) } }
        }
        if (section == QqSection.AUTO) state.details[section]?.objectOrNull("stats")?.let { Text("已观察 ${it.number("observed")} 条；新增 ${it.number("newMessages")} 条。") }
        Button(onClick = onSave, enabled = canSave) { Text(if (state.writing) "保存中…" else if (form.dirty) "核对并保存此组" else "无未保存修改") }
        if (form.dirty || form.remote != form.origin || section in state.blocked) {
            if (form.remote != form.origin || section in state.blocked) Text("服务器当前值：\n" + QqFields.forSection(section).filter { form.draft[it.key] != form.remote[it.key] }.joinToString("\n") { "${it.title}：${display(form.remote[it.key])}" })
            TextButton(onClick = onAdopt, enabled = active) { Text("放弃草稿，采用服务器值…") }
        }
    }
}

@Composable
private fun FieldEditor(field: QqField, value: String?, enabled: Boolean, onChange: (String) -> Unit) {
    if (value == null) { Text("${field.title}：未知"); return }
    if (field.kind == QqFieldKind.BOOLEAN) {
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Text(field.title, Modifier.weight(1f)); Switch(checked = value == "true", enabled = enabled, onCheckedChange = { onChange(it.toString()) })
        }
    } else OutlinedTextField(value = value, onValueChange = onChange, enabled = enabled, modifier = Modifier.fillMaxWidth(),
        label = { Text(field.title) }, singleLine = field.kind != QqFieldKind.WORDS,
        supportingText = { if (field.kind == QqFieldKind.INTEGER) Text("${field.min}～${field.max}") else if (field.kind == QqFieldKind.WORDS) Text("逗号分隔；最多 30 项，每项 20 字符") },
        keyboardOptions = KeyboardOptions(keyboardType = if (field.kind == QqFieldKind.INTEGER) KeyboardType.Number else KeyboardType.Text))
}

@Composable
private fun QqCard(title: String, content: @Composable ColumnScope.() -> Unit) {
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(title, style = MaterialTheme.typography.titleMedium); content()
    } }
}

@Composable
private fun QqRuntimeCard(state: QqAdminUiState) {
    QqCard("当前会话运行状态") {
        val target = state.targets.firstOrNull { it.key == state.selectedKey }
        Text(target?.let { "${it.name} · ${it.key}" } ?: state.selectedKey ?: "尚未选择会话")
        when {
            !state.fresh -> Text("状态已过期，请刷新服务器状态。")
            state.runtimeLoading -> { Text("正在读取当前会话…"); LinearProgressIndicator(Modifier.fillMaxWidth()) }
            state.runtimeFailure != null -> Text(qqRuntimeReadFailure(state.runtimeFailure), color = MaterialTheme.colorScheme.error)
            state.runtime?.conversation == state.selectedKey && state.runtime != null -> {
                val runtime = state.runtime
                Text("回复任务：" + if (runtime.busy) "处理中" else "空闲")
                val settings = state.forms[QqSection.GLOBAL]?.remote
                val access = state.forms[QqSection.TARGET]?.remote
                when {
                    settings?.get("replyPaused") == "true" -> Text("全局回复已暂停。")
                    access?.get("enabled") == "false" -> Text("此会话接入已关闭。")
                    access?.get("paused") == "true" -> Text("此会话回复已暂停。")
                }
                val errors = listOf("最近回复错误" to runtime.lastError, "最近历史读取错误" to runtime.historyError,
                    "最近记忆维护错误" to runtime.memoryError).filter { it.second != null }
                if (errors.isEmpty()) Text("未记录最近处理错误；在线或空闲不代表已经完成收发验收。", style = MaterialTheme.typography.bodySmall)
                errors.forEach { (label, code) ->
                    Text("$label：${qqRuntimeErrorText(requireNotNull(code))}", color = MaterialTheme.colorScheme.error)
                    Text(code!!, style = MaterialTheme.typography.bodySmall)
                }
                Text("会话采集时间：${runtime.observedAt}", style = MaterialTheme.typography.bodySmall)
            }
            else -> Text("当前会话状态不可用，请刷新；不会用默认私聊状态替代。")
        }
    }
}

@Composable
private fun Confirm(title: String, text: String, onDismiss: () -> Unit, onConfirm: () -> Unit) {
    AlertDialog(onDismissRequest = onDismiss, title = { Text(title) }, text = { Text(text) },
        confirmButton = { TextButton(onClick = onConfirm) { Text("确认") } }, dismissButton = { TextButton(onClick = onDismiss) { Text("取消") } })
}

private fun JsonObject.bool(key: String) = runCatching { requiredBoolean(key) }.getOrNull()
private fun JsonObject.string(key: String) = runCatching { requiredString(key) }.getOrNull()
private fun JsonObject.number(key: String) = runCatching { requiredLong(key) }.getOrNull()
private fun status(value: Boolean?) = when (value) { true -> "可访问"; false -> "不可访问"; null -> "未知" }
private fun display(value: String?) = when (value) { "true" -> "开启"; "false" -> "关闭"; null -> "未知"; "" -> "空"; else -> value.take(160) }
private fun callStatus(value: String?) = when(value) { "queued" -> "排队"; "completed" -> "完成"; "failed" -> "失败"; "cancelled" -> "取消"; "silent" -> "静默"; "sent" -> "已发言"; "reserved" -> "预留"; "interrupted" -> "中断"; else -> "未知" }
