package com.scheduleplan.ui.navigation

import androidx.activity.compose.BackHandler
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.compose.currentBackStackEntryAsState
import androidx.navigation.navArgument
import com.scheduleplan.ui.screens.plan.PlanDetailScreen
import com.scheduleplan.ui.screens.plan.PlanEditScreen
import com.scheduleplan.ui.screens.calendar.CalendarScreen
import com.scheduleplan.ui.screens.diary.DiaryScreen
import com.scheduleplan.ui.screens.health.HealthTrendScreen
import com.scheduleplan.ui.screens.health.HealthSyncScreen
import com.scheduleplan.ui.screens.focus.FocusConfigScreen
import com.scheduleplan.ui.screens.focus.FocusRunScreen
import com.scheduleplan.ui.screens.partner.FocusReviewScreen
import com.scheduleplan.ui.screens.memories.MemoriesScreen
import com.scheduleplan.ui.screens.people.PeopleScreen
import com.scheduleplan.ui.screens.model.ModelSettingsScreen
import com.scheduleplan.ui.screens.proactivity.ProactivityScreen
import com.scheduleplan.ui.screens.sync.PlanSyncScreen
import com.scheduleplan.ui.screens.theme.ThemeSettingsScreen
import com.scheduleplan.ui.screens.whispers.WhispersScreen
import com.scheduleplan.ui.screens.search.SearchScreen
import com.scheduleplan.ui.screens.tag.TagManageScreen
import com.scheduleplan.ui.focus.FocusProtectionController
import com.scheduleplan.ui.shell.AppMainTab
import com.scheduleplan.ui.screens.qqadmin.QqAdminScreen

