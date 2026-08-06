package com.scheduleplan.ui.screens.search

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
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import com.scheduleplan.domain.model.Plan
import com.scheduleplan.domain.model.PlanStatus
import com.scheduleplan.domain.model.Priority
import com.scheduleplan.domain.model.Tag
import com.scheduleplan.ui.components.MorandiTextField
import com.scheduleplan.ui.screens.plan.PlanCard
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun SearchScreen(
    onNavigateBack: () -> Unit,
    onPlanClick: (Long) -> Unit,
    viewModel: SearchViewModel = hiltViewModel()
) {
    val uiState by viewModel.uiState.collectAsState()
    var now by remember { mutableStateOf(LocalDateTime.now()) }

    val filterTags = remember(uiState.plans) {
        uiState.plans.flatMap { it.tags }.distinctBy { it.id }
    }
    val visiblePlans = remember(
        uiState.plans,
        uiState.query,
        uiState.filterPriority,
        uiState.filterStatus,
        uiState.filterTagId
    ) {
        filterPlans(
            plans = uiState.plans,
            query = uiState.query,
            priority = uiState.filterPriority,
            status = uiState.filterStatus,
            tagId = uiState.filterTagId
        )
    }

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("搜索计划") },
                navigationIcon = {
                    IconButton(onClick = onNavigateBack) {
                        Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "返回")
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.primaryContainer,
                    titleContentColor = MaterialTheme.colorScheme.onPrimaryContainer
                )
            )
        }
    ) { padding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
        ) {
            MorandiTextField(
                value = uiState.query,
                onValueChange = { viewModel.updateQuery(it) },
                placeholder = "搜索计划标题",
                leadingIcon = {
                    Icon(
                        Icons.Default.Search,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                trailingIcon = {
                    if (uiState.query.isNotEmpty()) {
                        IconButton(onClick = { viewModel.updateQuery("") }) {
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
                    .padding(horizontal = 16.dp, vertical = 8.dp)
            )

            SearchFilterRow(
                priority = uiState.filterPriority,
                status = uiState.filterStatus,
                tags = filterTags,
                tagId = uiState.filterTagId,
                onTogglePriority = { viewModel.togglePriority(it) },
                onToggleStatus = { viewModel.toggleStatus(it) },
                onToggleTag = { viewModel.toggleTag(it) },
                onClear = { viewModel.clearFilters() }
            )

            if (uiState.error != null) {
                Box(
                    modifier = Modifier.fillMaxSize(),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = uiState.error ?: "未知错误",
                        color = MaterialTheme.colorScheme.error
                    )
                }
            } else if (visiblePlans.isEmpty()) {
                Column(
                    modifier = Modifier.fillMaxSize(),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.Center
                ) {
                    Text(
                        text = if (uiState.query.isBlank() &&
                            uiState.filterPriority == null &&
                            uiState.filterStatus == null &&
                            uiState.filterTagId == null
                        ) {
                            "输入关键词或选择筛选条件开始搜索"
                        } else {
                            "没有匹配的计划"
                        },
                        style = MaterialTheme.typography.titleMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                    if (uiState.query.isNotBlank() ||
                        uiState.filterPriority != null ||
                        uiState.filterStatus != null ||
                        uiState.filterTagId != null
                    ) {
                        Spacer(modifier = Modifier.height(8.dp))
                        TextButton(onClick = { viewModel.clearFilters() }) {
                            Text("清除筛选")
                        }
                    }
                }
            } else {
                LazyColumn(
                    modifier = Modifier.fillMaxSize(),
                    contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 24.dp)
                ) {
                    visiblePlans
                        .groupBy { it.startTime?.toLocalDate() ?: LocalDate.MIN }
                        .toSortedMap(compareByDescending { it })
                        .forEach { (date, datePlans) ->
                            item(key = "date_header_$date") {
                                Text(
                                    text = if (date == LocalDate.MIN) {
                                        "未设置时间"
                                    } else {
                                        date.format(searchDayFormatter)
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
                                    onClick = { onPlanClick(plan.id) },
                                    onCompleteToggle = { viewModel.toggleComplete(plan) },
                                    onDelete = { viewModel.deletePlan(plan.id) },
                                    modifier = Modifier.fillMaxWidth()
                                )
                                Spacer(modifier = Modifier.height(12.dp))
                            }
                        }
                }
            }
        }
    }
}

@Composable
private fun SearchFilterRow(
    priority: Priority?,
    status: PlanStatus?,
    tags: List<Tag>,
    tagId: Long?,
    onTogglePriority: (Priority?) -> Unit,
    onToggleStatus: (PlanStatus?) -> Unit,
    onToggleTag: (Long?) -> Unit,
    onClear: () -> Unit
) {
    var priorityExpanded by remember { mutableStateOf(false) }
    var statusExpanded by remember { mutableStateOf(false) }
    var tagExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 16.dp),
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

        TextButton(onClick = onClear) {
            Text("清除")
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

private val searchDayFormatter = DateTimeFormatter.ofPattern("M月d日 EEEE", Locale.CHINESE)
