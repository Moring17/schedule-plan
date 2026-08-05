package com.scheduleplan.ui.screens.plan

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyListState
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Label
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.text.style.TextDecoration
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import kotlinx.coroutines.delay
import com.scheduleplan.ui.components.GlassCard
import com.scheduleplan.data.sync.SyncState
import com.scheduleplan.data.sync.SyncStatus
import com.scheduleplan.domain.model.Plan
import com.scheduleplan.domain.model.PlanStatus
import com.scheduleplan.domain.model.Priority
import com.scheduleplan.domain.model.Tag
import com.scheduleplan.domain.model.displayStatus
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.YearMonth
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun PlanListScreen(
    onNavigateToDetail: (Long) -> Unit,
    onNavigateToCreate: () -> Unit,
    onNavigateToTags: () -> Unit,
    viewModel: PlanListViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    // 每分钟刷新一次“当前时间”，驱动待开始 → 进行中的自动切换
    var now by remember { mutableStateOf(LocalDateTime.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(60_000)
            now = LocalDateTime.now()
        }
    }

    Column(
        modifier = Modifier.fillMaxSize()
    ) {
        PlanHeader(
            syncState = uiState.syncState,
            onSync = { viewModel.loadPlans() },
            onManageTags = onNavigateToTags
        )
        SyncStatusBar(syncState = uiState.syncState)
        ViewModeSelector(
            selected = uiState.viewMode,
            onSelect = { viewModel.selectViewMode(it) }
        )
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            when (uiState.viewMode) {
                PlanViewMode.DATE -> DateView(
                    month = uiState.selectedMonth,
                    selectedDate = uiState.selectedDate,
                    monthPlans = uiState.monthPlans,
                    dayPlans = uiState.dayPlans,
                    allPlans = uiState.plans,
                    onSelectMonth = { viewModel.selectMonth(it) },
                    onCurrentMonth = { viewModel.currentMonth() },
                    onSelectDate = { viewModel.selectDateWithMonth(it) },
                    now = now,
                    onPlanClick = onNavigateToDetail,
                    onCompleteToggle = { viewModel.toggleComplete(it) },
                    onDelete = { viewModel.deletePlan(it) }
                )
                PlanViewMode.LIST -> {
                    val visiblePlans = remember(
                        uiState.plans,
                        uiState.searchQuery,
                        uiState.filterPriority,
                        uiState.filterStatus,
                        uiState.filterTagId
                    ) {
                        filterPlans(
                            plans = uiState.plans,
                            query = uiState.searchQuery,
                            priority = uiState.filterPriority,
                            status = uiState.filterStatus,
                            tagId = uiState.filterTagId
                        )
                    }
                    val filterTags = remember(uiState.plans) {
                        uiState.plans.flatMap { it.tags }.distinctBy { it.id }
                    }

                    Column(modifier = Modifier.fillMaxSize()) {
                        SearchFilterSection(
                            query = uiState.searchQuery,
                            priority = uiState.filterPriority,
                            status = uiState.filterStatus,
                            tags = filterTags,
                            tagId = uiState.filterTagId,
                            onQueryChange = { viewModel.updateSearchQuery(it) },
                            onTogglePriority = { viewModel.toggleFilterPriority(it) },
                            onToggleStatus = { viewModel.toggleFilterStatus(it) },
                            onToggleTag = { viewModel.toggleFilterTag(it) },
                            onClearFilters = { viewModel.clearFilters() }
                        )
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f)
                        ) {
                            when {
                                uiState.isLoading -> {
                                    CircularProgressIndicator(
                                        modifier = Modifier.align(Alignment.Center)
                                    )
                                }
                                uiState.error != null && uiState.plans.isEmpty() -> {
                                    Column(
                                        modifier = Modifier.align(Alignment.Center),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = uiState.error ?: "未知错误",
                                            color = MaterialTheme.colorScheme.error
                                        )
                                        Spacer(modifier = Modifier.height(12.dp))
                                        Button(onClick = { viewModel.loadPlans() }) {
                                            Text("重试")
                                        }
                                    }
                                }
                                uiState.plans.isEmpty() -> {
                                    Column(
                                        modifier = Modifier.align(Alignment.Center),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = "还没有计划",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        Text(
                                            text = "点击右下角 + 创建第一个计划",
                                            style = MaterialTheme.typography.bodyMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                    }
                                }
                                visiblePlans.isEmpty() -> {
                                    Column(
                                        modifier = Modifier.align(Alignment.Center),
                                        horizontalAlignment = Alignment.CenterHorizontally
                                    ) {
                                        Text(
                                            text = "没有匹配的计划",
                                            style = MaterialTheme.typography.titleMedium,
                                            color = MaterialTheme.colorScheme.onSurfaceVariant
                                        )
                                        Spacer(modifier = Modifier.height(8.dp))
                                        TextButton(onClick = { viewModel.clearFilters() }) {
                                            Text("清除筛选")
                                        }
                                    }
                                }
                                else -> {
                                    LazyColumn(
                                        modifier = Modifier.fillMaxSize(),
                                        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 96.dp)
                                    ) {
                                        // 按日期分组：日期标题 + 该日计划，组间用小间距分隔
                                        visiblePlans
                                            .groupBy { it.startTime?.toLocalDate() ?: LocalDate.MIN }
                                            .toSortedMap(compareBy { it })
                                            .forEach { (date, datePlans) ->
                                                item(key = "date_header_$date") {
                                                    Text(
                                                        text = if (date == LocalDate.MIN) {
                                                            "未设置时间"
                                                        } else {
                                                            date.format(dayTitleFormatter)
                                                        },
                                                        style = MaterialTheme.typography.labelMedium,
                                                        color = MaterialTheme.colorScheme.primary,
                                                        modifier = Modifier.padding(
                                                            start = 4.dp,
                                                            top = 8.dp,
                                                            bottom = 6.dp
                                                        )
                                                    )
                                                }
                                                items(datePlans, key = { it.id }) { plan ->
                                                    PlanCard(
                                                        plan = plan,
                                                        now = now,
                                                        onClick = { onNavigateToDetail(plan.id) },
                                                        onCompleteToggle = { viewModel.toggleComplete(plan) },
                                                        onDelete = { viewModel.deletePlan(plan.id) }
                                                    )
                                                    Spacer(modifier = Modifier.height(12.dp))
                                                }
                                            }
                                    }
                                }
                            }
                        }
                    }
                }
            }

            FloatingActionButton(
                onClick = onNavigateToCreate,
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(20.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = "创建计划")
            }
        }
    }
}

