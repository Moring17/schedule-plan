package com.scheduleplan.ui.screens.partner

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.imePadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentWidth
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.ui.graphics.Brush
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ChatBubble
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.hilt.navigation.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.scheduleplan.data.ai.MessageTimeStamp
import com.scheduleplan.data.prefs.AvatarFrame
import com.scheduleplan.data.prefs.ThinkingStyle
import com.scheduleplan.data.prefs.ThemeSettings
import kotlinx.coroutines.launch
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun ChatScreen(
    onOpenWhispers: () -> Unit = {},
    onOpenCalendar: () -> Unit = {},
    onOpenDiary: () -> Unit = {},
    onOpenMemories: () -> Unit = {},
    onOpenSettings: () -> Unit = {},
    viewModel: ChatViewModel = hiltViewModel()
) {
    val state by viewModel.uiState.collectAsStateWithLifecycle()
    val themeSettings by viewModel.themeSettings.collectAsStateWithLifecycle()
    val drawerState = rememberDrawerState(DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    val listState = rememberLazyListState()

    // 发送后无条件跳到底部（瞬时 scrollToItem，不用动画——多次动画滚动会互斥失败导致列表卡在原位）
    var lastHandledScrollTick by remember { mutableStateOf(0) }
    LaunchedEffect(state.scrollTick) {
        if (state.scrollTick == lastHandledScrollTick) return@LaunchedEffect
        lastHandledScrollTick = state.scrollTick
        val total = listState.layoutInfo.totalItemsCount
        if (total > 0) listState.scrollToItem(total - 1)
    }

    // 新消息/流式追加时若在底部附近则跟随（瞬时跳转，微信式钉底）；
    // 列表整体变短（历史替换中）绝不追滚——逐行替换的中间态是乱滑的来源
    var lastSeenTotal by remember { mutableStateOf(0) }
    // 打开页面后首次拿到历史：无条件跳到底部（微信式，默认看到最新一条）
    var didInitialJump by remember { mutableStateOf(false) }
    LaunchedEffect(
        state.messages.size,
        state.streaming?.content?.length,
        state.connection,
        state.toolStatus
    ) {
        val total = listState.layoutInfo.totalItemsCount
        if (total == 0) return@LaunchedEffect
        if (!didInitialJump && state.messages.isNotEmpty()) {
            didInitialJump = true
            lastSeenTotal = total
            listState.scrollToItem(total - 1)
            return@LaunchedEffect
        }
        val growing = total >= lastSeenTotal
        lastSeenTotal = total
        if (!growing) return@LaunchedEffect
        val lastVisible = listState.layoutInfo.visibleItemsInfo.lastOrNull()?.index ?: -1
        val nearBottom = lastVisible == -1 || lastVisible >= total - 3
        if (nearBottom) {
            listState.scrollToItem(total - 1)
        }
    }

    // 断线自恢复 + 冻结自愈：每 15 秒探测一次后端；后端在线且页面可见时顺手重拉历史，
    // 让「进程被系统冻结期间错过的回复」在下个周期自动补上，无需重启 App
    LaunchedEffect(Unit) {
        while (isActive) {
            delay(15_000)
            if (viewModel.backendHealthy()) {
                viewModel.recoverConnection()
                if (state.connection == ChatConnection.IDLE && state.error == null) {
                    viewModel.loadHistory()
                }
            }
        }
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                drawerContainerColor = MaterialTheme.colorScheme.surface,
                drawerContentColor = MaterialTheme.colorScheme.onSurface
            ) {
                Text(
                    text = "Partner 的家",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.SemiBold,
                    modifier = Modifier.padding(20.dp, 28.dp, 20.dp, 14.dp)
                )
                SidebarItem(Icons.Outlined.ChatBubble, "悄悄话") {
                    scope.launch { drawerState.close() }
                    onOpenWhispers()
                }
                SidebarItem(Icons.Outlined.CalendarMonth, "日历") {
                    scope.launch { drawerState.close() }
                    onOpenCalendar()
                }
                SidebarItem(Icons.AutoMirrored.Outlined.MenuBook, "日记") {
                    scope.launch { drawerState.close() }
                    onOpenDiary()
                }
                SidebarItem(Icons.Outlined.Psychology, "记忆") {
                    scope.launch { drawerState.close() }
                    onOpenMemories()
                }
                SidebarItem(Icons.Outlined.Settings, "设置") {
                    scope.launch { drawerState.close() }
                    onOpenSettings()
                }
            }
        }
    ) {
        Column(
            modifier = Modifier
                .fillMaxSize()
        ) {
            PartnerTopBar(
                connection = state.connection,
                direct = state.direct,
                onTitleClick = { scope.launch { drawerState.open() } }
            )

            LazyColumn(
                state = listState,
                modifier = Modifier
                    .weight(1f)
                    .fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(10.dp),
                contentPadding = androidx.compose.foundation.layout.PaddingValues(
                    horizontal = 14.dp,
                    vertical = 12.dp
                )
            ) {
                if (state.messages.isEmpty() && state.streaming == null) {
                    item { EmptyHint() }
                }
                itemsIndexed(state.messages, key = { _, it -> it.id }) { index, message ->
                    val prevTs = state.messages.getOrNull(index - 1)?.createdAt ?: 0L
                    MessageBubble(
                        message = message,
                        themeSettings = themeSettings,
                        showTimeLabel = MessageTimeStamp.uiLabel(message.createdAt, prevTs)
                    )
                }
                state.streaming?.let { streaming ->
                    val prevTs = state.messages.lastOrNull()?.createdAt ?: 0L
                    item(key = "streaming") {
                        MessageBubble(
                            streaming,
                            themeSettings,
                            showTimeLabel = MessageTimeStamp.uiLabel(streaming.createdAt, prevTs)
                        )
                    }
                }
                if (state.connection == ChatConnection.STREAMING &&
                    state.streaming == null &&
                    state.toolStatus == null
                ) {
                    item(key = "waiting") { WaitingBubble(state.direct) }
                }
                state.toolStatus?.let { status ->
                    item(key = "tool") { ToolStatusRow(status) }
                }
                if (state.connection == ChatConnection.ERROR) {
                    item(key = "error") {
                        ErrorBanner(
                            message = state.error ?: "连接失败",
                            onRetry = { viewModel.send() }
                        )
                    }
                }
            }

            InputBar(
                text = state.input,
                enabled = state.connection != ChatConnection.STREAMING,
                onChange = viewModel::onInputChange,
                onSend = viewModel::send
            )
        }
    }
}

