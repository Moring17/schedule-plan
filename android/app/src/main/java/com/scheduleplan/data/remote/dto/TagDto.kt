package com.scheduleplan.data.remote.dto

import com.google.gson.annotations.SerializedName

data class TagDto(
    @SerializedName("id") val id: Long? = null,
    @SerializedName("name") val name: String,
    @SerializedName("color") val color: String? = null,
    @SerializedName("sort_order") val sortOrder: Int? = null
)
