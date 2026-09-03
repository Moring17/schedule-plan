package com.scheduleplan.ui.screens.home

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.scheduleplan.data.health.GbHealthSnapshot
import com.scheduleplan.data.health.GbSleepSession
import com.scheduleplan.ui.components.GlassCard
import java.text.NumberFormat
import java.time.Instant
import java.time.LocalDate
import java.time.LocalTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun HomeScreen(
    onOpenSettings: () -> Unit = {},
    onOpenTrend: () -> Unit = {},
    viewModel: HomeViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    val snapshot = uiState.gbSnapshot

    LazyVerticalGrid(
        columns = GridCells.Fixed(2),
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 20.dp, bottom = 24.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item(span = { GridItemSpan(maxLineSpan) }) {
            GreetingSection()
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            GbSourceBanner(
                uiState = uiState,
                onSync = viewModel::syncFromBand,
                onOpenSettings = onOpenSettings
            )
        }
        if (uiState.gbConfigured && snapshot != null && !uiState.isDataFresh) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                StaleDataBar(uiState = uiState, onSync = viewModel::syncFromBand)
            }
        }
        item {
            MetricCard(
                title = "步数",
                value = snapshot?.steps?.let { formatSteps(it.toLong()) } ?: "--",
                unit = "步",
                subtitle = snapshot?.calories?.let { "卡路里 $it kcal" } ?: "卡路里 --",
                accent = MaterialTheme.colorScheme.primary,
                hint = cardHint(uiState, hasValue = (snapshot?.steps ?: 0) > 0)
            ) {
                WeekPlaceholder()
            }
        }
        item {
            MetricCard(
                title = "心率",
                value = (snapshot?.hrAvg ?: snapshot?.hrResting)?.toString() ?: "--",
                unit = "bpm",
                subtitle = heartRateSubtitle(snapshot),
                accent = MaterialTheme.colorScheme.error,
                hint = cardHint(
                    uiState,
                    hasValue = snapshot?.hrAvg != null || snapshot?.hrResting != null
                )
            ) {
                LinePlaceholder(accent = MaterialTheme.colorScheme.error)
            }
        }
        item {
            MetricCard(
                title = "睡眠",
                value = snapshot?.lastNightSleep?.let { formatHours(it.totalMin) } ?: "--",
                unit = "小时",
                subtitle = sleepSubtitle(snapshot?.lastNightSleep),
                accent = MaterialTheme.colorScheme.tertiary,
                hint = sleepCardHint(uiState, snapshot?.lastNightSleep)
            ) {
                SleepPhaseBar(snapshot?.lastNightSleep)
            }
        }
        item {
            MetricCard(
                title = "压力",
                value = snapshot?.stress?.toString() ?: "--",
                unit = "",
                subtitle = stressSubtitle(snapshot?.stress),
                accent = MaterialTheme.colorScheme.secondary,
                hint = cardHint(uiState, hasValue = snapshot?.stress != null)
            ) {
                StressBar(stress = snapshot?.stress, accent = MaterialTheme.colorScheme.secondary)
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            BodyMetricsCard(snapshot = snapshot)
        }
        if (uiState.gbConfigured) {
            item(span = { GridItemSpan(maxLineSpan) }) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.Center
                ) {
                    TextButton(onClick = onOpenTrend) {
                        Text("7 天趋势 →")
                    }
                }
            }
        }
    }
}

/** 数据源状态条：GB 未配置引导去设置；已配置显示来源与最近数据日期，可手动同步。 */
@Composable
private fun GbSourceBanner(
    uiState: HomeUiState,
    onSync: () -> Unit,
    onOpenSettings: () -> Unit
) {
    GlassCard {
        if (!uiState.gbConfigured) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = "健康数据来自手环（Gadgetbridge），尚未配置导出目录",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface,
                    modifier = Modifier.weight(1f)
                )
                Spacer(modifier = Modifier.width(8.dp))
                Button(onClick = onOpenSettings) {
                    Text("接入手环数据")
                }
            }
        } else {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "数据来自 Gadgetbridge · 最近数据 ${snapshotDateText(uiState.gbSnapshot)}",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    if (uiState.gbSyncing) {
                        Text(
                            text = "正在让手环同步并导出…",
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    } else {
                        uiState.gbSyncMessage?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.labelSmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
                if (uiState.gbSyncing) {
                    CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                } else {
                    TextButton(onClick = onSync) { Text("同步") }
                }
            }
        }
    }
}

