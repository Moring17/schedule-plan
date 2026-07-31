package com.scheduleplan.data.remote.dto

import com.google.gson.annotations.SerializedName

data class SyncRequest(
    @SerializedName("plans") val plans: List<PlanDto>? = null,
    @SerializedName("tags") val tags: List<TagDto>? = null
)

data class SyncResponse(
    @SerializedName("plans") val plans: List<PlanDto>? = null,
    @SerializedName("tags") val tags: List<TagDto>? = null
)
