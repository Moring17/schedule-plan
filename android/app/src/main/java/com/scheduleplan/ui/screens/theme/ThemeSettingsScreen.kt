package com.scheduleplan.ui.screens.theme

import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scheduleplan.data.prefs.AvatarFrame
import com.scheduleplan.data.prefs.ThemeMode
import com.scheduleplan.data.prefs.ThemePalette
import com.scheduleplan.data.prefs.ThemeStyle
import com.scheduleplan.data.prefs.ThinkingStyle
import com.scheduleplan.ui.screens.partner.CardSurface
import com.scheduleplan.ui.screens.partner.SectionTitle
import com.scheduleplan.ui.shell.FullscreenScaffold
import com.scheduleplan.ui.theme.palettePreviewColor

@Composable
fun ThemeSettingsScreen(
    onBack: () -> Unit,
    viewModel: ThemeSettingsViewModel = hiltViewModel()
) {
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val isDark = when (settings.mode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    val fontPicker = rememberLauncherForActivityResult(ActivityResultContracts.OpenDocument()) { uri ->
        uri?.let(viewModel::importFont)
    }

    FullscreenScaffold(title = "主题与外观", onBack = onBack) {
        LazyColumn(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            item { ThemePreview() }
            item { SectionTitle("明暗模式") }
            item {
                CardSurface(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.padding(horizontal = 12.dp)) {
                        ThemeMode.entries.forEach { mode ->
                            Choice(
                                label = mode.label,
                                selected = settings.mode == mode,
                                onClick = { viewModel.setMode(mode) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
            item { SectionTitle("配色") }
            item {
                CardSurface(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceAround
                    ) {
                        ThemePalette.entries.forEach { palette ->
                            Column(
                                horizontalAlignment = Alignment.CenterHorizontally,
                                modifier = Modifier
                                    .clip(RoundedCornerShape(10.dp))
                                    .clickable { viewModel.setPalette(palette) }
                                    .padding(4.dp)
                            ) {
                                PaletteDot(
                                    color = palettePreviewColor(palette, isDark),
                                    selected = settings.palette == palette
                                )
                                Text(
                                    text = palette.label,
                                    style = MaterialTheme.typography.labelSmall,
                                    color = if (settings.palette == palette) {
                                        MaterialTheme.colorScheme.primary
                                    } else {
                                        MaterialTheme.colorScheme.onSurfaceVariant
                                    }
                                )
                            }
                        }
                    }
                }
            }
            item { SectionTitle("表面风格") }
            item {
                CardSurface(modifier = Modifier.fillMaxWidth()) {
                    Row(modifier = Modifier.padding(horizontal = 12.dp)) {
                        ThemeStyle.entries.forEach { style ->
                            Choice(
                                label = style.label,
                                selected = settings.style == style,
                                onClick = { viewModel.setStyle(style) },
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }
                }
            }
            item { SectionTitle("字体") }
            item {
                CardSurface(modifier = Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.padding(12.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (settings.customFontPath.isBlank()) "当前使用默认字体" else "当前使用自定义字体",
                            style = MaterialTheme.typography.bodyMedium,
                            modifier = Modifier.weight(1f)
                        )
                        TextButton(onClick = {
                            fontPicker.launch(arrayOf("font/ttf", "font/otf", "application/x-font-ttf", "application/octet-stream"))
                        }) { Text("导入") }
                        if (settings.customFontPath.isNotBlank()) {
                            TextButton(onClick = viewModel::clearFont) { Text("恢复") }
                        }
                    }
                }
            }
            item { SectionTitle("Partner 外观") }
            item {
                CardSurface(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text("气泡透明度 ${(settings.bubbleOpacity * 100).toInt()}%")
                        Slider(
                            value = settings.bubbleOpacity,
                            onValueChange = viewModel::setBubbleOpacity,
                            valueRange = 0.3f..1f
                        )
                        Text("思维链显示", style = MaterialTheme.typography.bodySmall)
                        Row(modifier = Modifier.fillMaxWidth()) {
                            ThinkingStyle.entries.forEach { style ->
                                Choice(
                                    label = style.label,
                                    selected = settings.thinkingStyle == style,
                                    onClick = { viewModel.setThinkingStyle(style) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                        Text("AI 头像框", style = MaterialTheme.typography.bodySmall)
                        Row(modifier = Modifier.fillMaxWidth()) {
                            AvatarFrame.entries.forEach { frame ->
                                Choice(
                                    label = frame.label,
                                    selected = settings.avatarFrame == frame,
                                    onClick = { viewModel.setAvatarFrame(frame) },
                                    modifier = Modifier.weight(1f)
                                )
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun ThemePreview() {
    CardSurface(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp)) {
            Text("Schedule Plan", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
            Text(
                "保留最初配色，在同一套纸张与玻璃表面上即时预览。",
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant
            )
            Surface(
                color = MaterialTheme.colorScheme.primaryContainer,
                shape = RoundedCornerShape(topStart = 14.dp, topEnd = 14.dp, bottomStart = 14.dp, bottomEnd = 4.dp),
                modifier = Modifier.padding(top = 12.dp)
            ) {
                Text("这是一条聊天气泡预览", modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp))
            }
        }
    }
}

@Composable
private fun Choice(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
    modifier: Modifier = Modifier
) {
    Row(
        modifier = modifier
            .clickable(onClick = onClick)
            .padding(vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Filled.Check,
            contentDescription = null,
            tint = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent
        )
        Spacer(Modifier.width(4.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface
        )
    }
}

@Composable
private fun PaletteDot(color: Color, selected: Boolean) {
    androidx.compose.foundation.layout.Box(
        modifier = Modifier
            .padding(3.dp)
            .size(if (selected) 28.dp else 24.dp)
            .clip(CircleShape)
            .background(color)
            .border(
                width = if (selected) 2.dp else 1.dp,
                color = if (selected) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.outline,
                shape = CircleShape
            )
    )
}
