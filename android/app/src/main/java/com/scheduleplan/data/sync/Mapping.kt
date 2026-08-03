package com.scheduleplan.data.sync

import com.scheduleplan.domain.model.PlanStatus
import com.scheduleplan.domain.model.Priority
import java.time.LocalDateTime
import java.time.OffsetDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

fun priorityToServer(priority: Priority): String = when (priority) {
    Priority.HIGH -> "high"
    Priority.MEDIUM -> "medium"
    Priority.LOW -> "low"
}

fun priorityValueFromServer(value: String?): Int = when (value) {
    "high" -> Priority.HIGH.value
    "low" -> Priority.LOW.value
    else -> Priority.MEDIUM.value
}

fun statusToServer(status: PlanStatus): String = when (status) {
    PlanStatus.PENDING -> "todo"
    PlanStatus.IN_PROGRESS -> "in_progress"
    PlanStatus.COMPLETED -> "done"
    PlanStatus.CANCELLED -> "cancelled"
}

fun statusLabelFromServer(value: String?): String = when (value) {
    "in_progress" -> PlanStatus.IN_PROGRESS.label
    "done" -> PlanStatus.COMPLETED.label
    "cancelled" -> PlanStatus.CANCELLED.label
    else -> PlanStatus.PENDING.label
}

fun parseIsoTime(value: String): LocalDateTime =
    runCatching { LocalDateTime.parse(value) }
        .getOrElse {
            OffsetDateTime.parse(value)
                .atZoneSameInstant(ZoneId.systemDefault())
                .toLocalDateTime()
        }

fun toIsoString(time: LocalDateTime): String =
    time.format(DateTimeFormatter.ISO_LOCAL_DATE_TIME)
