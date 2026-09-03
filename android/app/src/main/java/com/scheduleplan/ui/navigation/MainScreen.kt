package com.scheduleplan.ui.navigation

import android.app.Activity
import android.view.WindowManager
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.MenuBook
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.outlined.CalendarMonth
import androidx.compose.material.icons.outlined.ChatBubble
import androidx.compose.material.icons.outlined.Favorite
import androidx.compose.material.icons.outlined.Label
import androidx.compose.material.icons.outlined.PersonOutline
import androidx.compose.material.icons.outlined.Psychology
import androidx.compose.material.icons.outlined.Sync
import androidx.compose.material.icons.outlined.Timeline
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import com.scheduleplan.data.prefs.ThemeStyle
import com.scheduleplan.ui.screens.home.HomeScreen
import com.scheduleplan.ui.screens.partner.ChatScreen
import com.scheduleplan.ui.screens.plan.PlanListScreen
import com.scheduleplan.ui.shell.AppDrawerItem
import com.scheduleplan.ui.shell.AppMainTab
import com.scheduleplan.ui.shell.AppShell
import com.scheduleplan.ui.shell.DrawerDestination
import com.scheduleplan.ui.theme.LocalThemeStyle

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainScreen(
    onNavigateToDetail: (Long) -> Unit,
    onNavigateToCreate: () -> Unit,
    onNavigateToSearch: () -> Unit,
    onOpenWhispers: () -> Unit,
    onOpenCalendar: () -> Unit,
    onOpenDiary: () -> Unit,
    onOpenPeople: () -> Unit,
    onOpenMemories: () -> Unit,
    onOpenPlanSync: () -> Unit,
    onOpenHealthSync: () -> Unit,
    onOpenTheme: () -> Unit,
    onOpenModelSettings: () -> Unit,
    onOpenProactivity: () -> Unit,
    onOpenHealthTrend: () -> Unit,
    onOpenTagManage: () -> Unit
) {
    var selectedTab by rememberSaveable { mutableStateOf(AppMainTab.PLAN) }
    val darkTheme = isSystemInDarkTheme()
    val themeStyle = LocalThemeStyle.current
    val imeVisible = WindowInsets.isImeVisible
    val context = LocalContext.current

    // Partner 页：键盘弹出时窗口不缩放，输入框浮在键盘上方；其余页面保持默认 adjustResize。
    LaunchedEffect(selectedTab) {
        val mode = if (selectedTab == AppMainTab.PARTNER) {
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        } else {
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        (context as? Activity)?.window?.setSoftInputMode(mode)
    }

    val drawerItems = when (selectedTab) {
        AppMainTab.PLAN -> listOf(
            AppDrawerItem("同步", "查看计划同步状态与待补推内容", Icons.Outlined.Sync, DrawerDestination.PLAN_SYNC),
            AppDrawerItem("搜索", "按关键词、状态和标签查找计划", Icons.Filled.Search, DrawerDestination.PLAN_SEARCH),
            AppDrawerItem("创建", "新建一个计划", Icons.Filled.Add, DrawerDestination.PLAN_CREATE),
            AppDrawerItem("标签管理", "维护计划使用的标签", Icons.Outlined.Label, DrawerDestination.PLAN_TAGS)
        )
        AppMainTab.HOME -> listOf(
            AppDrawerItem("健康同步", "接入并同步 Gadgetbridge 数据", Icons.Outlined.Sync, DrawerDestination.HEALTH_SYNC),
            AppDrawerItem("健康趋势", "查看最近 7 天健康变化", Icons.Outlined.Timeline, DrawerDestination.HEALTH_TREND)
        )
        AppMainTab.PARTNER -> listOf(
            AppDrawerItem("悄悄话", "留下一段只属于你们的话", Icons.Outlined.ChatBubble, DrawerDestination.WHISPERS),
            AppDrawerItem("日历", "查看共同事件与心情", Icons.Outlined.CalendarMonth, DrawerDestination.CALENDAR),
            AppDrawerItem("日记", "故事、碎碎念、夜记与摘录", Icons.AutoMirrored.Outlined.MenuBook, DrawerDestination.DIARY),
            AppDrawerItem("人物", "我的个性化与她的人设", Icons.Outlined.PersonOutline, DrawerDestination.PEOPLE),
            AppDrawerItem("记忆库", "查看和维护长期记忆", Icons.Outlined.Psychology, DrawerDestination.MEMORIES),
            AppDrawerItem("模型", "管理后端与手机直连", Icons.Filled.Settings, DrawerDestination.MODEL),
            AppDrawerItem("主动性与通知", "管理夜间心跳和推送", Icons.Outlined.Favorite, DrawerDestination.PROACTIVITY)
        )
    }
    val drawerTitle = when (selectedTab) {
        AppMainTab.PLAN -> "计划工具"
        AppMainTab.HOME -> "主页工具"
        AppMainTab.PARTNER -> "Partner 的家"
    }
    val drawerDescription = when (selectedTab) {
        AppMainTab.PLAN -> "创建、查找并同步你的计划"
        AppMainTab.HOME -> "管理本地健康数据和趋势"
        AppMainTab.PARTNER -> "共同生活、人物连续性与 AI 服务"
    }

    AppShell(
        selectedTab = selectedTab,
        onTabSelected = { selectedTab = it },
        drawerTitle = drawerTitle,
        drawerDescription = drawerDescription,
        drawerItems = drawerItems,
        onDrawerDestination = { destination ->
            when (destination) {
                DrawerDestination.PLAN_SYNC -> onOpenPlanSync()
                DrawerDestination.HEALTH_SYNC -> onOpenHealthSync()
                DrawerDestination.MODEL -> onOpenModelSettings()
                DrawerDestination.PROACTIVITY -> onOpenProactivity()
                DrawerDestination.PLAN_SEARCH -> onNavigateToSearch()
                DrawerDestination.PLAN_CREATE -> onNavigateToCreate()
                DrawerDestination.PLAN_TAGS -> onOpenTagManage()
                DrawerDestination.HEALTH_TREND -> onOpenHealthTrend()
                DrawerDestination.WHISPERS -> onOpenWhispers()
                DrawerDestination.CALENDAR -> onOpenCalendar()
                DrawerDestination.DIARY -> onOpenDiary()
                DrawerDestination.PEOPLE -> onOpenPeople()
                DrawerDestination.MEMORIES -> onOpenMemories()
            }
        },
        onOpenTheme = onOpenTheme,
        showBottomBar = !imeVisible
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(
                    Brush.verticalGradient(
                        colors = if (darkTheme) {
                            listOf(Color.Transparent, Color.Transparent)
                        } else if (themeStyle == ThemeStyle.LIQUID) {
                            listOf(
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.55f),
                                MaterialTheme.colorScheme.secondaryContainer.copy(alpha = 0.25f)
                            )
                        } else {
                            listOf(
                                MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.35f),
                                Color.Transparent
                            )
                        }
                    )
                )
        ) {
            Crossfade(
                targetState = selectedTab,
                animationSpec = tween(200),
                label = "main_tab"
            ) { tab ->
                when (tab) {
                    AppMainTab.HOME -> HomeScreen(
                        onOpenSettings = onOpenHealthSync,
                        onOpenTrend = onOpenHealthTrend
                    )
                    AppMainTab.PARTNER -> ChatScreen()
                    AppMainTab.PLAN -> PlanListScreen(
                        onNavigateToDetail = onNavigateToDetail,
                        onNavigateToCreate = onNavigateToCreate
                    )
                }
            }
        }
    }
}
