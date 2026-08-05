package com.scheduleplan.ui.navigation

sealed class Screen(val route: String) {
    data object Main : Screen("main")
    data object Home : Screen("home")
    data object PlanList : Screen("plan_list")
    data object PlanDetail : Screen("plan_detail/{planId}") {
        fun createRoute(planId: Long) = "plan_detail/$planId"
    }
    data object PlanEdit : Screen("plan_edit/{planId}") {
        fun createRoute(planId: Long = 0L) = "plan_edit/$planId"
    }
    data object TagManage : Screen("tag_manage")
    data object Search : Screen("search")
}
