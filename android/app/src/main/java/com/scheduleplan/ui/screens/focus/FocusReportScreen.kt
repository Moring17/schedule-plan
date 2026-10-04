package com.scheduleplan.ui.screens.focus

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.google.gson.JsonElement
import com.scheduleplan.data.focus.*
import com.scheduleplan.ui.screens.partner.ChatScreen

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun FocusReportScreen(onBack: () -> Unit, onUseAdvice: (Long) -> Unit, viewModel: FocusReportViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsState()
    // Draft context is explicitly selected and immutable even if the report screen is later edited.
    var draft by remember { mutableStateOf<FocusAnalysisContext?>(null) }
    Scaffold(topBar = { TopAppBar(title = { Text(if (draft == null) "标签专注报告" else "解释所选报告") },
        navigationIcon = { IconButton(onClick = { if (draft != null) draft = null else onBack() }) {
            Icon(Icons.AutoMirrored.Filled.ArrowBack, "返回")
        } }) }) { padding ->
        Box(Modifier.fillMaxSize().padding(padding)) {
            val selected = draft
            if (selected != null) ChatScreen(analysisContext = selected)
            else FocusReportContent(state, viewModel::toggleTag, viewModel::dates, viewModel::load,
                viewModel::decide, viewModel::refreshAdvice, onUseAdvice) { draft = it }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun FocusReportContent(state: FocusReportUiState, onTag: (Long) -> Unit, onDates: (String, String) -> Unit,
    onLoad: () -> Unit, onDecide: (FocusCandidate, String) -> Unit, onRefreshAdvice: (Long) -> Unit,
    onUseAdvice: (Long) -> Unit, onDraft: (FocusAnalysisContext) -> Unit) {
    Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState()).padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text("Asia/Shanghai · 默认最近 28 个已结束自然日；按会话结束时间统计。起止日期均包含，转换为 UTC 半开区间。")
        Text("选择 1～5 个服务端标签。名称相同也按 ID 分开；未同步 ID 不猜匹配。")
        FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            state.tags.forEach { tag ->
                val id = tag.serverId?.takeIf { it > 0 }
                FilterChip(selected = id != null && id in state.selectedTagIds,
                    enabled = id != null && !state.busy,
                    onClick = { id?.let(onTag) }, label = { Text(if (id == null) "${tag.name}（未同步服务端 ID）" else "${tag.name} #$id") })
            }
        }
        if (state.tags.isEmpty()) Text("尚无本地标签，请先在标签管理中添加并完成标签同步。")
        OutlinedTextField(state.firstDate, { onDates(it, state.lastDate) }, label = { Text("开始日期 YYYY-MM-DD") }, enabled = !state.busy, singleLine = true)
        OutlinedTextField(state.lastDate, { onDates(state.firstDate, it) }, label = { Text("结束日期 YYYY-MM-DD") }, enabled = !state.busy, singleLine = true)
        Button(onClick = onLoad, enabled = !state.busy && state.enabled && state.selectedTagIds.isNotEmpty()) { Text("读取 / 刷新报告") }
        if (!state.enabled) Text("此构建未启用长期分析，不会访问后端或改用手机直连。")
        if (state.busy) LinearProgressIndicator(Modifier.fillMaxWidth())
        state.message?.let { Text(it, color = MaterialTheme.colorScheme.primary) }
        state.report?.let { report ->
            Text("UTC [${report.scope.dateFrom}, ${report.scope.dateTo}) · 更新 ${report.asOf}", style = MaterialTheme.typography.bodySmall)
            Text("${report.reportVersion} / ${report.policyVersion} · 样本 ${report.cohortCount}", style = MaterialTheme.typography.bodySmall)
            report.tags.forEach { tag -> ReportTagCard(tag) }
            Text("候选建议（最多 3 条，顺序不是效果排名）", style = MaterialTheme.typography.titleMedium)
            if (report.candidates.isEmpty()) Text("当前没有符合保守规则的候选建议，不代表专注能力不足。")
            report.candidates.forEach { candidate ->
                val record = state.advice.firstOrNull { it.candidate.candidateId == candidate.candidateId && it.cohortDigest == report.cohortDigest }
                Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(candidate.title())
                    Text("标签 #${candidate.evidenceRef.primaryTagId} · ${candidate.reason}", style = MaterialTheme.typography.bodySmall)
                    MetricLines(candidate.evidenceRef.metrics)
                    Text("确定性报告规则；只供尝试，不证明有效，不自动执行。", style = MaterialTheme.typography.bodySmall)
                    record?.let { Text(adviceStateLabel(it.state)) }
                    if (record == null || record.state == "PROPOSED") Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onDecide(candidate, "ACCEPTED") }, enabled = !state.busy) { Text("采纳") }
                        OutlinedButton(onClick = { onDecide(candidate, "IGNORED") }, enabled = !state.busy) { Text("忽略") }
                    }
                } }
            }
            Button(onClick = { onDraft(FocusAnalysisContext(report.scope.primaryTagIds, report.scope.dateFrom, report.scope.dateTo)) }, enabled = !state.busy) { Text("准备 AI 解释草稿") }
            Text("这里只准备范围与草稿，进入聊天后点击发送才读取报告。模型只读，不修改计划、标签或建议状态。")
            Text("证据 ${report.evidence.size} 场；另 ${report.evidenceOmitted} 场未展开。", style = MaterialTheme.typography.bodySmall)
            report.evidence.forEach { item ->
                Text("会话 #${item["serverSessionId"]?.asLong} · ${item["endedAt"]?.asString} · ${item["behaviorVersion"]?.asString}\n排除 ${item["excludedReasons"]}；RR 缺测 ${item["rrUnavailableReasons"]}；历史参考 ${item["historicalReference"]?.asJsonObject?.get("state")}", style = MaterialTheme.typography.bodySmall)
            }
            Text("工程门槛至少 5 场不是统计可靠性或医学门槛；观察差异不证明因果，也不调整实时休息提醒。")
            Text("限制：${report.limitations.joinToString()}\n样本指纹：${report.cohortDigest}", style = MaterialTheme.typography.bodySmall)
        }
        if (state.advice.isNotEmpty()) Text("本地建议记录（独立于当前查询范围，最多显示最近 50 条）", style = MaterialTheme.typography.titleMedium)
        state.advice.forEach { record ->
            Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("#${record.id} ${record.candidate.title()} · ${adviceStateLabel(record.state)}")
                Text("标签 #${record.candidate.evidenceRef.primaryTagId} · UTC [${record.scope.dateFrom}, ${record.scope.dateTo})", style = MaterialTheme.typography.bodySmall)
                Text("最近回执 / 缓存：应用 ${record.applicationCount} 场；采纳≠执行≠证明有效。")
                if (!com.scheduleplan.BuildConfig.FOCUS_SYNC_ENABLED) Text("专注同步未启用，不会后台上传应用关联。", style = MaterialTheme.typography.bodySmall)
                state.applications.filter { it.adviceId == record.id }.forEach { link ->
                    Text("本地会话 #${link.localSessionId}：${applicationLabel(link.state)}${link.lastError?.let { "（$it）" }.orEmpty()}", style = MaterialTheme.typography.bodySmall)
                }
                OutlinedButton(onClick = { onRefreshAdvice(record.id) }, enabled = state.enabled && !state.busy) { Text("刷新建议 #${record.id}") }
                if (record.state in setOf("ACCEPTED", "APPLIED")) Button(onClick = { onUseAdvice(record.id) }, enabled = !state.busy) { Text("用于下一次专注 #${record.id}") }
            } }
        }
    }
}

