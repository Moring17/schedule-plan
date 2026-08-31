package com.scheduleplan.ui.screens.settings

import android.content.Context
import android.content.Intent
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.health.GadgetbridgeImporter
import com.scheduleplan.data.health.GbHealthPreferences
import com.scheduleplan.data.prefs.AiDirectPreferences
import com.scheduleplan.data.prefs.AiDirectSettings
import com.scheduleplan.data.prefs.AvatarFrame
import com.scheduleplan.data.prefs.ThemeMode
import com.scheduleplan.data.prefs.ThemePalette
import com.scheduleplan.data.prefs.ThemePreferences
import com.scheduleplan.data.prefs.ThemeSettings
import com.scheduleplan.data.prefs.ThemeStyle
import com.scheduleplan.data.prefs.ThinkingStyle
import com.scheduleplan.data.repository.AiFeaturesRepository
import com.scheduleplan.data.repository.PlanRepository
import com.scheduleplan.data.sync.SyncState
import com.scheduleplan.data.sync.SyncStatus
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.File
import javax.inject.Inject

data class SettingsUiState(
    val loading: Boolean = true,
    val heartbeatOn: Boolean = true,
    val pushOn: Boolean = true,
    val count: Int = 0,
    val max: Int = 2,
    val lastAt: String? = null,
    val provider: String? = null,
    val topicConfigured: Boolean = false,
    val topic: String? = null,
    val testResult: String? = null,
    val pushTestResult: String? = null,
    val syncState: SyncState = SyncState(),
    val syncing: Boolean = false,
    val directKeyDraft: String = "",
    val directModelDraft: String = AiDirectSettings.DEFAULT_MODEL,
    val directSaved: Boolean = false,
    val gbInstalled: Boolean = false,
    val gbBusy: Boolean = false,
    val gbMessage: String? = null,
    val fontSaved: Boolean = false,
    val error: String? = null
)

