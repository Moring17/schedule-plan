package com.scheduleplan.ui.screens.home

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.grid.GridCells
import androidx.compose.foundation.lazy.grid.GridItemSpan
import androidx.compose.foundation.lazy.grid.LazyVerticalGrid
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Button
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.VerticalDivider
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.scheduleplan.ui.components.GlassCard
import java.time.LocalDate
import java.time.LocalTime
import java.time.format.DateTimeFormatter
import java.text.NumberFormat
import java.util.Locale

@Composable
fun HomeScreen(
    viewModel: HomeViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()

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
            HealthConnectBanner(
                uiState = uiState,
                viewModel = viewModel
            )
        }
        item {
            MetricCard(
                title = "步数",
                value = uiState.steps?.let(::formatSteps) ?: "--",
                unit = "步",
                subtitle = uiState.distanceMeters?.let {
                    "距离 ${formatDistance(it)} km"
                } ?: "距离 -- km",
                accent = MaterialTheme.colorScheme.primary,
                hint = when {
                    uiState.healthLoading -> "读取中"
                    !uiState.hasPermission -> "等待授权"
                    uiState.healthError -> "读取失败"
                    uiState.steps == null && uiState.distanceMeters == null -> "今日暂无数据"
                    else -> null
                }
            ) {
                WeekPlaceholder()
            }
        }
        item {
            MetricCard(
                title = "心率",
                value = "--",
                unit = "bpm",
                subtitle = "当日范围 --",
                accent = MaterialTheme.colorScheme.error,
                hint = "等待 M7 接入"
            ) {
                LinePlaceholder(accent = MaterialTheme.colorScheme.error)
            }
        }
        item {
            MetricCard(
                title = "睡眠",
                value = "--",
                unit = "小时",
                subtitle = "时间段 --",
                accent = MaterialTheme.colorScheme.tertiary,
                hint = "等待 M7 接入"
            ) {
                PhasePlaceholder()
            }
        }
        item {
            MetricCard(
                title = "生理周期",
                value = "--",
                unit = "天",
                subtitle = "下次预计 --",
                accent = MaterialTheme.colorScheme.secondary,
                hint = "等待 M7 接入"
            ) {
                RingPlaceholder()
            }
        }
        item(span = { GridItemSpan(maxLineSpan) }) {
            BodyMetricsCard()
        }
    }
}

@Composable
private fun HealthConnectBanner(
    uiState: HomeUiState,
    viewModel: HomeViewModel
) {
    when {
        !uiState.available -> {
            GlassCard {
                Text(
                    text = "当前设备未安装 Health Connect，健康数据暂不可用",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant
                )
            }
        }
        uiState.checking -> Unit
        uiState.hasPermission -> {
            GlassCard {
                Text(
                    text = "Health Connect 已授权",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.primary
                )
            }
        }
        else -> {
            val contract = viewModel.permissionContract
            if (contract != null) {
                val launcher = rememberLauncherForActivityResult(contract) { granted ->
                    viewModel.onPermissionResult(granted)
                }
                GlassCard {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "健康数据未授权（步数/心率/睡眠）",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.onSurface,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        Button(
                            onClick = { launcher.launch(viewModel.permissionRequest) }
                        ) {
                            Text("去授权")
                        }
                    }
                }
            }
        }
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
            Spacer(modifier = Modifier.width(4.dp))
            Text(
                text = unit,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(bottom = 4.dp)
            )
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

private fun formatDistance(meters: Double): String =
    String.format(Locale.US, "%.2f", meters / 1000.0)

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

private val phaseColors = listOf(
    Color(0xFF3A5A8C),
    Color(0xFF7FA8D9),
    Color(0xFFE4A6B8)
)

@Composable
private fun PhasePlaceholder() {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        phaseColors.forEach { color ->
            Box(
                modifier = Modifier
                    .weight(1f)
                    .height(12.dp)
                    .clip(RoundedCornerShape(4.dp))
                    .background(color.copy(alpha = 0.30f))
            )
        }
    }
}

@Composable
private fun RingPlaceholder() {
    Box(
        modifier = Modifier
            .size(46.dp)
            .clip(CircleShape)
            .border(
                width = 4.dp,
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.20f),
                shape = CircleShape
            ),
        contentAlignment = Alignment.Center
    ) {
        Text(
            text = "--",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.5f)
        )
    }
}

@Composable
private fun BodyMetricsCard() {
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
                value = "--"
            )
            VerticalDivider(
                modifier = Modifier.height(32.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f)
            )
            BodyMetric(
                modifier = Modifier.weight(1f),
                name = "HRV ms",
                value = "--"
            )
            VerticalDivider(
                modifier = Modifier.height(32.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f)
            )
            BodyMetric(
                modifier = Modifier.weight(1f),
                name = "体温 °C",
                value = "--"
            )
            VerticalDivider(
                modifier = Modifier.height(32.dp),
                color = MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.15f)
            )
            BodyMetric(
                modifier = Modifier.weight(1f),
                name = "体重 kg",
                value = "--"
            )
        }
        Spacer(modifier = Modifier.height(10.dp))
        Text(
            text = "等待 M7 接入",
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
