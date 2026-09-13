package com.scheduleplan.data.notification

import com.scheduleplan.data.sync.runNotificationWithReschedule
import com.scheduleplan.ui.navigation.Screen
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class NotificationNavigationTest {

    /**
     * 根导航图（NavGraph.kt）实际注册的目的地模式。
     * 新增根级目的地时必须同步这里，否则本组断言会失效。
     * 注意：partner / home 只是 MainScreen 内的底部 tab，不在根图内。
     */
    private val rootGraphPatterns: List<Regex> = listOf(
        Screen.Main.route,
        Screen.Whispers.route,
        Screen.Calendar.route,
        Screen.Diary.route,
        Screen.People.route,
        Screen.Memories.route,
        Screen.PlanSync.route,
        Screen.HealthSync.route,
        Screen.ThemeSettings.route,
        Screen.ModelSettings.route,
        Screen.Proactivity.route,
        Screen.HealthTrend.route,
        Screen.TagManage.route,
        Screen.Search.route,
        Screen.PlanDetail.route,
        Screen.PlanEdit.route
    ).map { pattern -> Regex("^" + pattern.replace("{planId}", "[^/]+") + "$") }

    private fun isRootNavigable(route: String?): Boolean =
        route != null && rootGraphPatterns.any { it.matches(route) }

    /** 三类通知会携带的 route extra。 */
    private val notificationRoutes: List<String> = listOf(
        NotificationNavigation.PARTNER_ROUTE,
        NotificationNavigation.CREATE_PLAN_ROUTE,
        NotificationNavigation.planDetailRoute(42)
    )

    @Test fun sanitizedRoutesAreAllNavigableInRootGraph() {
        notificationRoutes.forEach { extra ->
            val sanitized = NotificationNavigation.sanitizeRoute(extra)
            assertTrue(
                "sanitizeRoute(\"$extra\") = \"$sanitized\" 不是根图可导航的目的地（会触发 IllegalArgumentException）",
                isRootNavigable(sanitized)
            )
        }
    }

    @Test fun mapsEachNotificationKindToExpectedTarget() {
        // AI 便条：导航到根图内的 main，并要求选中底部 Partner 标签。
        val ai = NotificationNavigation.resolveTarget(NotificationNavigation.PARTNER_ROUTE)
        assertEquals(Screen.Main.route, ai?.route)
        assertEquals(NotificationNavigation.PARTNER_ROUTE, ai?.mainTab)

        // 逾期计划：直接进详情页，无需切换底部标签。
        val plan = NotificationNavigation.resolveTarget(NotificationNavigation.planDetailRoute(42))
        assertEquals(Screen.PlanDetail.createRoute(42), plan?.route)
        assertNull(plan?.mainTab)

        // 每日提醒：进入新建计划页，无需切换底部标签。
        val daily = NotificationNavigation.resolveTarget(NotificationNavigation.CREATE_PLAN_ROUTE)
        assertEquals(Screen.PlanEdit.createRoute(0), daily?.route)
        assertNull(daily?.mainTab)
    }

    @Test fun partnerAndHomeAreNotRootDestinations() {
        // 回归护栏：这两个都只是 MainScreen 的底部 tab，绝非根级目的地。
        assertFalse(isRootNavigable(Screen.Partner.route))
        assertFalse(isRootNavigable(Screen.Home.route))
        // 因此 AI 通知绝不能把 partner 直接当作导航目的地。
        assertFalse(NotificationNavigation.sanitizeRoute(NotificationNavigation.PARTNER_ROUTE) == Screen.Partner.route)
    }

    @Test fun unsupportedRoutesAreRejected() {
        assertNull(NotificationNavigation.sanitizeRoute("plan_detail/-1"))
        assertNull(NotificationNavigation.sanitizeRoute("theme_settings"))
        assertNull(NotificationNavigation.sanitizeRoute(null))
        assertNull(NotificationNavigation.resolveTarget("partner_extra"))
    }

    @Test fun notificationNamespacesDoNotOverlap() {
        assertEquals(
            3,
            setOf(
                NotificationNavigation.AI_TAG,
                NotificationNavigation.PLAN_TAG,
                NotificationNavigation.DAILY_TAG
            ).size
        )
        assertEquals(
            3,
            setOf(
                NotificationNavigation.pendingIntentAction("ai", 7L),
                NotificationNavigation.pendingIntentAction("plan", 7L),
                NotificationNavigation.pendingIntentAction("daily", 7L)
            ).size
        )
    }

    @Test fun dailyReminderReschedulesWhenNotificationFails() {
        var rescheduled = false

        assertThrows(IllegalStateException::class.java) {
            runNotificationWithReschedule(
                notify = { error("notification failed") },
                reschedule = { rescheduled = true }
            )
        }

        assertEquals(true, rescheduled)
    }
}
