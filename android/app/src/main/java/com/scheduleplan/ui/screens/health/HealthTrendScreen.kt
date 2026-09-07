package com.scheduleplan.ui.screens.health

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.drawText
import androidx.compose.ui.text.rememberTextMeasurer
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.scheduleplan.data.local.entity.GbHealthDailyEntity
import com.scheduleplan.data.health.GbActivitySample
import com.scheduleplan.data.health.validRestingHeartRate
import com.scheduleplan.ui.components.GlassCard
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/** 健康趋势页：GB 每日聚合的近 8 天自绘图表（无图表库依赖）。 */
@Composable
fun HealthTrendScreen(
    onBack: () -> Unit,
    viewModel: HealthTrendViewModel = hiltViewModel()
) {
    val days by viewModel.days.collectAsState()
    val configured by viewModel.configured.collectAsState()
    val refreshing by viewModel.refreshing.collectAsState()
    val todaySamples by viewModel.todaySamples.collectAsState()

    Column(
        modifier = Modifier
            .fillMaxSize()
            .statusBarsPadding()
            .padding(horizontal = 16.dp)
            .verticalScroll(rememberScrollState())
    ) {
        Spacer(modifier = Modifier.height(8.dp))
        Row(verticalAlignment = Alignment.CenterVertically) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
            }
            Text(
                text = "健康趋势",
                style = MaterialTheme.typography.titleLarge,
                color = MaterialTheme.colorScheme.onBackground
            )
            Spacer(modifier = Modifier.weight(1f))
            if (refreshing) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
            } else {
                TextButton(onClick = viewModel::refresh) { Text("同步") }
            }
        }
        Spacer(modifier = Modifier.height(8.dp))

        when {
            !configured -> GlassCard {
                Text(
                    text = "先到「主页工具 → 健康同步」选择 Gadgetbridge 导出目录，即可回填最近 8 天数据",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurface
                )
            }
            days.isEmpty() && todaySamples.isEmpty() -> GlassCard {
                Column {
                    Text(
                        text = "暂无历史数据",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "在健康同步页触发手环同步与导出，再返回刷新",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            }
            else -> TrendContent(days = days, todaySamples = todaySamples)
        }

        Spacer(modifier = Modifier.height(12.dp))
        Text(
            text = "数据来自 Gadgetbridge · 仅存本机",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
        Spacer(modifier = Modifier.height(24.dp))
    }
}

private enum class TrendMetric(val label: String) {
    STEPS("步数"),
    SLEEP("睡眠"),
    RESTING_HR("静息心率"),
    TODAY("今日曲线")
}

@Composable
private fun TrendContent(days: List<GbHealthDailyEntity>, todaySamples: List<GbActivitySample>) {
    val sorted = days.sortedBy { it.epochDay }
    val today = LocalDate.now().toEpochDay()
    val labels = sorted.map {
        if (it.epochDay == today) "今" else LocalDate.ofEpochDay(it.epochDay).dayOfMonth.toString()
    }

    var metric by remember { mutableStateOf(TrendMetric.TODAY) }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TrendMetric.entries.forEach { m ->
            FilterChip(
                selected = metric == m,
                onClick = { metric = m },
                label = { Text(m.label) }
            )
        }
    }
    Spacer(modifier = Modifier.height(12.dp))

    GlassCard {
        when (metric) {
            TrendMetric.STEPS -> {
                TrendSummary(sorted) { "${it.steps.takeIf { steps -> steps > 0 } ?: "--"} 步" }
                TrendBarChart(
                    values = sorted.map { it.steps.takeIf { s -> s > 0 }?.toFloat() },
                    labels = labels,
                    barColor = MaterialTheme.colorScheme.primary
                ) { if (it >= 10000f) "${"%.1f".format(it / 1000f)}w".replace(".0w", "w") else "${it.toInt()}" }
            }
            TrendMetric.SLEEP -> {
                TrendBarChart(
                    values = sorted.map { it.sleepTotalMin?.takeIf { s -> s > 0 }?.div(60f) },
                    labels = labels,
                    barColor = MaterialTheme.colorScheme.tertiary
                ) { "${"%.1f".format(it)}h" }
            }
            TrendMetric.RESTING_HR -> {
                TrendSummary(sorted) { "${validRestingHeartRate(it.hrResting) ?: "--"} bpm" }
                TrendLineChart(
                    values = sorted.map { validRestingHeartRate(it.hrResting)?.toFloat() },
                    labels = labels,
                    lineColor = MaterialTheme.colorScheme.error
                )
            }
            TrendMetric.TODAY -> TodayCurveContent(todaySamples)
        }
    }
}