/** 新鲜度条：快照不是今日数据时提示并支持点按同步。 */
@Composable
private fun StaleDataBar(uiState: HomeUiState, onSync: () -> Unit) {
    GlassCard(onClick = onSync) {
        Text(
            text = "手环数据：${snapshotDateText(uiState.gbSnapshot)}（未更新）· 点按同步" +
                if (uiState.dataAgeDays >= 3) " · 检查手环连接 / GB 自动导出" else "",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun GreetingSection() {
    val hour = LocalTime.now().hour
    val greeting = when {
        hour < 6 -> "夜深了"
        hour < 12 -> "早上好"
        hour < 14 -> "中午好"
        hour < 18 -> "下午好"
        else -> "晚上好"
    }
    val date = LocalDate.now().format(
        DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.CHINA)
    )

    Column {
        Text(
            text = greeting,
            style = MaterialTheme.typography.headlineLarge,
            color = MaterialTheme.colorScheme.onBackground
        )
        Spacer(modifier = Modifier.height(6.dp))
        Text(
            text = "$date · 天气 --",
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun MetricCard(
    title: String,
    value: String,
    unit: String,
    subtitle: String,
    accent: Color,
    hint: String?,
    placeholder: @Composable () -> Unit
) {
    GlassCard {
        Text(
            text = title,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.Bottom) {
            Text(
                text = value,
                style = MaterialTheme.typography.headlineLarge,
                color = MaterialTheme.colorScheme.onSurface
            )
            if (unit.isNotBlank()) {
                Spacer(modifier = Modifier.width(4.dp))
                Text(
                    text = unit,
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.padding(bottom = 4.dp)
                )
            }
        }
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = subtitle,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(12.dp))
        placeholder()
        if (hint != null) {
            Spacer(modifier = Modifier.height(10.dp))
            Text(
                text = hint,
                style = MaterialTheme.typography.labelSmall,
                color = accent.copy(alpha = 0.75f)
            )
        }
    }
}

private fun formatSteps(steps: Long): String =
    NumberFormat.getIntegerInstance(Locale.CHINA).format(steps)

private fun formatHours(minutes: Int): String =
    String.format(Locale.US, "%.1f", minutes / 60.0)

private fun formatClock(epochMillis: Long): String =
    Instant.ofEpochMilli(epochMillis).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("HH:mm"))

private fun snapshotDateText(snapshot: GbHealthSnapshot?): String {
    val day = snapshot?.dataDay ?: return "--"
    if (day <= 0) return "未知日期"
    return snapshot.dataDateText()
}

private fun cardHint(uiState: HomeUiState, hasValue: Boolean): String? = when {
    !uiState.gbConfigured -> "未接入手环数据"
    uiState.gbSyncing -> "同步中"
    uiState.gbSnapshot == null -> "等待首次同步"
    !uiState.isDataFresh -> "${snapshotDateText(uiState.gbSnapshot)} 数据"
    !hasValue -> "今日暂无数据"
    else -> null
}

/** 睡眠显示按醒来日前一晚归属：9 月 3 日醒来即显示为“9月2日晚睡眠”。 */
private fun sleepCardHint(uiState: HomeUiState, sleep: GbSleepSession?): String? = when {
    !uiState.gbConfigured -> "未接入手环数据"
    uiState.gbSyncing -> "同步中"
    uiState.gbSnapshot == null -> "等待首次同步"
    sleep == null -> if (!uiState.isDataFresh) "等待昨晚睡眠数据" else "昨晚暂无睡眠数据"
    else -> Instant.ofEpochMilli(sleep.endTs).atZone(ZoneId.systemDefault()).toLocalDate().minusDays(1)
        .let { "${it.monthValue}月${it.dayOfMonth}日晚睡眠" }
}
private fun heartRateSubtitle(snapshot: GbHealthSnapshot?): String {
    // 主值已是平均心率，副标题只列静息/最高，避免与均值重复
    if (snapshot == null) return "静息 -- · 最高 --"
    val parts = buildList {
        snapshot.hrResting?.let { add("静息 $it") }
        snapshot.hrMax?.takeIf { it > 0 }?.let { add("最高 $it") }
    }
    return if (parts.isEmpty()) "静息 -- · 最高 --" else parts.joinToString(" · ")
}

private fun sleepSubtitle(sleep: GbSleepSession?): String {
    if (sleep == null) return "时间段 --"
    return "${formatClock(sleep.startTs)}–${formatClock(sleep.endTs)} · " +
        "深 ${formatHours(sleep.deepMin)}h 浅 ${formatHours(sleep.lightMin)}h REM ${formatHours(sleep.remMin)}h"
}

private fun stressSubtitle(stress: Int?): String =
    stress?.let { stressLevel(it) } ?: "0–100 · 暂无数据"

private fun stressLevel(stress: Int): String = when {
    stress < 40 -> "轻松"
    stress < 60 -> "中等"
    stress < 80 -> "偏高"
    else -> "高"
}

private val weekDays = listOf("M", "T", "W", "T", "F", "S", "S")

@Composable
private fun WeekPlaceholder() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.Bottom
    ) {
        weekDays.forEach { day ->
            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                Box(
                    modifier = Modifier
                        .size(width = 9.dp, height = 22.dp)
                        .clip(RoundedCornerShape(3.dp))
                        .background(MaterialTheme.colorScheme.onSurface.copy(alpha = 0.10f))
                )
                Spacer(modifier = Modifier.height(3.dp))
                Text(
                    text = day,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.6f)
                )
            }
        }
    }
}

