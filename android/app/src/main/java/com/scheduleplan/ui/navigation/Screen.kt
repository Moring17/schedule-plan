package com.scheduleplan.ui.navigation

sealed class Screen(val route: String) {
    data object Main : Screen("main")
    data object Home : Screen("home")
    data object Partner : Screen("partner")
    data object Whispers : Screen("ai_whispers")
    data object Calendar : Screen("ai_calendar")
    data object Diary : Screen("ai_diary")
    data object People : Screen("ai_people")
    data object Memories : Screen("ai_memories")
    data object PlanSync : Screen("plan_sync")
    data object HealthSync : Screen("health_sync")
    data object ThemeSettings : Screen("theme_settings")
    data object ModelSettings : Screen("model_settings")
    data object Proactivity : Screen("proactivity")
    data object QqAdmin : Screen("qq_admin")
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
    data object FocusReport : Screen("focus_report")
    data object FocusConfig : Screen("focus_config?planId={planId}&adviceId={adviceId}") {
        fun createRoute(planId: Long? = null, adviceId: Long? = null) = "focus_config?planId=${planId ?: 0L}&adviceId=${adviceId ?: 0L}"
    }
    data object FocusRun : Screen("focus_run/{sessionId}") {
        fun createRoute(sessionId: Long) = "focus_run/$sessionId"
    }
    data object FocusReview : Screen("focus_review/{sessionId}") {
        fun createRoute(sessionId: Long) = "focus_review/$sessionId"
    }
}
