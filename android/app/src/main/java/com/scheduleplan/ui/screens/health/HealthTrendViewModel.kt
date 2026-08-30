package com.scheduleplan.ui.screens.health

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.health.GadgetbridgeImporter
import com.scheduleplan.data.health.GbHealthPreferences
import com.scheduleplan.data.local.dao.GbHealthDailyDao
import com.scheduleplan.data.local.entity.GbHealthDailyEntity
import dagger.hilt.android.lifecycle.HiltViewModel
import javax.inject.Inject
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class HealthTrendViewModel @Inject constructor(
    dailyDao: GbHealthDailyDao,
    private val gbImporter: GadgetbridgeImporter,
    gbPreferences: GbHealthPreferences
) : ViewModel() {

    val days: StateFlow<List<GbHealthDailyEntity>> =
        dailyDao.observeRecent(GadgetbridgeImporter.HISTORY_DAYS)
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val configured: StateFlow<Boolean> =
        gbPreferences.state.map { it.exportTreeUri.isNotBlank() }
            .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), true)

    private val _refreshing = MutableStateFlow(false)
    val refreshing: StateFlow<Boolean> = _refreshing.asStateFlow()

    init {
        // 两段式：Room 缓存即时显示，进页同时重读导出目录刷新（失败保持缓存）
        refresh()
    }

    fun refresh() {
        if (_refreshing.value) return
        viewModelScope.launch {
            _refreshing.value = true
            runCatching { gbImporter.refresh() }
            _refreshing.value = false
        }
    }
}
