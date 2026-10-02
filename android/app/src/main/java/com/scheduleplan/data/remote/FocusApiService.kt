package com.scheduleplan.data.remote

import okhttp3.RequestBody
import okhttp3.ResponseBody
import retrofit2.Response
import retrofit2.http.*

interface FocusApiService {
    @PUT("focus/sessions/{id}")
    suspend fun putManifest(@Path("id") id: String, @Body body: RequestBody): Response<ResponseBody>
    @PUT("focus/sessions/{id}/chunks/{type}/{index}")
    suspend fun putChunk(@Path("id") id: String, @Path("type") type: String,
        @Path("index") index: Int, @Body body: RequestBody): Response<ResponseBody>
    @GET("focus/sessions/{id}/sync-status")
    suspend fun status(@Path("id") id: String): Response<ResponseBody>
}