@Composable
private fun PlanHeader(
    syncState: SyncState,
    onSync: () -> Unit,
    onManageTags: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 4.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = "计划",
            style = MaterialTheme.typography.headlineMedium,
            color = MaterialTheme.colorScheme.onBackground,
            modifier = Modifier.weight(1f)
        )
        IconButton(onClick = onSync) {
            if (syncState.status == SyncStatus.SYNCING) {
                CircularProgressIndicator(
                    modifier = Modifier.size(20.dp),
                    strokeWidth = 2.dp,
                    color = MaterialTheme.colorScheme.primary
                )
            } else {
                Icon(
                    Icons.Default.Refresh,
                    contentDescription = "同步",
                    tint = MaterialTheme.colorScheme.primary
                )
            }
        }
        IconButton(onClick = onManageTags) {
            Icon(
                Icons.AutoMirrored.Filled.Label,
                contentDescription = "标签管理",
                tint = MaterialTheme.colorScheme.primary
            )
        }
    }
}

@Composable
fun PlanCard(
    plan: Plan,
    now: LocalDateTime,
    onClick: () -> Unit,
    onCompleteToggle: () -> Unit,
    onDelete: () -> Unit,
    showTimeColumn: Boolean = true,
    modifier: Modifier = Modifier
) {
    val displayStatus = plan.displayStatus(now)
    val completed = displayStatus == PlanStatus.COMPLETED

    GlassCard(
        modifier = modifier.fillMaxWidth(),
        onClick = onClick
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .height(IntrinsicSize.Max),
            verticalAlignment = Alignment.Top
        ) {
            if (showTimeColumn) {
                // 左列：莫兰迪灰背景占满整列，内含时间 + 状态圆点 + 状态胶囊
                Column(
                    modifier = Modifier
                        .width(52.dp)
                        .fillMaxHeight()
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.55f)
                        )
                        .padding(top = 8.dp, bottom = 8.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = plan.startTime?.format(timeFormatter) ?: "--:--",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .background(planStatusColor(displayStatus), CircleShape)
                    )
                    Spacer(modifier = Modifier.weight(1f))
                    StatusBadge(displayStatus)
                }
                Spacer(modifier = Modifier.width(12.dp))
            }

            // 中间主体：标题行 + 时间戳 + 状态胶囊 + 描述 + 标签
            Column(modifier = Modifier.weight(1f)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = plan.title,
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                        color = if (completed) {
                            MaterialTheme.colorScheme.onSurfaceVariant.copy(alpha = 0.7f)
                        } else {
                            MaterialTheme.colorScheme.onSurface
                        },
                        textDecoration = if (completed) TextDecoration.LineThrough else null,
                        modifier = Modifier.weight(1f, fill = false)
                    )
                    Spacer(modifier = Modifier.width(6.dp))
                    PriorityBadge(plan.priority)
                }

                Spacer(modifier = Modifier.height(4.dp))

                // 完整时间戳
                plan.startTime?.let { time ->
                    Text(
                        text = formatDateTime(time),
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }

                Spacer(modifier = Modifier.height(4.dp))

                if (plan.description.isNotBlank()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = plan.description,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                if (plan.tags.isNotEmpty()) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(horizontalArrangement = Arrangement.spacedBy(6.dp)) {
                        plan.tags.take(4).forEach { tag ->
                            TagChip(tag.name, tag.color)
                        }
                    }
                }
            }

            // 右侧操作区：完成按钮 + 删除，垂直排布
            Spacer(modifier = Modifier.width(12.dp))
            Column(
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(8.dp)
            ) {
                CompleteButton(
                    completed = completed,
                    onClick = onCompleteToggle
                )
                IconButton(onClick = onDelete, modifier = Modifier.size(28.dp)) {
                    Icon(
                        Icons.Default.Delete,
                        contentDescription = "删除",
                        modifier = Modifier.size(16.dp),
                        tint = MaterialTheme.colorScheme.error
                    )
                }
            }
        }
    }
}

