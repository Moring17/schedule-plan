package com.scheduleplan.ui.screens.home

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.health.GadgetbridgeImporter
import com.scheduleplan.data.health.GbHealthPreferences
import com.scheduleplan.data.health.GbHealthSnapshot
import dagger.hilt.android.lifecycle.HiltViewModel
import java.time.LocalDate
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

/** Home 健康区状态：唯一数据源为 Gadgetbridge 快照（HC 通道已排除，决策见 docs/相关方案/健康页完善方案.md §2）。 */
data class HomeUiState(
    val gbConfigured: Boolean = false,
    val gbSnapshot: GbHealthSnapshot? = null,
    val gbLastImportAt: Long = 0L,
    val gbSyncing: Boolean = false,
    val gbSyncMessage: String? = null
) {
    /** 快照是否为今日数据（dataDay <= 0 视为未知，按旧数据处理）。 */
    val isDataFresh: Boolean
        get() {
            val day = gbSnapshot?.dataDay ?: return false
            return day > 0 && day == LocalDate.now().toEpochDay()
        }

    /** 距快照数据日的天数（今天 = 0；dataDay 无效视为极旧）。 */
    val dataAgeDays: Int
        get() {
            val day = gbSnapshot?.dataDay ?: return Int.MAX_VALUE
            if (day <= 0) return Int.MAX_VALUE
            return (LocalDate.now().toEpochDay() - day).toInt().coerceAtLeast(0)
        }
}

@HiltViewModel
class HomeViewModel @Inject constructor(
    private val gbPreferences: GbHealthPreferences,
    private val gbImporter: GadgetbridgeImporter
) : ViewModel() {

    private val _uiState = MutableStateFlow(HomeUiState())
    val uiState: StateFlow<HomeUiState> = _uiState.asStateFlow()

    init {
        // 收集 DataStore：GB 导出成功广播 → GbExportReceiver 重读快照 → 卡片自动刷新
        viewModelScope.launch {
            gbPreferences.state.collect { s ->
                _uiState.value = _uiState.value.copy(
                    gbConfigured = s.exportTreeUri.isNotBlank(),
                    gbSnapshot = s.snapshot,
                    gbLastImportAt = s.lastImportAt
                )
            }
        }
    }

    /** 广播让 GB 立即同步手环并导出，稍等后本地重读（与设置页 syncGb 同款模式）。 */
    fun syncFromBand() {
        if (_uiState.value.gbSyncing || !_uiState.value.gbConfigured) return
        viewModelScope.launch {
            _uiState.value = _uiState.value.copy(gbSyncing = true, gbSyncMessage = null)
            gbImporter.sendSyncAndExportIntents()
            delay(4000)
            val message = runCatching {
                val snapshot = gbImporter.refresh()
                    ?: throw IllegalStateException("目录里没找到导出的数据库")
                if (snapshot.dataDay == LocalDate.now().toEpochDay()) {
                    "已同步到今日数据"
                } else {
                    "已读取，手环最新数据为 ${snapshot.dataDateText()}"
                }
            }.getOrElse { e -> e.message ?: "同步失败" }
            _uiState.value = _uiState.value.copy(gbSyncing = false, gbSyncMessage = message)
        }
    }
}
