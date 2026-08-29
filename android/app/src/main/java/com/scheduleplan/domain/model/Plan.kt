package com.scheduleplan.domain.model

import java.time.LocalDateTime

data class Plan(
    val id: Long = 0,
    val title: String,
    val description: String = "",
    val startTime: LocalDateTime? = null,
    val endTime: LocalDateTime? = null,
    val priority: Priority = Priority.MEDIUM,
    val status: PlanStatus = PlanStatus.PENDING,
    val isSynced: Boolean = false,
    val createdAt: LocalDateTime = LocalDateTime.now(),
    val updatedAt: LocalDateTime = LocalDateTime.now(),
    val deletedAt: LocalDateTime? = null,
    val tags: List<Tag> = emptyList(),
    val source: String = "user"
)

/**
 * 显示状态：完成/取消优先使用持久化值，其余按开始时间实时派生——
 * 未到开始时间显示「待开始」，已到且未确认完成显示「进行中」。
 */
fun Plan.displayStatus(now: LocalDateTime): PlanStatus = when {
    status == PlanStatus.COMPLETED -> PlanStatus.COMPLETED
    status == PlanStatus.CANCELLED -> PlanStatus.CANCELLED
    startTime == null || startTime.isAfter(now) -> PlanStatus.PENDING
    else -> PlanStatus.IN_PROGRESS
}
