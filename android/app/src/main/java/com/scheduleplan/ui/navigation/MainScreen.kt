package com.scheduleplan.ui.navigation

import androidx.compose.animation.Crossfade
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Home
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import com.scheduleplan.ui.screens.home.HomeScreen
import com.scheduleplan.ui.screens.plan.PlanListScreen

private enum class MainTab(val route: String, val label: String) {
    PLAN(Screen.PlanList.route, "Plan"),
    HOME(Screen.Home.route, "Home")
}

@Composable
fun MainScreen(
    onNavigateToDetail: (Long) -> Unit,
    onNavigateToCreate: () -> Unit,
    onNavigateToSearch: () -> Unit
) {
    var selectedTab by rememberSaveable { mutableStateOf(MainTab.PLAN) }
    val darkTheme = isSystemInDarkTheme()

    Scaffold(
        containerColor = MaterialTheme.colorScheme.background,
        bottomBar = {
            NavigationBar(
                containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
                contentColor = MaterialTheme.colorScheme.onSurface
            ) {
                MainTab.entries.forEach { tab ->
                    val icon = if (tab == MainTab.HOME) {
                        Icons.Filled.Home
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
    ) { padding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(padding)
                .background(
                    Brush.verticalGradient(
                        colors = if (darkTheme) {
                            listOf(Color.Transparent, Color.Transparent)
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
                    MainTab.HOME -> HomeScreen()
                    MainTab.PLAN -> PlanListScreen(
                        onNavigateToDetail = onNavigateToDetail,
                        onNavigateToCreate = onNavigateToCreate,
                        onNavigateToSearch = onNavigateToSearch
                    )
                }
            }
        }
    }
}
