package com.scheduleplan.data.notification

import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import androidx.core.app.NotificationCompat
import com.scheduleplan.MainActivity
import com.scheduleplan.domain.model.Plan
import java.time.LocalDateTime
import java.time.format.DateTimeFormatter
import java.time.temporal.ChronoUnit

/** 计划提醒通知：统一渠道与催办通知构建。 */
object NotificationHelper {

    const val CHANNEL_ID = "plan_reminder"
    private const val CHANNEL_NAME = "计划提醒"

    const val DAILY_CHANNEL_ID = "daily_plan_reminder"
    private const val DAILY_CHANNEL_NAME = "每日计划提醒"

    const val AI_CHANNEL_ID = "ai_partner"
    private const val AI_CHANNEL_NAME = "AI 伴侣"

    fun ensureChannel(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        manager.createNotificationChannel(
            NotificationChannel(
            CHANNEL_ID,
            CHANNEL_NAME,
            NotificationManager.IMPORTANCE_DEFAULT
            )
        )
        manager.createNotificationChannel(
            NotificationChannel(
                DAILY_CHANNEL_ID,
                DAILY_CHANNEL_NAME,
                NotificationManager.IMPORTANCE_DEFAULT
            )
        )
        manager.createNotificationChannel(
            NotificationChannel(
                AI_CHANNEL_ID,
                AI_CHANNEL_NAME,
                NotificationManager.IMPORTANCE_DEFAULT
            )
        )
    }

    /** AI 伴侣通知（心跳便条 / AI 主动消息）。同一通知 id 覆盖更新。 */
    fun notifyAi(context: Context, id: Long, title: String, body: String) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = NotificationCompat.Builder(context, AI_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle(title)
            .setContentText(body)
            .setStyle(NotificationCompat.BigTextStyle().bigText(body))
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(contentIntent(context, "ai", id, NotificationNavigation.PARTNER_ROUTE))
            .setAutoCancel(true)
            .build()
        manager.notify(NotificationNavigation.AI_TAG, id.hashCode(), notification)
    }

    /**
     * 发送催办通知：同一计划使用 plan.id 作为通知 id，
     * 周期检查重复触发时更新同一条通知，避免刷屏。
     */
    fun notifyOverdue(context: Context, plan: Plan, now: LocalDateTime) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val timeText = plan.endTime?.format(reminderTimeFormatter) ?: "未知时间"
        val overdueMinutes = plan.endTime?.let { ChronoUnit.MINUTES.between(it, now) }
            ?.coerceAtLeast(0)
        val overdueText = overdueMinutes
            ?.takeIf { it > 0 }
            ?.let { formatOverdueDuration(it) }
            ?.let { "（已超时 $it）" }
            ?: ""
        val notification = NotificationCompat.Builder(context, CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("计划提醒")
            .setContentText("「${plan.title}」已到结束时间（$timeText），别忘了完成$overdueText")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "「${plan.title}」已到结束时间（$timeText），还没有确认完成，记得抽时间完成它$overdueText。"
                )
            )
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setContentIntent(contentIntent(context, "plan", plan.id, NotificationNavigation.planDetailRoute(plan.id)))
            .setAutoCancel(true)
            .build()
        manager.notify(NotificationNavigation.PLAN_TAG, plan.id.hashCode(), notification)
    }

    /** 每晚 23:00 提醒设定明日计划。 */
    fun notifyDailyPlan(context: Context) {
        val manager = context.getSystemService(Context.NOTIFICATION_SERVICE) as NotificationManager
        val notification = NotificationCompat.Builder(context, DAILY_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_dialog_info)
            .setContentTitle("设定明日计划")
            .setContentText("该为明天设定计划了，花两分钟列出明天的重点事项。")
            .setStyle(
                NotificationCompat.BigTextStyle().bigText(
                    "该为明天设定计划了。花两分钟列出明天的重点事项，让明天更从容。"
                )
            )
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(contentIntent(context, "daily", DAILY_NOTIFICATION_ID, NotificationNavigation.CREATE_PLAN_ROUTE))
            .build()
        manager.notify(NotificationNavigation.DAILY_TAG, DAILY_NOTIFICATION_ID.hashCode(), notification)
    }

    private const val DAILY_NOTIFICATION_ID = 9001L

    private fun contentIntent(context: Context, kind: String, id: Long, route: String): PendingIntent {
        val intent = Intent(context, MainActivity::class.java).apply {
            action = NotificationNavigation.pendingIntentAction(kind, id)
            flags = Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP
            putExtra(NotificationNavigation.EXTRA_ROUTE, route)
        }
        return PendingIntent.getActivity(
            context,
            id.hashCode(),
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
    }

    private val reminderTimeFormatter = DateTimeFormatter.ofPattern("MM/dd HH:mm")

    /** 超时时长：不足 1 小时显示分钟，1 小时以上显示「X 小时 Y 分钟」。 */
    private fun formatOverdueDuration(totalMinutes: Long): String = when {
        totalMinutes < 60 -> "${totalMinutes} 分钟"
        totalMinutes % 60 == 0L -> "${totalMinutes / 60} 小时"
        else -> "${totalMinutes / 60} 小时 ${totalMinutes % 60} 分钟"
    }
}
