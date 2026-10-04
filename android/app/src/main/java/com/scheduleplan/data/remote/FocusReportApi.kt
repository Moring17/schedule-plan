package com.scheduleplan.data.remote

import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.*

/** Separate from the frozen E3 ingestion contract; writes are explicit user actions. */
interface FocusReportApi {
    @GET("focus/tag-report") suspend fun report(@Query("primary_tag_ids") tags: String,
        @Query("date_from") from: String, @Query("date_to") to: String): Response<ResponseBody>
    @POST("focus/advice") suspend fun create(@Body body: RequestBody): Response<ResponseBody>
    @GET("focus/advice/{id}") suspend fun advice(@Path("id") id: Long): Response<ResponseBody>
    @POST("focus/advice/{id}/decision") suspend fun decide(@Path("id") id: Long,
        @Body body: RequestBody): Response<ResponseBody>
    @POST("focus/advice/{id}/applications") suspend fun apply(@Path("id") id: Long,
        @Body body: RequestBody): Response<ResponseBody>
}