private enum class TodayMetric(val label: String, val unit: String) {
    HEART_RATE("心率", "bpm"),
    SPO2("血氧", "%"),
    STRESS("压力", "")
}

@Composable
private fun TodayCurveContent(samples: List<GbActivitySample>) {
    var metric by remember { mutableStateOf(TodayMetric.HEART_RATE) }
    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
        TodayMetric.entries.forEach { m ->
            FilterChip(
                selected = metric == m,
                onClick = { metric = m },
                label = { Text(m.label) }
            )
        }
    }
    Spacer(modifier = Modifier.height(10.dp))
    val points = samples.map { sample ->
        val value = when (metric) {
            TodayMetric.HEART_RATE -> sample.heartRate
            TodayMetric.SPO2 -> sample.spo2
            TodayMetric.STRESS -> sample.stress
        }
        sample.timestampMs to value?.toFloat()
    }
    val validPoints = points.mapNotNull { (timestamp, value) -> value?.let { timestamp to it } }
    val latest = validPoints.lastOrNull()
    Text(
        text = if (latest == null) {
            "今天暂无${metric.label}采样"
        } else {
            "今日 ${validPoints.size} 个采样点 · 最近 ${formatTime(latest.first)} ${latest.second.toInt()}${metric.unit}"
        },
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(modifier = Modifier.height(10.dp))
    TodayLineChart(
        points = points,
        metric = metric,
        lineColor = when (metric) {
            TodayMetric.HEART_RATE -> MaterialTheme.colorScheme.error
            TodayMetric.SPO2 -> MaterialTheme.colorScheme.primary
            TodayMetric.STRESS -> MaterialTheme.colorScheme.secondary
        }
    )
}

/** 图表上方的最新一天摘要。 */
@Composable
private fun TrendSummary(days: List<GbHealthDailyEntity>, format: (GbHealthDailyEntity) -> String) {
    val latest = days.maxByOrNull { it.epochDay } ?: return
    Text(
        text = "最近一天（${LocalDate.ofEpochDay(latest.epochDay).monthValue}月${LocalDate.ofEpochDay(latest.epochDay).dayOfMonth}日）：${format(latest)}",
        style = MaterialTheme.typography.labelMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant
    )
    Spacer(modifier = Modifier.height(10.dp))
}

private fun formatHours(minutes: Int?): String =
    minutes?.let { "%.1f".format(it / 60f) } ?: "--"

