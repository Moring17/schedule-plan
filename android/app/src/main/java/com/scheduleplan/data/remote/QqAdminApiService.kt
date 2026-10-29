package com.scheduleplan.data.remote

import com.google.gson.JsonObject
import retrofit2.Response
import retrofit2.http.GET
import retrofit2.http.PATCH
import retrofit2.http.Body
import retrofit2.http.Path
import retrofit2.http.Query

interface QqAdminApiService {
    @GET("qq-admin/capabilities") suspend fun capabilities(): Response<JsonObject>
    @GET("qq-admin/overview")
    suspend fun overview(): Response<JsonObject>
    @GET("qq-admin/runtime") suspend fun runtime(@Query("conversation") scope: String): Response<JsonObject>
    @PATCH("qq-admin/settings") suspend fun settings(@Body body: JsonObject): Response<JsonObject>
    @PATCH("qq-admin/upgrade") suspend fun upgrade(@Body body: JsonObject): Response<JsonObject>
    @PATCH("qq-admin/targets/{kind}/{id}")
    suspend fun target(@Path("kind") kind: String, @Path("id") id: String, @Body body: JsonObject): Response<JsonObject>
    @GET("qq-admin/group-auto") suspend fun groupAuto(@Query("conversation") scope: String): Response<JsonObject>
    @PATCH("qq-admin/group-auto") suspend fun groupAuto(@Query("conversation") scope: String, @Body body: JsonObject): Response<JsonObject>
    @GET("qq-admin/context") suspend fun context(@Query("conversation") scope: String): Response<JsonObject>
    @PATCH("qq-admin/context") suspend fun context(@Query("conversation") scope: String, @Body body: JsonObject): Response<JsonObject>
    @GET("qq-admin/participation") suspend fun participation(@Query("conversation") scope: String): Response<JsonObject>
}
