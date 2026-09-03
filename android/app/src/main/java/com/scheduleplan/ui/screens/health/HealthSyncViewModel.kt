package com.scheduleplan.ui.screens.health

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.health.GadgetbridgeImporter
import com.scheduleplan.data.health.GbHealthPreferences
import com.scheduleplan.data.health.GbIntents
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import javax.inject.Inject
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

data class HealthSyncUiState(
    val installed: Boolean = false,
    val busy: Boolean = false,
    val message: String? = null
)

@HiltViewModel
class HealthSyncViewModel @Inject constructor(
    private val importer: GadgetbridgeImporter,
    private val preferences: GbHealthPreferences,
    @ApplicationContext private val appContext: Context
) : ViewModel() {
    private val _uiState = MutableStateFlow(HealthSyncUiState())
    val uiState: StateFlow<HealthSyncUiState> = _uiState.asStateFlow()
    val gbState: StateFlow<GbHealthPreferences.GbState> = preferences.state.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        GbHealthPreferences.GbState()
    )

    init {
        _uiState.update { it.copy(installed = isGadgetbridgeInstalled()) }
    }

    fun setFolder(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                appContext.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
                preferences.setExportTreeUri(uri.toString())
            }.onSuccess {
                _uiState.update { it.copy(message = "导出目录已保存") }
            }.onFailure { error ->
                _uiState.update { it.copy(message = "目录选择失败：${error.message}") }
            }
        }
    }

    fun syncNow() {
        if (_uiState.value.busy || gbState.value.exportTreeUri.isBlank()) return
        viewModelScope.launch {
            _uiState.update { it.copy(busy = true, message = null) }
            importer.sendSyncAndExportIntents()
            delay(4_000)
            val message = runCatching {
                val snapshot = importer.refresh()
                    ?: throw IllegalStateException("目录里没找到导出的数据库")
                "已读取：${snapshot.dataDateText()}，步数 ${snapshot.steps}" +
                    (snapshot.lastNightSleep?.let { sleep ->
                        "，睡眠 ${sleep.totalMin / 60}小时${sleep.totalMin % 60}分"
                    } ?: "")
            }.getOrElse { it.message ?: "同步失败" }
            _uiState.update { it.copy(busy = false, message = message) }
        }
    }

    private fun isGadgetbridgeInstalled(): Boolean = GbIntents.GB_PACKAGES.any { packageName ->
        runCatching { appContext.packageManager.getPackageInfo(packageName, 0) }.isSuccess
    }
}
