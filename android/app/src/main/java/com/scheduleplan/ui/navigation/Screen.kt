package com.scheduleplan.ui.navigation

sealed class Screen(val route: String) {
    data object Main : Screen("main")
    data object Home : Screen("home")
    data object Partner : Screen("partner")
    data object Whispers : Screen("ai_whispers")
    data object Calendar : Screen("ai_calendar")
    data object Diary : Screen("ai_diary")
    data object Memories : Screen("ai_memories")
    data object Settings : Screen("settings")
    data object PlanList : Screen("plan_list")
    data object PlanDetail : Screen("plan_detail/{planId}") {
        fun createRoute(planId: Long) = "plan_detail/$planId"
    }
    data object PlanEdit : Screen("plan_edit/{planId}") {
        fun createRoute(planId: Long = 0L) = "plan_edit/$planId"
    }
    data object TagManage : Screen("tag_manage")
    data object Search : Screen("search")
    data object HealthTrend : Screen("health_trend")
}