@Composable
private fun LinePlaceholder(accent: Color) {
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(32.dp)
    ) {
        drawLine(
            color = accent.copy(alpha = 0.35f),
            start = Offset(0f, size.height / 2f),
            end = Offset(size.width, size.height / 2f),
            strokeWidth = 2.dp.toPx(),
            cap = StrokeCap.Round
        )
    }
}

/** 深睡 / 浅睡 / REM / 清醒 的分段配色。 */
private val sleepPhaseColors = listOf(
    Color(0xFF3A5A8C),
    Color(0xFF7FA8D9),
    Color(0xFFE4A6B8),
    Color(0xFFB8BFC6)
)

/**
 * 睡眠阶段条：轨道是本地真实 0–24 时；夜间跨日时在两端续接。
 * GB 当前只给出各阶段总时长、没有阶段逐段的真实起止，故阶段内部按总时长顺排，
 * 但整个睡眠窗口严格使用 [GbSleepSession.startTs]/[GbSleepSession.endTs] 定位。
 */
@Composable
private fun SleepPhaseBar(sleep: GbSleepSession?) {
    val phases = sleep?.let { listOf(it.deepMin, it.lightMin, it.remMin, it.awakeMin) } ?: emptyList()
    val durationMs = sleep?.let { (it.endTs - it.startTs).takeIf { value -> value > 0L } }
    if (phases.sum() <= 0 || durationMs == null) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(4.dp)
        ) {
            sleepPhaseColors.take(3).forEach { color ->
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .height(12.dp)
                        .clip(RoundedCornerShape(4.dp))
                        .background(color.copy(alpha = 0.30f))
                )
            }
        }
        return
    }
    val zone = ZoneId.systemDefault()
    val dayStart = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
    val trackColor = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.12f)
    Column(modifier = Modifier.fillMaxWidth()) {
        Canvas(
            modifier = Modifier
                .fillMaxWidth()
                .height(12.dp)
        ) {
        val barHeight = 12.dp.toPx()
        val dayMs = 24 * 60 * 60 * 1000L
        drawRoundRect(
            color = trackColor,
            topLeft = Offset.Zero,
            size = androidx.compose.ui.geometry.Size(size.width, barHeight),
            cornerRadius = androidx.compose.ui.geometry.CornerRadius(4.dp.toPx())
        )
        fun drawWindow(fromMs: Long, toMs: Long, color: Color) {
            var cursor = fromMs
            while (cursor < toMs) {
                val offset = Math.floorMod(cursor - dayStart, dayMs)
                val chunk = minOf(toMs - cursor, dayMs - offset)
                val left = offset.toFloat() / dayMs * size.width
                val width = chunk.toFloat() / dayMs * size.width
                drawRect(
                    color = color.copy(alpha = 0.65f),
                    topLeft = Offset(left, 0f),
                    size = androidx.compose.ui.geometry.Size(width, barHeight)
                )
                cursor += chunk
            }
        }
        var cursor = sleep.startTs
        phases.forEachIndexed { index, minutes ->
            if (minutes <= 0) return@forEachIndexed
            // 阶段比例缩放到实际 start–end 窗口，处理总时长字段与时间差偶有不等的情况。
            val phaseDuration = (durationMs * minutes / phases.sum()).coerceAtLeast(1L)
            val end = minOf(cursor + phaseDuration, sleep.endTs)
            drawWindow(cursor, end, sleepPhaseColors[index])
            cursor = end
        }
        if (cursor < sleep.endTs) drawWindow(cursor, sleep.endTs, sleepPhaseColors.last())
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            listOf("0时", "12时", "24时").forEach { label ->
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.65f)
                )
            }
        }
    }
}

