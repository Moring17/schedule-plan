package com.scheduleplan.ui.navigation

import android.app.Activity
import android.view.WindowManager
import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.isImeVisible
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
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
import com.scheduleplan.ui.screens.home.HomeScreen
import com.scheduleplan.ui.screens.partner.ChatScreen
import com.scheduleplan.ui.screens.plan.PlanListScreen
import com.scheduleplan.data.prefs.ThemeStyle
import com.scheduleplan.ui.theme.LocalThemeStyle

private enum class MainTab(val route: String, val label: String) {
    PLAN(Screen.PlanList.route, "Plan"),
    HOME(Screen.Home.route, "Home"),
    PARTNER(Screen.Partner.route, "Partner")
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun MainScreen(
    onNavigateToDetail: (Long) -> Unit,
    onNavigateToCreate: () -> Unit,
    onNavigateToSearch: () -> Unit,
    onOpenWhispers: () -> Unit,
    onOpenCalendar: () -> Unit,
    onOpenDiary: () -> Unit,
    onOpenMemories: () -> Unit,
    onOpenSettings: () -> Unit,
    onOpenHealthTrend: () -> Unit
) {
    var selectedTab by rememberSaveable { mutableStateOf(MainTab.PLAN) }
    val darkTheme = isSystemInDarkTheme()
    val themeStyle = LocalThemeStyle.current
    val imeVisible = WindowInsets.isImeVisible
    val context = LocalContext.current

    // Partner 页：键盘弹出时窗口不缩放，输入框浮在键盘上方；其余页面保持默认 adjustResize
    LaunchedEffect(selectedTab) {
        val mode = if (selectedTab == MainTab.PARTNER) {
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_NOTHING
        } else {
            WindowManager.LayoutParams.SOFT_INPUT_ADJUST_RESIZE
        }
        (context as? Activity)?.window?.setSoftInputMode(mode)
    }

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            if (!imeVisible) {
                NavigationBar(
                    containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                    contentColor = MaterialTheme.colorScheme.onSurface
                ) {
                    MainTab.entries.forEach { tab ->
                        val icon = if (tab == MainTab.HOME) {
                            Icons.Filled.Home
                        } else if (tab == MainTab.PARTNER) {
                            Icons.Filled.Favorite
                        } else {
                            Icons.AutoMirrored.Filled.List
                        }
                        NavigationBarItem(
                            selected = selectedTab == tab,
                            onClick = { selectedTab = tab },
                            icon = { Icon(imageVector = icon, contentDescription = tab.label) },
                            label = { Text(tab.label) }
                        )
                    }
                }
            }
        }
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
                    MainTab.HOME -> HomeScreen(
                        onOpenSettings = onOpenSettings,
                        onOpenTrend = onOpenHealthTrend
                    )
                    MainTab.PARTNER -> ChatScreen(
                        onOpenWhispers = onOpenWhispers,
                        onOpenCalendar = onOpenCalendar,
                        onOpenDiary = onOpenDiary,
                        onOpenMemories = onOpenMemories,
                        onOpenSettings = onOpenSettings
                    )
                    MainTab.PLAN -> PlanListScreen(
                        onNavigateToDetail = onNavigateToDetail,
                        onNavigateToCreate = onNavigateToCreate,
                        onNavigateToSearch = onNavigateToSearch,
                        onOpenSettings = onOpenSettings
                    )
                }
            }
        }
    }
}