@Composable
private fun ReportTagCard(tag: FocusReportTag) {
    Card(Modifier.fillMaxWidth()) { Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Text("${tag.label ?: "无名称快照"} #${tag.primaryTagId}", style = MaterialTheme.typography.titleMedium)
        Text("总数 ${tag.counts["total"]} · 行为有效 ${tag.counts["behaviorValid"]} · 排除 ${tag.counts["excluded"]}")
        Text("独立计划 ${tag.counts["independentPlans"]} · 已知 ${tag.counts["knownPlanOutcomes"]} / 未知 ${tag.counts["unknownPlanOutcomes"]} · RR有效 ${tag.counts["rrValid"]}")
        Text("行为：${availabilityLabel(tag.availability.behavior)}")
        Text("${tag.behavior.version} · 排除原因 ${tag.counts["reasonCounts"]} · 版本构成 ${tag.counts["versionCounts"]}", style = MaterialTheme.typography.bodySmall)
        MetricLines(tag.behavior.metrics)
        val comparison = tag.behavior.comparison?.takeIf { it.isJsonObject }?.asJsonObject
        comparison?.let {
            Text("前后段观察差异（不是预测）：前段 n=${it["earlier"].asJsonObject["n"]}，后段 n=${it["later"].asJsonObject["n"]}")
            Text("跨度 ${it["earlier"].asJsonObject["firstEndedAt"]}～${it["earlier"].asJsonObject["lastEndedAt"]} / ${it["later"].asJsonObject["firstEndedAt"]}～${it["later"].asJsonObject["lastEndedAt"]}", style = MaterialTheme.typography.bodySmall)
            Text("后段减前段：${it["medianDifference"]}", style = MaterialTheme.typography.bodySmall)
        }
        Text("目标构成：${tag.behavior.targetComposition.joinToString { "${it["targetDurationMillis"].asLong / 60_000}分钟 ×${it["n"]}" }}；其他 ${tag.behavior.otherTargetCount}", style = MaterialTheme.typography.bodySmall)
        Text("计划关联：${availabilityLabel(tag.availability.planAssociation)}")
        Text("会话结束时的独立计划状态，不按会话完成反推。原因：${nullableFact(tag.planAssociation["unavailableReason"])}", style = MaterialTheme.typography.bodySmall)
        Text("配对 ${tag.planAssociation["counts"]} · 完成/未完成观察中位差 ${nullableFact(tag.planAssociation["difference"])}", style = MaterialTheme.typography.bodySmall)
        Text("生理：${availabilityLabel(tag.availability.physiology)}")
        Text("${tag.physiology.version} · ${tag.physiology.unavailableReason.orEmpty()} · ${tag.physiology.comparisonUnavailableReason.orEmpty()}", style = MaterialTheme.typography.bodySmall)
        MetricLines(tag.physiology.metrics)
        Text("生理排除 ${tag.physiology.reasonCounts} · 窗口排除 ${tag.physiology.windowExclusionCounts}", style = MaterialTheme.typography.bodySmall)
        tag.physiology.behaviorComparison?.takeIf { it.isJsonObject }?.asJsonObject?.let {
            Text("较低/较高行为组的生理观察差异（不是因果）：${it["medianDifference"]}", style = MaterialTheme.typography.bodySmall)
        }
    } }
}
@Composable
private fun MetricLines(metrics: Map<String, FocusMetric>?) {
    if (metrics == null) Text("此分支没有可比较汇总；缺测不按零填充。", style = MaterialTheme.typography.bodySmall)
    metrics?.forEach { (name, value) ->
        Text("${metricLabel(name)}：${value.median?.toString() ?: "缺测"} · n=${value.n} / 缺测=${value.missing} · 范围 ${value.min ?: "—"}～${value.max ?: "—"}", style = MaterialTheme.typography.bodySmall)
    }
}
private fun nullableFact(value: JsonElement?) = value?.takeUnless { it.isJsonNull }?.toString() ?: "不可用"
private fun metricLabel(value: String) = when (value) {
    "startDeviationMillis" -> "开始偏差（毫秒，负值为提前）"; "longestContinuousDurationMillis" -> "最长连续专注（毫秒）"
    "targetDurationMillis" -> "目标时长（毫秒）"; "abnormalExitCount" -> "异常退出次数"; else -> value
}
private fun availabilityLabel(value: String) = when (value) { "READY" -> "可用"; "ACCUMULATING" -> "数据积累中"; else -> "不可用" }
private fun applicationLabel(value: String) = when (value) {
    "WAITING_SESSION" -> "已开始，等待会话结束及同步完成"; "PENDING" -> "等待应用回执"; "AUTH_REQUIRED" -> "等待认证或后端启用"
    "DISABLED" -> "后端功能未启用；成功刷新建议后再重试"
    "COMPLETE" -> "应用回执已保存（不证明效果）"; "FAILED" -> "未能关联，未标已应用"; else -> value
}
