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
    val tags: List<Tag> = emptyList()
)