/** 完成确认按钮：未完成空心圆，完成态实心主色 + 白色勾。 */
@Composable
private fun CompleteButton(
    completed: Boolean,
    onClick: () -> Unit
) {
    Box(
        modifier = Modifier
            .size(26.dp)
            .clip(CircleShape)
            .background(
                if (completed) {
                    MaterialTheme.colorScheme.primary
                } else {
                    Color.Transparent
                }
            )
            .border(
                width = 1.5.dp,
                color = if (completed) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.outline.copy(alpha = 0.6f)
                },
                shape = CircleShape
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        if (completed) {
            Icon(
                Icons.Filled.Check,
                contentDescription = "取消完成",
                tint = MaterialTheme.colorScheme.onPrimary,
                modifier = Modifier.size(14.dp)
            )
        }
    }
}

/** 状态圆点颜色：待开始灰、进行中青蓝、已完成主色绿、已取消红。 */
@Composable
private fun planStatusColor(status: PlanStatus): Color = when (status) {
    PlanStatus.PENDING -> MaterialTheme.colorScheme.outline
    PlanStatus.IN_PROGRESS -> MaterialTheme.colorScheme.tertiary
    PlanStatus.COMPLETED -> MaterialTheme.colorScheme.primary
    PlanStatus.CANCELLED -> MaterialTheme.colorScheme.error
}

@Composable
fun PriorityBadge(priority: Priority) {
    val color = when (priority) {
        Priority.HIGH -> MaterialTheme.colorScheme.error
        Priority.MEDIUM -> MaterialTheme.colorScheme.tertiary
        Priority.LOW -> MaterialTheme.colorScheme.outline
    }
    Row(verticalAlignment = Alignment.CenterVertically) {
        androidx.compose.material3.Surface(
            shape = MaterialTheme.shapes.extraSmall,
            color = color.copy(alpha = 0.12f)
        ) {
            Text(
                text = priority.label,
                modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
                style = MaterialTheme.typography.labelSmall,
                color = color
            )
        }
    }
}