@HiltViewModel
class SettingsViewModel @Inject constructor(
    private val aiFeaturesRepository: AiFeaturesRepository,
    private val planRepository: PlanRepository,
    private val themePreferences: ThemePreferences,
    private val aiDirectPreferences: AiDirectPreferences,
    private val gadgetbridgeImporter: GadgetbridgeImporter,
    private val gbHealthPreferences: GbHealthPreferences,
    @ApplicationContext private val appContext: Context
) : ViewModel() {

    private val _uiState = MutableStateFlow(SettingsUiState())
    val uiState: StateFlow<SettingsUiState> = _uiState.asStateFlow()

    val themeSettings: StateFlow<ThemeSettings> = themePreferences.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), ThemeSettings())

    val directSettings: StateFlow<AiDirectSettings> = aiDirectPreferences.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), AiDirectSettings())

    val gbState: StateFlow<GbHealthPreferences.GbState> = gbHealthPreferences.state
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), GbHealthPreferences.GbState())

    init {
        load()
        viewModelScope.launch {
            _uiState.update { it.copy(gbInstalled = isGadgetbridgeInstalled()) }
        }
        viewModelScope.launch {
            // 首次把已存的 Key/模型灌入草稿
            aiDirectPreferences.settings.collect { s ->
                _uiState.update { st ->
                    if (st.directKeyDraft.isEmpty() && st.directModelDraft == AiDirectSettings.DEFAULT_MODEL) {
                        st.copy(directKeyDraft = s.apiKey, directModelDraft = s.model)
                    } else {
                        st
                    }
                }
            }
        }
    }

    fun load() {
        viewModelScope.launch {
            _uiState.update { it.copy(loading = true) }
            runCatching { aiFeaturesRepository.getHeartbeatStatus() to planRepository.getSyncState() }
                .onSuccess { (st, sync) ->
                    _uiState.update {
                        it.copy(
                            loading = false,
                            heartbeatOn = st?.on ?: true,
                            pushOn = st?.pushOn ?: true,
                            count = st?.count ?: 0,
                            max = st?.max ?: 2,
                            lastAt = st?.lastAt,
                            provider = st?.provider,
                            topicConfigured = st?.topicConfigured ?: false,
                            topic = st?.topic,
                            syncState = sync,
                            error = null
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update { it.copy(loading = false, error = e.message) }
                }
        }
    }

    fun syncNow() {
        viewModelScope.launch {
            _uiState.update {
                it.copy(
                    syncing = true,
                    syncState = SyncState(
                        status = SyncStatus.SYNCING,
                        lastSyncAt = it.syncState.lastSyncAt
                    )
                )
            }
            val result = planRepository.syncFromServer()
            _uiState.update {
                it.copy(
                    syncing = false,
                    syncState = planRepository.getSyncState(),
                    error = if (result.success) null else "无法连接服务器，显示本地数据"
                )
            }
        }
    }

    fun setHeartbeat(on: Boolean) {
        viewModelScope.launch {
            runCatching { aiFeaturesRepository.setHeartbeat(on) }
                .onFailure { e -> _uiState.update { it.copy(error = e.message) } }
            load()
        }
    }

    fun setPush(on: Boolean) {
        val heartbeatOn = _uiState.value.heartbeatOn
        viewModelScope.launch {
            runCatching { aiFeaturesRepository.setHeartbeat(heartbeatOn, on) }
                .onFailure { e -> _uiState.update { it.copy(error = e.message) } }
            load()
        }
    }

    fun testHeartbeat() {
        viewModelScope.launch {
            runCatching { aiFeaturesRepository.triggerHeartbeat() }
                .onSuccess { r ->
                    _uiState.update {
                        it.copy(
                            testResult = if (r?.ok == true) {
                                "已唤醒，今晚第 ${r.count} 次"
                            } else {
                                r?.reason ?: "未执行"
                            }
                        )
                    }
                }
                .onFailure { e -> _uiState.update { it.copy(error = e.message) } }
            load()
        }
    }

    fun testPush() {
        viewModelScope.launch {
            _uiState.update { it.copy(pushTestResult = "发送中…") }
            runCatching { aiFeaturesRepository.testPush() }
                .onSuccess { r ->
                    _uiState.update {
                        it.copy(
                            pushTestResult = when {
                                r?.delivered == true -> "测试推送已发出，看下 ntfy App 收到没"
                                r?.provider == "none" -> "通道未配置，服务端只落库"
                                else -> "发送失败，检查服务端日志与网络"
                            }
                        )
                    }
                }
                .onFailure { e ->
                    _uiState.update { it.copy(pushTestResult = null, error = e.message) }
                }
        }
    }

    fun setThemeStyle(style: ThemeStyle) {
        viewModelScope.launch { themePreferences.setStyle(style) }
    }

    fun setThemeMode(mode: ThemeMode) {
        viewModelScope.launch { themePreferences.setMode(mode) }
    }

    fun setPalette(palette: ThemePalette) {
        viewModelScope.launch { themePreferences.setPalette(palette) }
    }

    fun setBubbleOpacity(value: Float) {
        viewModelScope.launch { themePreferences.setBubbleOpacity(value) }
    }

    fun setThinkingStyle(style: ThinkingStyle) {
        viewModelScope.launch { themePreferences.setThinkingStyle(style) }
    }

    fun setAvatarFrame(frame: AvatarFrame) {
        viewModelScope.launch { themePreferences.setAvatarFrame(frame) }
    }

    /** SAF 选中的字体拷进私有目录，注册为主题字体。 */
    fun importFont(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val dir = File(appContext.filesDir, "fonts").apply { mkdirs() }
                val dst = File(dir, "custom_font.ttf")
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    dst.outputStream().use { output -> input.copyTo(output) }
                } ?: throw IllegalStateException("读不到所选文件")
                themePreferences.setCustomFontPath(dst.absolutePath)
            }.onSuccess {
                _uiState.update { it.copy(fontSaved = true) }
            }.onFailure { e ->
                _uiState.update { it.copy(error = "字体导入失败：${e.message}") }
            }
        }
    }

    fun clearFont() {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                themePreferences.setCustomFontPath("")
                File(File(appContext.filesDir, "fonts"), "custom_font.ttf").delete()
            }
            _uiState.update { it.copy(fontSaved = false) }
        }
    }

    fun setGbFolder(uri: Uri) {
        viewModelScope.launch {
            runCatching {
                // 持久化读权限，重启后仍可读取
                appContext.contentResolver.takePersistableUriPermission(
                    uri,
                    Intent.FLAG_GRANT_READ_URI_PERMISSION
                )
                gbHealthPreferences.setExportTreeUri(uri.toString())
            }.onFailure { e ->
                _uiState.update { it.copy(gbMessage = "目录选择失败：${e.message}") }
            }
        }
    }

    /** 触发 GB 同步+导出，稍等片刻后本地重读。 */
    fun syncGb() {
        if (_uiState.value.gbBusy) return
        viewModelScope.launch {
            _uiState.update { it.copy(gbBusy = true, gbMessage = null) }
            gadgetbridgeImporter.sendSyncAndExportIntents()
            kotlinx.coroutines.delay(4000)
            val message = runCatching {
                val snapshot = gadgetbridgeImporter.refresh()
                    ?: throw IllegalStateException("目录里没找到导出的数据库")
                "已读取：步数 ${snapshot.steps}，数据日期 ${snapshot.dataDateText()}" +
                    (snapshot.lastNightSleep?.let { s ->
                        "，最近睡眠 ${s.totalMin / 60}小时${s.totalMin % 60}分"
                    } ?: "")
            }.getOrElse { e -> e.message ?: "同步失败" }
            _uiState.update { it.copy(gbBusy = false, gbMessage = message) }
        }
    }

    private fun isGadgetbridgeInstalled(): Boolean =
        com.scheduleplan.data.health.GbIntents.GB_PACKAGES.any { pkg ->
            try {
                appContext.packageManager.getPackageInfo(pkg, 0)
                true
            } catch (_: Exception) {
                false
            }
        }

    fun setDirectEnabled(enabled: Boolean) {
        viewModelScope.launch { aiDirectPreferences.setEnabled(enabled) }
    }

    fun onDirectKeyChange(key: String) {
        _uiState.update { it.copy(directKeyDraft = key, directSaved = false) }
    }

    fun onDirectModelChange(model: String) {
        _uiState.update { it.copy(directModelDraft = model, directSaved = false) }
    }

    fun saveDirect() {
        viewModelScope.launch {
            aiDirectPreferences.setApiKey(_uiState.value.directKeyDraft)
            aiDirectPreferences.setModel(_uiState.value.directModelDraft)
            _uiState.update { it.copy(directSaved = true) }
        }
    }
}