@Composable
fun NavGraph(
    navController: NavHostController,
    focusProtectionController: FocusProtectionController,
    requestedMainTab: AppMainTab? = null,
    onMainTabHandled: () -> Unit = {}
) {
    val currentBackStackEntry by navController.currentBackStackEntryAsState()
    var hasInitializedNavigation by remember { mutableStateOf(false) }

    NavHost(
        navController = navController,
        startDestination = Screen.Main.route
    ) {
        composable(Screen.Main.route) {
            MainScreen(
                onNavigateToDetail = { planId ->
                    navController.navigate(Screen.PlanDetail.createRoute(planId))
                },
                onNavigateToCreate = {
                    navController.navigateOnce(Screen.PlanEdit.createRoute(0L))
                },
                onNavigateToSearch = {
                    navController.navigateOnce(Screen.Search.route)
                },
                onOpenWhispers = {
                    navController.navigateOnce(Screen.Whispers.route)
                },
                onOpenCalendar = {
                    navController.navigateOnce(Screen.Calendar.route)
                },
                onOpenDiary = {
                    navController.navigateOnce(Screen.Diary.route)
                },
                onOpenPeople = {
                    navController.navigateOnce(Screen.People.route)
                },
                onOpenMemories = {
                    navController.navigateOnce(Screen.Memories.route)
                },
                onOpenPlanSync = {
                    navController.navigateOnce(Screen.PlanSync.route)
                },
                onOpenHealthSync = {
                    navController.navigateOnce(Screen.HealthSync.route)
                },
                onOpenTheme = {
                    navController.navigateOnce(Screen.ThemeSettings.route)
                },
                onOpenModelSettings = {
                    navController.navigateOnce(Screen.ModelSettings.route)
                },
                onOpenProactivity = {
                    navController.navigateOnce(Screen.Proactivity.route)
                },
                onOpenHealthTrend = {
                    navController.navigateOnce(Screen.HealthTrend.route)
                },
                onOpenTagManage = {
                    navController.navigateOnce(Screen.TagManage.route)
                },
                onStartFocus = {
                    navController.navigateOnce(Screen.FocusConfig.createRoute())
                },
                onOpenFocusReport = { navController.navigateOnce(Screen.FocusReport.route) },
                onOpenQqAdmin = { navController.navigateOnce(Screen.QqAdmin.route) },
                requestedTab = requestedMainTab,
                onRequestedTabConsumed = onMainTabHandled
            )
        }

        composable(Screen.QqAdmin.route) {
            QqAdminScreen(onBack = navController::popBackStackSafely)
        }

        composable(Screen.Whispers.route) {
            WhispersScreen(onBack = navController::popBackStackSafely)
        }

        composable(Screen.Calendar.route) {
            CalendarScreen(onBack = navController::popBackStackSafely)
        }

        composable(Screen.Diary.route) {
            DiaryScreen(onBack = navController::popBackStackSafely)
        }

        composable(Screen.People.route) {
            PeopleScreen(onBack = navController::popBackStackSafely)
        }

        composable(Screen.Memories.route) {
            MemoriesScreen(onBack = navController::popBackStackSafely)
        }

        composable(Screen.PlanSync.route) {
            PlanSyncScreen(onBack = navController::popBackStackSafely)
        }

        composable(Screen.HealthSync.route) {
            HealthSyncScreen(onBack = navController::popBackStackSafely)
        }

        composable(Screen.ThemeSettings.route) {
            ThemeSettingsScreen(onBack = navController::popBackStackSafely)
        }

        composable(Screen.ModelSettings.route) {
            ModelSettingsScreen(onBack = navController::popBackStackSafely)
        }

        composable(Screen.Proactivity.route) {
            ProactivityScreen(onBack = navController::popBackStackSafely)
        }

        composable(Screen.HealthTrend.route) {
            HealthTrendScreen(onBack = navController::popBackStackSafely)
        }

        composable(
            route = Screen.PlanDetail.route,
            arguments = listOf(navArgument("planId") { type = NavType.LongType })
        ) {
            PlanDetailScreen(
                onNavigateBack = navController::popBackStackSafely,
                onNavigateToEdit = { id ->
                    navController.navigate(Screen.PlanEdit.createRoute(id))
                },
                onStartFocus = { id ->
                    navController.navigateOnce(Screen.FocusConfig.createRoute(id))
                }
            )
        }

        composable(
            route = Screen.FocusConfig.route,
            arguments = listOf(
                navArgument("planId") {
                    type = NavType.LongType
                    defaultValue = 0L
                },
                navArgument("adviceId") { type = NavType.LongType; defaultValue = 0L }
            )
        ) {
            FocusConfigScreen(
                protectionController = focusProtectionController,
                onBack = navController::popBackStackSafely,
                onCreatePlan = {
                    navController.navigateOnce(Screen.PlanEdit.createRoute(0L))
                },
                onSessionStarted = navController::navigateToFocusRun,
                onResumeSession = navController::navigateToFocusRun
            )
        }

        composable(
            route = Screen.FocusRun.route,
            arguments = listOf(navArgument("sessionId") { type = NavType.LongType })
        ) {
            FocusRunScreen(
                protectionController = focusProtectionController,
                onExit = navController::popBackStackSafely,
                onReviewSession = { navController.navigateOnce(Screen.FocusReview.createRoute(it)) }
            )
        }

        composable(Screen.FocusReport.route) {
            com.scheduleplan.ui.screens.focus.FocusReportScreen(onBack = navController::popBackStackSafely,
                onUseAdvice = { navController.navigateOnce(Screen.FocusConfig.createRoute(adviceId = it)) })
        }

        composable(
            route = Screen.FocusReview.route,
            arguments = listOf(navArgument("sessionId") { type = NavType.LongType })
        ) { entry ->
            FocusReviewScreen(requireNotNull(entry.arguments?.getLong("sessionId")),
                onBack = navController::popBackStackSafely)
        }

        composable(
            route = Screen.PlanEdit.route,
            arguments = listOf(navArgument("planId") { type = NavType.LongType })
        ) {
            PlanEditScreen(
                onNavigateBack = navController::popBackStackSafely,
                onManageTags = {
                    navController.navigate(Screen.TagManage.route)
                }
            )
        }

        composable(Screen.TagManage.route) {
            TagManageScreen(
                onNavigateBack = navController::popBackStackSafely
            )
        }

        composable(Screen.Search.route) {
            SearchScreen(
                onNavigateBack = navController::popBackStackSafely,
                onPlanClick = { planId ->
                    navController.navigate(Screen.PlanDetail.createRoute(planId))
                }
            )
        }
    }

    // 覆盖 NavHost 的通用返回处理：任何返回都至少保留主页面，避免快速切页时退空导航栈。
    BackHandler(
        enabled = currentBackStackEntry?.destination?.route != null &&
            currentBackStackEntry?.destination?.route != Screen.Main.route &&
            currentBackStackEntry?.destination?.route != Screen.FocusRun.route
    ) {
        navController.popBackStackSafely()
    }

    // 兼容已经发生过的异常空栈；Activity 无需重启即可回到主页面。
    LaunchedEffect(currentBackStackEntry) {
        if (currentBackStackEntry != null) {
            hasInitializedNavigation = true
        } else if (hasInitializedNavigation) {
            navController.navigate(Screen.Main.route) {
                launchSingleTop = true
            }
        }
    }
}

private fun NavHostController.navigateOnce(route: String) {
    if (currentDestination?.route == route) return
    navigate(route) { launchSingleTop = true }
}

private fun NavHostController.navigateToFocusRun(sessionId: Long) {
    navigate(Screen.FocusRun.createRoute(sessionId)) {
        launchSingleTop = true
        popUpTo(Screen.FocusConfig.route) { inclusive = true }
    }
}

private fun NavHostController.popBackStackSafely() {
    if (previousBackStackEntry != null) {
        popBackStack()
    }
}
