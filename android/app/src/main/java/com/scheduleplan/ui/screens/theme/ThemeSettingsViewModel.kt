package com.scheduleplan.ui.screens.theme

import android.content.Context
import android.net.Uri
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.scheduleplan.data.prefs.AvatarFrame
import com.scheduleplan.data.prefs.ThemeMode
import com.scheduleplan.data.prefs.ThemePalette
import com.scheduleplan.data.prefs.ThemePreferences
import com.scheduleplan.data.prefs.ThemeSettings
import com.scheduleplan.data.prefs.ThemeStyle
import com.scheduleplan.data.prefs.ThinkingStyle
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import java.io.File
import javax.inject.Inject
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

@HiltViewModel
class ThemeSettingsViewModel @Inject constructor(
    private val preferences: ThemePreferences,
    @ApplicationContext private val appContext: Context
) : ViewModel() {
    val settings: StateFlow<ThemeSettings> = preferences.settings.stateIn(
        viewModelScope,
        SharingStarted.WhileSubscribed(5_000),
        ThemeSettings()
    )

    fun setStyle(value: ThemeStyle) = viewModelScope.launch { preferences.setStyle(value) }
    fun setMode(value: ThemeMode) = viewModelScope.launch { preferences.setMode(value) }
    fun setPalette(value: ThemePalette) = viewModelScope.launch { preferences.setPalette(value) }
    fun setBubbleOpacity(value: Float) = viewModelScope.launch { preferences.setBubbleOpacity(value) }
    fun setThinkingStyle(value: ThinkingStyle) = viewModelScope.launch { preferences.setThinkingStyle(value) }
    fun setAvatarFrame(value: AvatarFrame) = viewModelScope.launch { preferences.setAvatarFrame(value) }

    fun importFont(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            runCatching {
                val destination = File(File(appContext.filesDir, "fonts").apply { mkdirs() }, "custom_font.ttf")
                appContext.contentResolver.openInputStream(uri)?.use { input ->
                    destination.outputStream().use { output -> input.copyTo(output) }
                } ?: throw IllegalStateException("读不到所选文件")
                preferences.setCustomFontPath(destination.absolutePath)
            }
        }
    }

    fun clearFont() {
        viewModelScope.launch(Dispatchers.IO) {
            preferences.setCustomFontPath("")
            File(File(appContext.filesDir, "fonts"), "custom_font.ttf").delete()
        }
    }
}