@Composable
fun StatusBadge(status: PlanStatus) {
    val color = when (status) {
        PlanStatus.COMPLETED -> MaterialTheme.colorScheme.primary
        PlanStatus.IN_PROGRESS -> MaterialTheme.colorScheme.tertiary
        PlanStatus.PENDING -> MaterialTheme.colorScheme.outline
        PlanStatus.CANCELLED -> MaterialTheme.colorScheme.error
    }
    androidx.compose.material3.Surface(
        shape = MaterialTheme.shapes.extraSmall,
        color = color.copy(alpha = 0.12f)
    ) {
        Text(
            text = status.label,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = color
        )
    }
}

@Composable
fun TagChip(name: String, colorHex: String) {
    val color = try {
        androidx.compose.ui.graphics.Color(android.graphics.Color.parseColor(colorHex))
    } catch (_: Exception) {
        MaterialTheme.colorScheme.primary
    }
    androidx.compose.material3.Surface(
        shape = MaterialTheme.shapes.small,
        color = color.copy(alpha = 0.15f)
    ) {
        Text(
            text = name,
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 2.dp),
            style = MaterialTheme.typography.labelSmall,
            color = color
        )
    }
}

private val dateTimeFormatter = DateTimeFormatter.ofPattern("MM/dd HH:mm")

private fun formatDateTime(dateTime: LocalDateTime): String =
    dateTime.format(dateTimeFormatter)

@Composable
private fun SyncStatusBar(syncState: SyncState) {
    val (text, statusColor) = when (syncState.status) {
        SyncStatus.SYNCING -> "正在同步..." to MaterialTheme.colorScheme.primary
        SyncStatus.SUCCESS -> {
            val time = syncState.lastSyncAt?.format(syncTimeFormatter) ?: ""
            "已同步 $time" to MaterialTheme.colorScheme.primary
        }
        SyncStatus.OFFLINE -> "离线，显示本地数据" to MaterialTheme.colorScheme.error
        SyncStatus.FAILED -> "同步失败" to MaterialTheme.colorScheme.error
    }

    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
        shape = RoundedCornerShape(50),
        color = statusColor.copy(alpha = 0.10f)
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            if (syncState.status == SyncStatus.SYNCING) {
                CircularProgressIndicator(
                    modifier = Modifier.size(12.dp),
                    strokeWidth = 2.dp,
                    color = statusColor
                )
            } else {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .background(statusColor, CircleShape)
                )
            }
            Text(
                text = text,
                style = MaterialTheme.typography.bodySmall,
                color = statusColor
            )
        }
    }
}

private val syncTimeFormatter = DateTimeFormatter.ofPattern("MM/dd HH:mm")

/** 日 / 月 / 列表 分段切换：选中实心胶囊，未选中镂空。 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun ViewModeSelector(
    selected: PlanViewMode,
    onSelect: (PlanViewMode) -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        PlanViewMode.entries.forEach { mode ->
            val isSelected = mode == selected
            Surface(
                onClick = { onSelect(mode) },
                shape = RoundedCornerShape(50),
                color = if (isSelected) {
                    MaterialTheme.colorScheme.primary
                } else {
                    Color.Transparent
                },
                border = if (isSelected) {
                    null
                } else {
                    BorderStroke(1.dp, MaterialTheme.colorScheme.outline.copy(alpha = 0.5f))
                },
                modifier = Modifier.weight(1f)
            ) {
                Text(
                    text = mode.label,
                    style = MaterialTheme.typography.labelMedium,
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.onPrimary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 8.dp)
                )
            }
        }
    }
}

/** 时间轴行：左侧时间 + 时间点 + 计划卡片。 */
@Composable
private fun DayPlanRow(
    plan: Plan,
    now: LocalDateTime,
    onClick: () -> Unit,
    onCompleteToggle: (Plan) -> Unit,
    onDelete: () -> Unit
) {
    Row(modifier = Modifier.fillMaxWidth()) {
        Text(
            text = plan.startTime?.format(timeFormatter) ?: "--:--",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            textAlign = TextAlign.End,
            modifier = Modifier
                .width(52.dp)
                .padding(top = 24.dp)
        )
        Spacer(modifier = Modifier.width(10.dp))
        Box(
            modifier = Modifier
                .padding(top = 26.dp)
                .size(8.dp)
                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.5f), CircleShape)
        )
        Spacer(modifier = Modifier.width(10.dp))
        PlanCard(
            plan = plan,
            now = now,
            onClick = onClick,
            onCompleteToggle = { onCompleteToggle(plan) },
            onDelete = onDelete,
            showTimeColumn = false,
            modifier = Modifier.weight(1f)
        )
    }
}

