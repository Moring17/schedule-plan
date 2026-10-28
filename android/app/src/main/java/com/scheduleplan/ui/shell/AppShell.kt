package com.scheduleplan.ui.shell

import androidx.activity.compose.BackHandler
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.List
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Menu
import androidx.compose.material.icons.outlined.Palette
import androidx.compose.material3.DrawerValue
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.ListItem
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ModalDrawerSheet
import androidx.compose.material3.ModalNavigationDrawer
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.material3.rememberDrawerState
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import kotlinx.coroutines.launch

enum class AppMainTab(val label: String) {
    PLAN("Plan"),
    HOME("Home"),
    PARTNER("Partner")
}

enum class DrawerDestination {
    PLAN_SYNC,
    PLAN_SEARCH,
    PLAN_CREATE,
    PLAN_TAGS,
    FOCUS_REPORT,
    HEALTH_SYNC,
    HEALTH_TREND,
    WHISPERS,
    CALENDAR,
    DIARY,
    PEOPLE,
    MEMORIES,
    MODEL,
    PROACTIVITY,
    QQ_ADMIN
}

data class AppDrawerItem(
    val label: String,
    val description: String,
    val icon: ImageVector,
    val destination: DrawerDestination
)

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AppShell(
    selectedTab: AppMainTab,
    onTabSelected: (AppMainTab) -> Unit,
    drawerTitle: String,
    drawerDescription: String,
    drawerItems: List<AppDrawerItem>,
    onDrawerDestination: (DrawerDestination) -> Unit,
    onOpenTheme: () -> Unit,
    showBottomBar: Boolean,
    content: @Composable (PaddingValues) -> Unit
) {
    val drawerState = rememberDrawerState(initialValue = DrawerValue.Closed)
    val scope = rememberCoroutineScope()
    var drawerInteractionInProgress by remember { mutableStateOf(false) }

    BackHandler(enabled = drawerState.isOpen || drawerInteractionInProgress) {
        if (!drawerInteractionInProgress) {
            drawerInteractionInProgress = true
            scope.launch {
                try {
                    drawerState.close()
                } finally {
                    drawerInteractionInProgress = false
                }
            }
        }
    }

    LaunchedEffect(selectedTab) {
        if (drawerState.isOpen) drawerState.close()
    }

    ModalNavigationDrawer(
        drawerState = drawerState,
        drawerContent = {
            ModalDrawerSheet(
                modifier = Modifier
                    .fillMaxWidth(0.86f)
                    .fillMaxHeight(),
                drawerContainerColor = MaterialTheme.colorScheme.surface,
                drawerContentColor = MaterialTheme.colorScheme.onSurface
            ) {
                FeatureDrawer(
                    title = drawerTitle,
                    description = drawerDescription,
                    items = drawerItems,
                    enabled = !drawerInteractionInProgress,
                    onItemClick = { item ->
                        if (drawerInteractionInProgress) return@FeatureDrawer
                        drawerInteractionInProgress = true
                        scope.launch {
                            try {
                                drawerState.close()
                                onDrawerDestination(item.destination)
                            } finally {
                                drawerInteractionInProgress = false
                            }
                        }
                    }
                )
            }
        }
    ) {
        Scaffold(
            containerColor = MaterialTheme.colorScheme.background,
            topBar = {
                AppTopBar(
                    title = selectedTab.topBarTitle(),
                    drawerEnabled = !drawerInteractionInProgress && drawerState.isClosed,
                    onOpenDrawer = {
                        if (!drawerInteractionInProgress && drawerState.isClosed) {
                            drawerInteractionInProgress = true
                            scope.launch {
                                try {
                                    drawerState.open()
                                } finally {
                                    drawerInteractionInProgress = false
                                }
                            }
                        }
                    },
                    onOpenTheme = onOpenTheme
                )
            },
            bottomBar = {
                if (showBottomBar) {
                    AppBottomBar(
                        selectedTab = selectedTab,
                        onTabSelected = onTabSelected
                    )
                }
            },
            content = content
        )
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AppTopBar(
    title: String,
    drawerEnabled: Boolean,
    onOpenDrawer: () -> Unit,
    onOpenTheme: () -> Unit
) {
    TopAppBar(
        title = {
            Text(
                text = title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.SemiBold
            )
        },
        navigationIcon = {
            IconButton(onClick = onOpenDrawer, enabled = drawerEnabled) {
                Icon(Icons.Filled.Menu, contentDescription = "打开功能抽屉")
            }
        },
        actions = {
            IconButton(onClick = onOpenTheme) {
                Icon(Icons.Outlined.Palette, contentDescription = "主题与外观")
            }
        },
        colors = TopAppBarDefaults.topAppBarColors(
            containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
            titleContentColor = MaterialTheme.colorScheme.onSurface,
            navigationIconContentColor = MaterialTheme.colorScheme.primary,
            actionIconContentColor = MaterialTheme.colorScheme.primary
        )
    )
}

@Composable
private fun FeatureDrawer(
    title: String,
    description: String,
    items: List<AppDrawerItem>,
    enabled: Boolean,
    onItemClick: (AppDrawerItem) -> Unit
) {
    Column(
        modifier = Modifier
            .fillMaxHeight()
            .statusBarsPadding()
            .navigationBarsPadding()
            .verticalScroll(rememberScrollState())
    ) {
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            fontWeight = FontWeight.SemiBold,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 24.dp)
        )
        Text(
            text = description,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            modifier = Modifier.padding(start = 24.dp, end = 24.dp, top = 6.dp)
        )
        Spacer(Modifier.height(18.dp))
        HorizontalDivider(
            modifier = Modifier.padding(horizontal = 20.dp),
            color = MaterialTheme.colorScheme.outline.copy(alpha = 0.18f)
        )
        Spacer(Modifier.height(8.dp))
        items.forEach { item ->
            ListItem(
                headlineContent = { Text(item.label) },
                supportingContent = {
                    Text(
                        text = item.description,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                leadingContent = {
                    Icon(
                        imageVector = item.icon,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.primary
                    )
                },
                colors = ListItemDefaults.colors(containerColor = MaterialTheme.colorScheme.surface),
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 8.dp)
                    .clickable(enabled = enabled) { onItemClick(item) },
                tonalElevation = 0.dp
            )
        }
    }
}

@Composable
private fun AppBottomBar(
    selectedTab: AppMainTab,
    onTabSelected: (AppMainTab) -> Unit
) {
    NavigationBar(
        containerColor = MaterialTheme.colorScheme.surface.copy(alpha = 0.92f),
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        AppMainTab.entries.forEach { tab ->
            NavigationBarItem(
                selected = selectedTab == tab,
                onClick = { onTabSelected(tab) },
                icon = {
                    Icon(
                        imageVector = when (tab) {
                            AppMainTab.PLAN -> Icons.AutoMirrored.Filled.List
                            AppMainTab.HOME -> Icons.Filled.Home
                            AppMainTab.PARTNER -> Icons.Filled.Favorite
                        },
                        contentDescription = tab.label
                    )
                },
                label = { Text(tab.label) }
            )
        }
    }
}

private fun AppMainTab.topBarTitle(): String = when (this) {
    AppMainTab.PLAN -> "计划"
    AppMainTab.HOME -> "主页"
    AppMainTab.PARTNER -> "Partner"
}
