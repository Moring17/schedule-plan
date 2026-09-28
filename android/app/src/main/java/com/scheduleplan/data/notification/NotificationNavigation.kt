package com.scheduleplan.data.notification

object NotificationNavigation {
    const val EXTRA_ROUTE = "com.scheduleplan.extra.NOTIFICATION_ROUTE"

    /** 根导航图中已注册的起始页路由；AI 通知统一落到这里，再在主界面内选中 Partner。 */
    const val MAIN_ROUTE = "main"

    /** AI 通知携带的 route extra 值，同时用作「需要选中 Partner 标签」的标识。 */
    const val PARTNER_ROUTE = "partner"
    const val CREATE_PLAN_ROUTE = "plan_edit/0"

    const val AI_TAG = "ai_partner"
    const val PLAN_TAG = "plan_reminder"
    const val DAILY_TAG = "daily_plan_reminder"

    fun planDetailRoute(planId: Long): String = "plan_detail/$planId"

    /**
     * 通知点击的解析结果。
     *
     * [route] 一定落在根导航图（NavGraph.kt）已注册的目的地内，可直接安全 navigate；
     * [mainTab] 为可选的主界面标签标识，非空表示到达 [route] 后还需选中该标签（默认走 Plan）。
     */
    data class Target(val route: String, val mainTab: String? = null)

    /**
     * 解析通知携带的 route extra，映射为「可导航路由 + 可选主界面标签」。
     *
     * AI 便条 → `main` + 选中 `partner`；逾期计划 → `plan_detail/{id}`；每日提醒 → `plan_edit/0`。
     * 无法识别时返回 null。
     */
    fun resolveTarget(route: String?): Target? = when {
        route == PARTNER_ROUTE -> Target(MAIN_ROUTE, PARTNER_ROUTE)
        route == CREATE_PLAN_ROUTE -> Target(CREATE_PLAN_ROUTE)
        route?.matches(Regex("plan_detail/[1-9]\\d*")) == true -> Target(route)
        route?.matches(Regex("focus_run/[1-9]\\d*")) == true &&
            route.substringAfter('/').toLongOrNull() != null -> Target(route)
        else -> null
    }

    /** 仅返回可导航的路由字符串（供只关心路由的调用方使用）。 */
    fun sanitizeRoute(route: String?): String? = resolveTarget(route)?.route

    fun pendingIntentAction(kind: String, id: Long): String =
        "com.scheduleplan.notification.$kind.$id"
}