@Composable
private fun SidebarItem(icon: ImageVector, label: String, onClick: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() }
            .padding(horizontal = 20.dp, vertical = 14.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.width(12.dp))
        Text(
            text = label,
            style = MaterialTheme.typography.bodyLarge
        )
    }
}

@Composable
private fun PartnerTopBar(
    connection: ChatConnection,
    direct: Boolean,
    onTitleClick: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onTitleClick() }
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            imageVector = Icons.Filled.Menu,
            contentDescription = "菜单",
            tint = MaterialTheme.colorScheme.primary
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = "Partner",
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.SemiBold
        )
        Spacer(Modifier.width(8.dp))
        Box(
            modifier = Modifier
                .size(8.dp)
                .clip(CircleShape)
                .background(
                    when {
                        connection == ChatConnection.STREAMING -> MaterialTheme.colorScheme.tertiary
                        connection == ChatConnection.ERROR -> MaterialTheme.colorScheme.error
                        else -> MaterialTheme.colorScheme.primary
                    }
                )
        )
        if (direct) {
            Spacer(Modifier.width(8.dp))
            Text(
                text = "离线直连",
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .clip(CircleShape)
                    .background(MaterialTheme.colorScheme.surfaceVariant.copy(alpha = 0.6f))
                    .padding(horizontal = 8.dp, vertical = 2.dp)
            )
        }
    }
}

@Composable
private fun EmptyHint() {
    Text(
        text = "和他说点什么吧。",
        style = MaterialTheme.typography.bodyMedium,
        color = MaterialTheme.colorScheme.onSurfaceVariant,
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 48.dp),
        textAlign = androidx.compose.ui.text.style.TextAlign.Center
    )
}

@Composable
private fun MessageBubble(
    message: ChatMessageUi,
    themeSettings: ThemeSettings,
    showTimeLabel: String? = null
) {
    val isUser = message.role == "user"
    val maxBubbleWidth = LocalConfiguration.current.screenWidthDp.dp * 2f / 3f
    Column(modifier = Modifier.fillMaxWidth()) {
        // 微信式时间标签：第一条 / 间隔 > 5 分钟 / 跨天时，居中显示在气泡上方
        showTimeLabel?.let { label ->
            Text(
                text = label,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(vertical = 2.dp),
                textAlign = androidx.compose.ui.text.style.TextAlign.Center
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = if (isUser) Arrangement.End else Arrangement.Start,
            verticalAlignment = Alignment.Top
        ) {
            if (!isUser) {
                AiAvatar(themeSettings.avatarFrame)
                Spacer(Modifier.width(8.dp))
            }
            Surface(
                modifier = Modifier
                    .wrapContentWidth()
                    .widthIn(max = maxBubbleWidth)
                    .clip(
                        RoundedCornerShape(
                            topStart = 16.dp,
                            topEnd = 16.dp,
                            bottomStart = if (isUser) 16.dp else 4.dp,
                            bottomEnd = if (isUser) 4.dp else 16.dp
                        )
                    ),
                color = if (isUser) {
                    MaterialTheme.colorScheme.primaryContainer.copy(alpha = themeSettings.bubbleOpacity)
                } else {
                    // 助手气泡默认比用户侧略透（0.72 倍率），滑杆 100% 时即旧版观感
                    MaterialTheme.colorScheme.surfaceVariant.copy(
                        alpha = (themeSettings.bubbleOpacity * 0.72f).coerceIn(0f, 1f)
                    )
                },
                tonalElevation = 1.dp
            ) {
                Column(modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp)) {
                    ThinkingSection(message.thinking, themeSettings.thinkingStyle)
                    Text(
                        text = message.content.ifBlank { "…" },
                        style = MaterialTheme.typography.bodyMedium
                    )
                }
            }
        }
    }
}

