package com.scheduleplan.domain.model

enum class Priority(val label: String, val value: Int) {
    HIGH("高", 3),
    MEDIUM("中", 2),
    LOW("低", 1);

    companion object {
        fun fromValue(value: Int): Priority =
            entries.firstOrNull { it.value == value } ?: MEDIUM
    }
}