/** 日期视图：左侧年月滚动导航 + 日历网格 + 选中日期时间轴。 */
@Composable
private fun DateView(
    month: YearMonth,
    selectedDate: LocalDate,
    monthPlans: List<Plan>,
    dayPlans: List<Plan>,
    allPlans: List<Plan>,
    onSelectMonth: (YearMonth) -> Unit,
    onCurrentMonth: () -> Unit,
    onSelectDate: (LocalDate) -> Unit,
    now: LocalDateTime,
    onPlanClick: (Long) -> Unit,
    onCompleteToggle: (Plan) -> Unit,
    onDelete: (Long) -> Unit
) {
    val markedDates = remember(monthPlans) {
        monthPlans.mapNotNull { it.startTime?.toLocalDate() }.toSet()
    }
    val today = LocalDate.now()
    val yearMonths = remember(allPlans) { buildYearMonths(allPlans) }
    val railListState = rememberLazyListState()
    val selectedIndex = remember(month, yearMonths) {
        yearMonths.indexOf(month).coerceAtLeast(0)
    }

    // 选中月份变化时，自动滚动左侧导航栏让选中项可见
    LaunchedEffect(selectedIndex) {
        railListState.animateScrollToItem(selectedIndex)
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Box(modifier = Modifier.fillMaxWidth()) {
            var calendarHeightPx by remember { mutableStateOf(0) }
            // 左侧年月滚动导航：年份分组标题 + 月份子项
            YearMonthRail(
                yearMonths = yearMonths,
                selected = month,
                listState = railListState,
                onSelect = onSelectMonth,
                modifier = Modifier
                    .width(86.dp)
                    .height(
                        if (calendarHeightPx > 0) {
                            with(LocalDensity.current) { calendarHeightPx.toDp() }
                        } else {
                            0.dp
                        }
                    )
            )

            // 右侧主区域：月份标题 + 日历网格
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 86.dp)
                    .onSizeChanged { calendarHeightPx = it.height }
            ) {
                // 月份标题 + 回到本月
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(top = 4.dp),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        text = month.format(monthTitleFormatter),
                        style = MaterialTheme.typography.titleMedium
                    )
                    if (month != YearMonth.now()) {
                        TextButton(onClick = onCurrentMonth) {
                            Text("回到本月")
                        }
                    }
                }

                // 星期表头：周一到周日
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    weekDayLabels.forEach { label ->
                        Text(
                            text = label,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            textAlign = TextAlign.Center,
                            modifier = Modifier.weight(1f)
                        )
                    }
                }

                // 6 行 x 7 列日历网格
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 8.dp),
                    verticalArrangement = Arrangement.spacedBy(4.dp)
                ) {
                    monthGridDates(month).chunked(7).forEach { week ->
                        Row(modifier = Modifier.fillMaxWidth()) {
                            week.forEach { date ->
                                DayCell(
                                    date = date,
                                    isCurrentMonth = YearMonth.from(date) == month,
                                    isToday = date == today,
                                    isSelected = date == selectedDate,
                                    hasPlan = date in markedDates,
                                    onClick = { onSelectDate(date) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }

        // 选中日期时间轴
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(1.dp)
                .background(MaterialTheme.colorScheme.outline.copy(alpha = 0.25f))
        )
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .weight(1f)
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(start = 20.dp, end = 16.dp, top = 8.dp, bottom = 4.dp),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Text(
                    text = selectedDate.format(dayTitleFormatter),
                    style = MaterialTheme.typography.titleMedium
                )
                if (selectedDate == today) {
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = "今天",
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary
                    )
                }
            }
            if (dayPlans.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = "这一天没有计划",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 16.dp)
                ) {
                    items(dayPlans, key = { it.id }) { plan ->
                        DayPlanRow(
                            plan = plan,
                            now = now,
                            onClick = { onPlanClick(plan.id) },
                            onCompleteToggle = { onCompleteToggle(plan) },
                            onDelete = { onDelete(plan.id) }
                        )
                    }
                }
            }
        }
    }
}

