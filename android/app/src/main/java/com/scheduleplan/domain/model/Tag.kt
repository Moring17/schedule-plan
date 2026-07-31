package com.scheduleplan.domain.model

data class Tag(
    val id: Long = 0,
    val name: String,
    val color: String = "#6750A4",
    val sortOrder: Int = 0,
    val isSynced: Boolean = false
)