@Composable
private fun StressBar(stress: Int?, accent: Color) {
    val filled = ((stress ?: 0).coerceIn(0, 100)) / 100f
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .height(8.dp)
            .clip(RoundedCornerShape(4.dp))
    ) {
        if (filled > 0f) {
            Box(
                modifier = Modifier
                    .weight(filled)
                    .fillMaxHeight()
                    .background(accent.copy(alpha = 0.65f))
            )
        }
        Box(
            modifier = Modifier
                .weight((1f - filled).coerceAtLeast(0.01f))
                .fillMaxHeight()
                .background(accent.copy(alpha = 0.12f))
        )
    }
}

@Composable
private fun BodyMetricsCard(snapshot: GbHealthSnapshot?) {
    GlassCard {
        Text(
            text = "身体指标",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(12.dp))
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically
        ) {
            BodyMetric(
                modifier = Modifier.weight(1f),
                name = "血氧 %",
                value = snapshot?.spo2?.toString() ?: "--"
            )
            VerticalDivider(
                modifier = Modifier.height(32.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f)
            )
            BodyMetric(
                modifier = Modifier.weight(1f),
                name = "卡路里 kcal",
                value = snapshot?.calories?.toString() ?: "--"
            )
            VerticalDivider(
                modifier = Modifier.height(32.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f)
            )
            BodyMetric(
                modifier = Modifier.weight(1f),
                name = "最高心率 bpm",
                value = snapshot?.hrMax?.takeIf { it > 0 }?.toString() ?: "--"
            )
            VerticalDivider(
                modifier = Modifier.height(32.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f)
            )
            BodyMetric(
                modifier = Modifier.weight(1f),
                name = "昨晚睡眠 h",
                value = snapshot?.lastNightSleep?.let { formatHours(it.totalMin) } ?: "--"
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "数据来自 Gadgetbridge · 仅存本机",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.primary.copy(alpha = 0.75f)
        )
    }
}

@Composable
private fun BodyMetric(
    modifier: Modifier = Modifier,
    name: String,
    value: String
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally
    ) {
        Text(
            text = value,
            style = MaterialTheme.typography.titleMedium,
            color = MaterialTheme.colorScheme.onSurface
        )
        Spacer(modifier = Modifier.height(2.dp))
        Text(
            text = name,
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}