/** 年月导航栏：年-月两级嵌套，选中月份主色高亮，惯性滚动。 */
@Composable
private fun YearMonthRail(
    yearMonths: List<YearMonth>,
    selected: YearMonth,
    listState: LazyListState,
    onSelect: (YearMonth) -> Unit,
    modifier: Modifier = Modifier
) {
    LazyColumn(
        state = listState,
        modifier = Modifier
            .then(modifier)
            .padding(top = 8.dp, bottom = 32.dp)
    ) {
        yearMonths.groupBy { it.year }.forEach { (year, months) ->
            item(key = "year_$year") {
                Text(
                    text = "${year}年",
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 6.dp)
                )
            }
            items(months, key = { it.toString() }) { ym ->
                val isSelected = ym == selected
                Text(
                    text = "${ym.monthValue}月",
                    style = if (isSelected) {
                        MaterialTheme.typography.titleSmall
                    } else {
                        MaterialTheme.typography.bodySmall
                    },
                    color = if (isSelected) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.onSurfaceVariant
                    },
                    textAlign = TextAlign.Center,
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 6.dp, vertical = 2.dp)
                        .clip(RoundedCornerShape(10.dp))
                        .background(
                            if (isSelected) {
                                MaterialTheme.colorScheme.primary.copy(alpha = 0.15f)
                            } else {
                                Color.Transparent
                            }
                        )
                        .clickable { onSelect(ym) }
                        .padding(vertical = 5.dp)
                )
            }
        }
    }
}

/** 生成连续的年月列表：最早计划年/当前年 -3 到 最晚计划年/当前年 +5。 */
private fun buildYearMonths(allPlans: List<Plan>): List<YearMonth> {
    val now = YearMonth.now()
    val planYears = allPlans.mapNotNull { it.startTime?.year }
    val minYear = (planYears.minOrNull() ?: now.year) - 3
    val maxYear = (planYears.maxOrNull() ?: now.year) + 5
    val from = minOf(minYear, now.year - 3)
    val to = maxOf(maxYear, now.year + 5)
    return (from..to).flatMap { year ->
        (1..12).map { month -> YearMonth.of(year, month) }
    }
}

/** 日历单格：日期数字 + 计划标记圆点，今天描边、选中主色填充、非当月置灰。 */
@Composable
private fun DayCell(
    date: LocalDate,
    isCurrentMonth: Boolean,
    isToday: Boolean,
    isSelected: Boolean,
    hasPlan: Boolean,
    onClick: () -> Unit,
    modifier: Modifier
) {
    val background = when {
        isSelected && isToday -> MaterialTheme.colorScheme.primary
        isSelected -> MaterialTheme.colorScheme.primary.copy(alpha = 0.35f)
        isToday -> MaterialTheme.colorScheme.primary.copy(alpha = 0.16f)
        else -> Color.Transparent
    }
    val textColor = when {
        isSelected && isToday -> MaterialTheme.colorScheme.onPrimary
        isSelected -> MaterialTheme.colorScheme.primary
        isToday -> MaterialTheme.colorScheme.primary
        !isCurrentMonth -> MaterialTheme.colorScheme.outline.copy(alpha = 0.5f)
        else -> MaterialTheme.colorScheme.onSurface
    }
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .padding(3.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(background)
            .border(
                width = if (isToday) 1.5.dp else 0.dp,
                color = MaterialTheme.colorScheme.primary,
                shape = RoundedCornerShape(12.dp)
            )
            .clickable(onClick = onClick),
        contentAlignment = Alignment.Center
    ) {
        Column(
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center
        ) {
            Text(
                text = date.dayOfMonth.toString(),
                style = MaterialTheme.typography.labelMedium,
                color = textColor
            )
            Spacer(modifier = Modifier.height(2.dp))
            Box(
                modifier = Modifier
                    .size(5.dp)
                    .background(
                        if (hasPlan) {
                            MaterialTheme.colorScheme.primary
                        } else {
                            Color.Transparent
                        },
                        CircleShape
                    )
            )
        }
    }
}

