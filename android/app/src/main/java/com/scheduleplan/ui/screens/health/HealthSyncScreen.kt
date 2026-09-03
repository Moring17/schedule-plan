package com.scheduleplan.ui.screens.health

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scheduleplan.ui.screens.partner.CardSurface
import com.scheduleplan.ui.screens.partner.PageHint
import com.scheduleplan.ui.screens.partner.SectionTitle
import com.scheduleplan.ui.shell.FullscreenScaffold

@Composable
fun HealthSyncScreen(
    onBack: () -> Unit,
    viewModel: HealthSyncViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val gbState by viewModel.gbState.collectAsStateWithLifecycle()
    val folderPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocumentTree()) { uri ->
        uri?.let(viewModel::setFolder)
    }

    FullscreenScaffold(title = "健康同步", onBack = onBack) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { SectionTitle("Gadgetbridge 数据源") }
            item {
                CardSurface(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = if (state.installed) "已检测到 Gadgetbridge" else "未检测到 Gadgetbridge",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                            color = if (state.installed) {
                                MaterialTheme.colorScheme.primary
                            } else {
                                MaterialTheme.colorScheme.error
                            }
                        )
                        Text(
                            text = if (gbState.exportTreeUri.isBlank()) "尚未选择导出目录" else "导出目录已配置",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant
                        )
                        gbState.snapshot?.let { snapshot ->
                            Text(
                                text = "最近数据：${snapshot.dataDateText()}" +
                                    (if (snapshot.steps > 0) " · ${snapshot.steps} 步" else "") +
                                    (snapshot.lastNightSleep?.let { " · 睡眠 ${it.totalMin / 60}小时${it.totalMin % 60}分" } ?: ""),
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Button(
                                onClick = { folderPicker.launch(null) },
                                enabled = !state.busy
                            ) {
                                Text(if (gbState.exportTreeUri.isBlank()) "选择导出目录" else "更换目录")
                            }
                            Spacer(Modifier.width(8.dp))
                            Button(
                                onClick = viewModel::syncNow,
                                enabled = !state.busy && gbState.exportTreeUri.isNotBlank()
                            ) {
                                if (state.busy) {
                                    CircularProgressIndicator(
                                        modifier = Modifier.width(18.dp),
                                        strokeWidth = 2.dp
                                    )
                                    Spacer(Modifier.width(6.dp))
                                }
                                Text(if (state.busy) "同步中" else "立即同步")
                            }
                        }
                        state.message?.let {
                            Text(
                                text = it,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant
                            )
                        }
                    }
                }
            }
            item { SectionTitle("接入指引") }
            item {
                CardSurface(modifier = Modifier.fillMaxWidth()) {
                    Column(
                        modifier = Modifier.padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        PageHint("1. 在 Gadgetbridge 中完成手环绑定。小米 / 红米设备通常需要先从小米运动健康获取配对 token。")
                        PageHint("2. 打开 Gadgetbridge：设置 → 开发者选项 → Intent API，启用同步与导出。")
                        PageHint("3. 在 Gadgetbridge 自动导出中选择一个目录，再在本页选择同一个目录。")
                        PageHint("4. 之后可在本页手动同步；导出完成广播也会自动更新 App 内的健康数据。")
                        Text(
                            text = "健康数据只从手机本地导出数据库读取，不上传到计划后端。",
                            style = MaterialTheme.typography.bodyMedium,
                            color = MaterialTheme.colorScheme.primary
                        )
                    }
                }
            }
        }
    }
}