/** 思维链显示：仅标签 / 可点击展开 / 隐藏。 */
@Composable
private fun ThinkingSection(thinking: String?, style: ThinkingStyle) {
    if (thinking.isNullOrBlank() || style == ThinkingStyle.HIDDEN) return
    if (style == ThinkingStyle.LABEL) {
        Text(
            text = "已思考",
            style = MaterialTheme.typography.labelSmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 4.dp)
        )
        return
    }
    var expanded by remember { mutableStateOf(false) }
    Text(
        text = if (expanded) "已思考 ▾" else "已思考 ▸",
        style = MaterialTheme.typography.labelSmall,
        color = MaterialTheme.colorScheme.primary,
        modifier = Modifier
            .clickable { expanded = !expanded }
            .padding(bottom = 4.dp)
    )
    if (expanded) {
        Text(
            text = thinking,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(bottom = 6.dp)
        )
    }
}

/** AI 头像 + 装饰框（参考橘瓣的头像框个性化）。 */
@Composable
private fun AiAvatar(frame: AvatarFrame) {
    val primary = MaterialTheme.colorScheme.primary
    val tertiary = MaterialTheme.colorScheme.tertiary
    val outlineColor = MaterialTheme.colorScheme.outline
    val containerColor = MaterialTheme.colorScheme.primaryContainer
    val inner: @Composable () -> Unit = {
        Box(
            modifier = Modifier
                .size(30.dp)
                .clip(CircleShape)
                .background(containerColor),
            contentAlignment = Alignment.Center
        ) {
            Icon(
                imageVector = Icons.Outlined.Favorite,
                contentDescription = null,
                tint = primary,
                modifier = Modifier.size(14.dp)
            )
        }
    }
    when (frame) {
        AvatarFrame.NONE -> inner()
        AvatarFrame.GRADIENT -> Box(
            modifier = Modifier
                .size(36.dp)
                .border(2.dp, Brush.sweepGradient(listOf(primary, tertiary, primary)), CircleShape)
                .padding(2.dp),
            contentAlignment = Alignment.Center
        ) { inner() }
        AvatarFrame.RING -> Box(
            modifier = Modifier
                .size(40.dp)
                .border(1.5.dp, primary, CircleShape)
                .padding(3.dp)
                .border(1.dp, outlineColor.copy(alpha = 0.55f), CircleShape)
                .padding(3.dp),
            contentAlignment = Alignment.Center
        ) { inner() }
        AvatarFrame.GLOW -> Box(
            modifier = Modifier.size(40.dp),
            contentAlignment = Alignment.Center
        ) {
            Box(
                modifier = Modifier
                    .size(40.dp)
                    .clip(CircleShape)
                    .background(primary.copy(alpha = 0.16f))
            )
            Box(
                modifier = Modifier
                    .size(34.dp)
                    .border(1.5.dp, primary.copy(alpha = 0.5f), CircleShape),
                contentAlignment = Alignment.Center
            ) { inner() }
        }
    }
}

@Composable
private fun ToolStatusRow(status: String) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(14.dp),
            strokeWidth = 2.dp
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = status,
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

/** 已发送、还没等到第一个字时的等待提示（离线直连握手较慢，给用户确定性）。 */
@Composable
private fun WaitingBubble(direct: Boolean) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 6.dp, vertical = 2.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        CircularProgressIndicator(
            modifier = Modifier.size(14.dp),
            strokeWidth = 2.dp
        )
        Spacer(Modifier.width(8.dp))
        Text(
            text = if (direct) "离线直连中，正在叫醒远端模型…" else "正在思考…",
            style = MaterialTheme.typography.labelMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant
        )
    }
}

@Composable
private fun ErrorBanner(message: String, onRetry: () -> Unit) {
    Surface(
        color = MaterialTheme.colorScheme.errorContainer,
        shape = RoundedCornerShape(10.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Text(
                text = message,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onErrorContainer,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
                modifier = Modifier.weight(1f)
            )
            Text(
                text = "重试",
                style = MaterialTheme.typography.labelMedium,
                color = MaterialTheme.colorScheme.onErrorContainer,
                modifier = Modifier
                    .padding(start = 12.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .clickable { onRetry() }
                    .padding(6.dp)
            )
        }
    }
}

@Composable
private fun InputBar(
    text: String,
    enabled: Boolean,
    onChange: (String) -> Unit,
    onSend: () -> Unit
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .imePadding()
            .padding(horizontal = 12.dp, vertical = 8.dp),
        verticalAlignment = Alignment.Bottom
    ) {
        OutlinedTextField(
            value = text,
            onValueChange = onChange,
            modifier = Modifier.weight(1f),
            placeholder = { Text("和他说点什么…") },
            shape = RoundedCornerShape(20.dp),
            maxLines = 4,
            enabled = enabled
        )
        Spacer(Modifier.width(8.dp))
        IconButton(
            onClick = onSend,
            enabled = enabled && text.isNotBlank()
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Send,
                contentDescription = "发送",
                tint = if (enabled && text.isNotBlank()) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurfaceVariant
                }
            )
        }
    }
}