/** 以周一开头的 6 周日期序列（含上月末/下月初，用于补齐网格）。 */
private fun monthGridDates(month: YearMonth): List<LocalDate> {
    val firstDay = month.atDay(1)
    val start = firstDay.minusDays((firstDay.dayOfWeek.value - 1).toLong())
    return (0 until 42).map { start.plusDays(it.toLong()) }
}

private val weekDayLabels = listOf("一", "二", "三", "四", "五", "六", "日")

private val dayTitleFormatter = DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.CHINESE)

private val monthTitleFormatter = DateTimeFormatter.ofPattern("yyyy年M月")

private val timeFormatter = DateTimeFormatter.ofPattern("HH:mm")

/** 搜索框 + 优先级/状态/标签筛选入口。 */
@Composable
private fun SearchFilterSection(
    query: String,
    priority: Priority?,
    status: PlanStatus?,
    tags: List<Tag>,
    tagId: Long?,
    onQueryChange: (String) -> Unit,
    onTogglePriority: (Priority?) -> Unit,
    onToggleStatus: (PlanStatus?) -> Unit,
    onToggleTag: (Long?) -> Unit,
    onClearFilters: () -> Unit
) {
    var priorityExpanded by remember { mutableStateOf(false) }
    var statusExpanded by remember { mutableStateOf(false) }
    var tagExpanded by remember { mutableStateOf(false) }

    Column {
        OutlinedTextField(
            value = query,
            onValueChange = onQueryChange,
            placeholder = { Text("搜索计划标题") },
            leadingIcon = {
                Icon(
                    Icons.Default.Search,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.onSurfaceVariant
                )
            },
            trailingIcon = {
                if (query.isNotEmpty()) {
                    IconButton(onClick = { onQueryChange("") }) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "清除搜索",
                            tint = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                    }
                }
            },
            singleLine = true,
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 4.dp)
        )

        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 2.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box {
                FilterChip(
                    selected = priority != null,
                    onClick = { priorityExpanded = true },
                    label = { Text(priority?.label ?: "优先级") }
                )
                DropdownMenu(
                    expanded = priorityExpanded,
                    onDismissRequest = { priorityExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("全部") },
                        onClick = {
                            onTogglePriority(null)
                            priorityExpanded = false
                        }
                    )
                    Priority.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.label) },
                            onClick = {
                                onTogglePriority(option)
                                priorityExpanded = false
                            }
                        )
                    }
                }
            }

            Box {
                FilterChip(
                    selected = status != null,
                    onClick = { statusExpanded = true },
                    label = { Text(status?.label ?: "状态") }
                )
                DropdownMenu(
                    expanded = statusExpanded,
                    onDismissRequest = { statusExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("全部") },
                        onClick = {
                            onToggleStatus(null)
                            statusExpanded = false
                        }
                    )
                    PlanStatus.entries.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.label) },
                            onClick = {
                                onToggleStatus(option)
                                statusExpanded = false
                            }
                        )
                    }
                }
            }

            Box {
                val selectedTag = tags.firstOrNull { it.id == tagId }
                FilterChip(
                    selected = tagId != null,
                    onClick = { tagExpanded = true },
                    label = { Text(selectedTag?.name ?: "标签") }
                )
                DropdownMenu(
                    expanded = tagExpanded,
                    onDismissRequest = { tagExpanded = false }
                ) {
                    DropdownMenuItem(
                        text = { Text("全部") },
                        onClick = {
                            onToggleTag(null)
                            tagExpanded = false
                        }
                    )
                    tags.forEach { option ->
                        DropdownMenuItem(
                            text = { Text(option.name) },
                            onClick = {
                                onToggleTag(option.id)
                                tagExpanded = false
                            }
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.weight(1f))

            TextButton(onClick = onClearFilters) {
                Text("清除")
            }
        }
    }
}

/** 组合筛选：标题关键词 + 优先级 + 状态 + 标签，条件同时生效。 */
private fun filterPlans(
    plans: List<Plan>,
    query: String,
    priority: Priority?,
    status: PlanStatus?,
    tagId: Long?
): List<Plan> {
    val keyword = query.trim()
    return plans.filter { plan ->
        (keyword.isEmpty() || plan.title.contains(keyword, ignoreCase = true)) &&
            (priority == null || plan.priority == priority) &&
            (status == null || plan.status == status) &&
            (tagId == null || plan.tags.any { it.id == tagId })
    }
}
