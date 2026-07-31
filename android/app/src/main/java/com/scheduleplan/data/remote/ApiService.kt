package com.scheduleplan.data.remote

import com.scheduleplan.data.remote.dto.ApiResponse
import com.scheduleplan.data.remote.dto.PaginatedData
import com.scheduleplan.data.remote.dto.PlanDto
import com.scheduleplan.data.remote.dto.SyncRequest
import com.scheduleplan.data.remote.dto.SyncResponse
import com.scheduleplan.data.remote.dto.TagDto
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

interface ApiService {

    // --- Plans ---

    @GET("plans")
    suspend fun getPlans(
        @Query("page") page: Int = 1,
        @Query("page_size") pageSize: Int = 50,
        @Query("status") status: String? = null
    ): Response<ApiResponse<PaginatedData<PlanDto>>>

    @POST("plans")
    suspend fun createPlan(@Body plan: PlanDto): Response<ApiResponse<PlanDto>>

    @GET("plans/{id}")
    suspend fun getPlan(@Path("id") id: Long): Response<ApiResponse<PlanDto>>

    @PUT("plans/{id}")
    suspend fun updatePlan(@Path("id") id: Long, @Body plan: PlanDto): Response<ApiResponse<PlanDto>>

    @DELETE("plans/{id}")
    suspend fun deletePlan(@Path("id") id: Long): Response<ApiResponse<Unit>>

    // --- Tags ---

    @GET("tags")
    suspend fun getTags(): Response<ApiResponse<List<TagDto>>>

    @POST("tags")
    suspend fun createTag(@Body tag: TagDto): Response<ApiResponse<TagDto>>

    @PUT("tags/{id}")
    suspend fun updateTag(@Path("id") id: Long, @Body tag: TagDto): Response<ApiResponse<TagDto>>

    @DELETE("tags/{id}")
    suspend fun deleteTag(@Path("id") id: Long): Response<ApiResponse<Unit>>

    // --- Sync ---

    @POST("sync")
    suspend fun syncData(@Body request: SyncRequest): Response<ApiResponse<SyncResponse>>
}
