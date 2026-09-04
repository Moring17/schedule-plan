package com.scheduleplan.ui.screens.partner

import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.clickable
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.ui.graphics.Color
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.scheduleplan.data.prefs.ThemeStyle
import com.scheduleplan.ui.shell.FullscreenScaffold
import com.scheduleplan.ui.theme.LocalThemeStyle

@Composable
fun CompanionScaffold(
    title: String,
    subtitle: String? = null,
    onBack: () -> Unit,
    content: @Composable ColumnScope.() -> Unit
) {
    FullscreenScaffold(title = title, subtitle = subtitle, onBack = onBack, content = content)
}

/** 页面顶部说明文字（统一风格）。 */
@Composable
fun PageHint(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.bodySmall,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier.padding(vertical = 4.dp)
    )
}

/** 区块标题（统一风格）。 */
@Composable
fun SectionTitle(text: String) {
    Text(
        text = text,
        style = MaterialTheme.typography.titleSmall,
        fontWeight = FontWeight.SemiBold,
        modifier = Modifier.padding(top = 6.dp)
    )
}

/** 底部固定输入条（统一风格）。 */
@Composable
fun BottomInputBar(
    value: String,
    onChange: (String) -> Unit,
    placeholder: String,
    actionLabel: String,
    onAction: () -> Unit,
    enabled: Boolean = value.isNotBlank()
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 8.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        OutlinedTextField(
            value = value,
            onValueChange = onChange,
            modifier = Modifier.weight(1f),
            placeholder = { Text(placeholder) },
            shape = RoundedCornerShape(18.dp),
            maxLines = 3
        )
        Spacer(Modifier.width(6.dp))
        Text(
            text = actionLabel,
            color = MaterialTheme.colorScheme.primary,
            style = MaterialTheme.typography.labelLarge,
            modifier = Modifier
                .clip(RoundedCornerShape(8.dp))
                .clickable(enabled = enabled) { onAction() }
                .padding(horizontal = 14.dp, vertical = 10.dp)
        )
    }
}

/** 主体主题统一的卡片表面（半透明莫兰迪玻璃感）。 */
@Composable
fun CardSurface(
    modifier: Modifier = Modifier,
    color: Color? = null,
    content: @Composable () -> Unit
) {
    val themeStyle = LocalThemeStyle.current
    val shape = when (themeStyle) {
        ThemeStyle.PAPER -> RoundedCornerShape(topStart = 20.dp, topEnd = 14.dp, bottomEnd = 20.dp, bottomStart = 14.dp)
        ThemeStyle.CLIENT -> RoundedCornerShape(12.dp)
        ThemeStyle.OFFICIAL -> RoundedCornerShape(5.dp)
    }
    Surface(
        modifier = modifier,
        color = color ?: MaterialTheme.colorScheme.surface,
        shape = shape,
        tonalElevation = 0.dp,
        shadowElevation = if (themeStyle == ThemeStyle.PAPER) 1.dp else 0.dp,
        border = androidx.compose.foundation.BorderStroke(
            1.dp,
            MaterialTheme.colorScheme.outline
        )
    ) {
        content()
    }
}