/** 柱状图：柱体 + 柱顶数值 + 底部日期标签；空值画基线小点。 */
@Composable
private fun TrendBarChart(
    values: List<Float?>,
    labels: List<String>,
    barColor: Color,
    valueFormatter: (Float) -> String
) {
    val textMeasurer = rememberTextMeasurer()
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(200.dp)
    ) {
        val count = values.size.coerceAtLeast(1)
        val slot = size.width / count
        val barWidth = slot * 0.5f
        val labelStrip = 30f
        val valueStrip = 26f
        val chartHeight = size.height - labelStrip - valueStrip
        val chartTop = valueStrip
        val baselineY = chartTop + chartHeight
        val maxV = values.filterNotNull().maxOrNull()?.takeIf { it > 0f } ?: 1f

        drawLine(
            color = labelColor.copy(alpha = 0.25f),
            start = Offset(0f, baselineY),
            end = Offset(size.width, baselineY),
            strokeWidth = 1.dp.toPx()
        )
        values.forEachIndexed { i, v ->
            val cx = slot * i + slot / 2f
            if (v != null && v > 0f) {
                val h = (v / maxV) * chartHeight
                drawRoundRect(
                    color = barColor.copy(alpha = 0.75f),
                    topLeft = Offset(cx - barWidth / 2f, baselineY - h),
                    size = Size(barWidth, h),
                    cornerRadius = CornerRadius(5.dp.toPx())
                )
                drawLabel(
                    textMeasurer, valueFormatter(v),
                    TextStyle(fontSize = 10.sp, color = labelColor),
                    cx, baselineY - h - 6f
                )
            } else {
                drawCircle(
                    color = labelColor.copy(alpha = 0.35f),
                    radius = 2.dp.toPx(),
                    center = Offset(cx, baselineY - 4f)
                )
            }
            drawLabel(
                textMeasurer, labels[i],
                TextStyle(fontSize = 10.sp, color = labelColor),
                cx, size.height - labelStrip + 8f
            )
        }
    }
}

/** 折线图：非空点连线（空值断开），底部日期标签。 */
@Composable
private fun TrendLineChart(
    values: List<Float?>,
    labels: List<String>,
    lineColor: Color
) {
    val textMeasurer = rememberTextMeasurer()
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(200.dp)
    ) {
        val count = values.size.coerceAtLeast(1)
        val slot = size.width / count
        val labelStrip = 30f
        val chartHeight = size.height - labelStrip
        val baselineY = chartHeight

        drawLine(
            color = labelColor.copy(alpha = 0.25f),
            start = Offset(0f, baselineY),
            end = Offset(size.width, baselineY),
            strokeWidth = 1.dp.toPx()
        )
        labels.forEachIndexed { i, label ->
            val cx = slot * i + slot / 2f
            drawLabel(
                textMeasurer, label,
                TextStyle(fontSize = 10.sp, color = labelColor),
                cx, size.height - labelStrip + 8f
            )
        }

        val nonNull = values.filterNotNull()
        if (nonNull.isEmpty()) {
            drawLabel(
                textMeasurer, "暂无数据",
                TextStyle(fontSize = 12.sp, color = labelColor),
                size.width / 2f, chartHeight / 2f
            )
            return@Canvas
        }
        val minV = minOf(nonNull.min(), 50f) - 5f
        val maxV = maxOf(nonNull.max(), minV + 10f) + 5f
        fun yOf(v: Float) = chartHeight - ((v - minV) / (maxV - minV)) * (chartHeight - 40f)

        val points = values.mapIndexed { i, v ->
            if (v != null) Offset(slot * i + slot / 2f, yOf(v)) else null
        }
        points.forEachIndexed { i, p ->
            if (p != null) {
                drawCircle(color = lineColor, radius = 3.dp.toPx(), center = p)
                val next = points.getOrNull(i + 1)
                if (next != null) {
                    drawLine(
                        color = lineColor.copy(alpha = 0.7f),
                        start = p,
                        end = next,
                        strokeWidth = 2.dp.toPx(),
                        cap = StrokeCap.Round
                    )
                }
            }
        }
    }
}

