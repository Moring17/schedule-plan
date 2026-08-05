package com.scheduleplan.ui.navigation

import androidx.compose.runtime.Composable
import androidx.navigation.NavHostController
import androidx.navigation.NavType
import androidx.navigation.compose.NavHost
import androidx.navigation.compose.composable
import androidx.navigation.navArgument
import com.scheduleplan.ui.screens.plan.PlanDetailScreen
import com.scheduleplan.ui.screens.plan.PlanEditScreen
import com.scheduleplan.ui.screens.search.SearchScreen
import com.scheduleplan.ui.screens.tag.TagManageScreen

@Composable
fun NavGraph(navController: NavHostController) {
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
                    navController.navigate(Screen.PlanEdit.createRoute(0L))
                },
                onNavigateToSearch = {
                    navController.navigate(Screen.Search.route)
                }
            )
        }

        composable(
            route = Screen.PlanDetail.route,
            arguments = listOf(navArgument("planId") { type = NavType.LongType })
        ) { backStackEntry ->
            val planId = backStackEntry.arguments?.getLong("planId")
            PlanDetailScreen(
                onNavigateBack = { navController.popBackStack() },
                onNavigateToEdit = { id ->
                    navController.navigate(Screen.PlanEdit.createRoute(id))
                }
            )
        }

        composable(
            route = Screen.PlanEdit.route,
            arguments = listOf(navArgument("planId") { type = NavType.LongType })
        ) {
            PlanEditScreen(
                onNavigateBack = { navController.popBackStack() },
                onManageTags = {
                    navController.navigate(Screen.TagManage.route)
                }
            )
        }

        composable(Screen.TagManage.route) {
            TagManageScreen(
                onNavigateBack = { navController.popBackStack() }
            )
        }

        composable(Screen.Search.route) {
            SearchScreen(
                onNavigateBack = { navController.popBackStack() },
                onPlanClick = { planId ->
                    navController.navigate(Screen.PlanDetail.createRoute(planId))
                }
            )
        }
    }
}
