package com.scheduleplan.domain.model

enum class PlanStatus(val label: String) {
    PENDING("待开始"),
    IN_PROGRESS("进行中"),
    COMPLETED("已完成"),
    CANCELLED("已取消");

    companion object {
        fun fromLabel(label: String): PlanStatus =
            entries.firstOrNull { it.label == label } ?: PENDING
    }
}