/** 当日折线：横轴固定为本地 0–24 时，采样点按真实时间定位。 */
@Composable
private fun TodayLineChart(
    points: List<Pair<Long, Float?>>,
    metric: TodayMetric,
    lineColor: Color
) {
    val textMeasurer = rememberTextMeasurer()
    val labelColor = MaterialTheme.colorScheme.onSurfaceVariant
    val zone = ZoneId.systemDefault()
    val dayStart = LocalDate.now(zone).atStartOfDay(zone).toInstant().toEpochMilli()
    Canvas(
        modifier = Modifier
            .fillMaxWidth()
            .height(220.dp)
    ) {
        val labelStrip = 30f
        val chartTop = 8f
        val chartBottom = size.height - labelStrip
        val chartHeight = chartBottom - chartTop
        fun xOf(timestampMs: Long) =
            ((timestampMs - dayStart).toFloat() / (24f * 60f * 60f * 1000f)).coerceIn(0f, 1f) * size.width

        listOf(0, 6, 12, 18, 24).forEach { hour ->
            val x = size.width * hour / 24f
            drawLine(
                color = labelColor.copy(alpha = 0.14f),
                start = Offset(x, chartTop),
                end = Offset(x, chartBottom),
                strokeWidth = 1.dp.toPx()
            )
            drawLabel(
                textMeasurer, "${hour}时",
                TextStyle(fontSize = 10.sp, color = labelColor),
                x, chartBottom + 8f
            )
        }
        drawLine(
            color = labelColor.copy(alpha = 0.25f),
            start = Offset(0f, chartBottom),
            end = Offset(size.width, chartBottom),
            strokeWidth = 1.dp.toPx()
        )
        if (points.none { it.second != null }) {
            drawLabel(
                textMeasurer, "暂无数据",
                TextStyle(fontSize = 12.sp, color = labelColor),
                size.width / 2f, chartTop + chartHeight / 2f
            )
            return@Canvas
        }
        val values = points.mapNotNull { it.second }
        val rawMin = values.min()
        val rawMax = values.max()
        val minV: Float
        val maxV: Float
        when (metric) {
            TodayMetric.HEART_RATE -> {
                minV = minOf(rawMin, 50f) - 5f
                maxV = maxOf(rawMax, minV + 10f) + 5f
            }
            TodayMetric.SPO2 -> {
                minV = minOf(rawMin, 90f) - 1f
                maxV = maxOf(rawMax, minV + 3f) + 1f
            }
            TodayMetric.STRESS -> {
                minV = 0f
                maxV = maxOf(rawMax, 20f).coerceAtMost(100f)
            }
        }
        fun yOf(value: Float) = chartBottom - ((value - minV) / (maxV - minV)) * (chartHeight - 20f) - 10f
        val offsets = points.map { (timestamp, value) -> value?.let { Offset(xOf(timestamp), yOf(it)) } }
        offsets.zipWithNext().forEach { (from, to) ->
            if (from == null || to == null) return@forEach
            drawLine(
                color = lineColor.copy(alpha = 0.7f),
                start = from,
                end = to,
                strokeWidth = 2.dp.toPx(),
                cap = StrokeCap.Round
            )
        }
        offsets.filterNotNull().forEach { point -> drawCircle(color = lineColor, radius = 2.5.dp.toPx(), center = point) }
        drawLabel(
            textMeasurer, "${rawMax.toInt()}",
            TextStyle(fontSize = 10.sp, color = labelColor),
            size.width - 14.dp.toPx(), chartTop
        )
        drawLabel(
            textMeasurer, "${rawMin.toInt()}",
            TextStyle(fontSize = 10.sp, color = labelColor),
            size.width - 14.dp.toPx(), chartBottom - 18.dp.toPx()
        )
    }
}

private fun formatTime(timestampMs: Long): String =
    Instant.ofEpochMilli(timestampMs).atZone(ZoneId.systemDefault())
        .format(DateTimeFormatter.ofPattern("HH:mm"))

/** 在画布 (centerX, topY) 处水平居中绘制一段文字。 */
private fun androidx.compose.ui.graphics.drawscope.DrawScope.drawLabel(
    textMeasurer: androidx.compose.ui.text.TextMeasurer,
    text: String,
    style: TextStyle,
    centerX: Float,
    topY: Float
) {
    val measured = textMeasurer.measure(text, style)
    drawText(
        textLayoutResult = measured,
        topLeft = Offset(centerX - measured.size.width / 2f, topY)
    )
}
