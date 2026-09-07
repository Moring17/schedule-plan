package com.scheduleplan.data.remote

import com.scheduleplan.data.remote.dto.AiHistoryItem
import com.scheduleplan.data.remote.dto.AiNotificationItem
import com.scheduleplan.data.remote.dto.AiProviderData
import com.scheduleplan.data.remote.dto.ApiResponse
import com.scheduleplan.data.remote.dto.CalData
import com.scheduleplan.data.remote.dto.DiaryStoryItem
import com.scheduleplan.data.remote.dto.HeartbeatStatus
import com.scheduleplan.data.remote.dto.HeartbeatTriggerResult
import com.scheduleplan.data.remote.dto.HerDiaryItem
import com.scheduleplan.data.remote.dto.MemoryCreatedDto
import com.scheduleplan.data.remote.dto.MemoryItemDto
import com.scheduleplan.data.remote.dto.NightNoteItem
import com.scheduleplan.data.remote.dto.PersonaData
import com.scheduleplan.data.remote.dto.PushTestResult
import com.scheduleplan.data.remote.dto.QuoteItem
import com.scheduleplan.data.remote.dto.UserProfileData
import com.scheduleplan.data.remote.dto.WhisperItem
import retrofit2.Response
import retrofit2.http.Body
import retrofit2.http.DELETE
import retrofit2.http.GET
import retrofit2.http.POST
import retrofit2.http.PUT
import retrofit2.http.Path
import retrofit2.http.Query

interface AiApiService {

    @GET("ai/history")
    suspend fun getHistory(
        @Query("session_id") sessionId: String = "home",
        @Query("limit") limit: Int = 50
    ): Response<ApiResponse<List<AiHistoryItem>>>

    /** 离线直连消息补录（服务端按内容去重，重传安全）。 */
    @POST("ai/history/import")
    suspend fun importHistory(@Body body: Map<String, @JvmSuppressWildcards Any>): Response<ApiResponse<Map<String, Int>>>

    // --- 悄悄话 ---

    @GET("ai/whispers")
    suspend fun getWhispers(): Response<ApiResponse<List<WhisperItem>>>

    @POST("ai/whispers")
    suspend fun postWhisper(@Body body: Map<String, @JvmSuppressWildcards Any>): Response<ApiResponse<Unit>>

    @DELETE("ai/whispers/{id}")
    suspend fun deleteWhisper(@Path("id") id: Long): Response<ApiResponse<Unit>>

    // --- 日历 ---

    @GET("ai/cal")
    suspend fun getCal(
        @Query("year") year: Int,
        @Query("month") month: Int
    ): Response<ApiResponse<CalData>>

    @POST("ai/cal/events")
    suspend fun postCalEvent(@Body body: Map<String, @JvmSuppressWildcards Any>): Response<ApiResponse<Unit>>

    @DELETE("ai/cal/events/{id}")
    suspend fun deleteCalEvent(@Path("id") id: Long): Response<ApiResponse<Unit>>

    @PUT("ai/cal/mood")
    suspend fun putMood(@Body body: Map<String, @JvmSuppressWildcards Any>): Response<ApiResponse<Unit>>

    // --- 日记 ---

    @GET("ai/diary")
    suspend fun getDiaryStories(
        @Query("view") view: String = "timeline"
    ): Response<ApiResponse<List<DiaryStoryItem>>>

    @GET("ai/diary")
    suspend fun getDiaryHers(
        @Query("view") view: String = "hers"
    ): Response<ApiResponse<List<HerDiaryItem>>>

    @GET("ai/diary")
    suspend fun getDiaryNight(
        @Query("view") view: String = "night"
    ): Response<ApiResponse<List<NightNoteItem>>>

    @GET("ai/diary")
    suspend fun getDiaryQuotes(
        @Query("view") view: String = "quotes"
    ): Response<ApiResponse<List<QuoteItem>>>

    @POST("ai/diary/hers")
    suspend fun postHerDiary(@Body body: Map<String, String>): Response<ApiResponse<Unit>>

    @DELETE("ai/diary/hers/{id}")
    suspend fun deleteHerDiary(@Path("id") id: Long): Response<ApiResponse<Unit>>

    @DELETE("ai/diary/night/{id}")
    suspend fun deleteNightNote(@Path("id") id: Long): Response<ApiResponse<Unit>>

    @POST("ai/diary/quotes")
    suspend fun postQuote(@Body body: Map<String, @JvmSuppressWildcards Any>): Response<ApiResponse<Unit>>

    @DELETE("ai/diary/quotes/{id}")
    suspend fun deleteQuote(@Path("id") id: Long): Response<ApiResponse<Unit>>

    // --- 记忆与人设 ---

    @GET("ai/memories")
    suspend fun getMemories(): Response<ApiResponse<List<MemoryItemDto>>>

    @POST("ai/memories")
    suspend fun createMemory(@Body body: Map<String, @JvmSuppressWildcards Any>): Response<ApiResponse<MemoryCreatedDto>>

    @PUT("ai/memories/{id}")
    suspend fun updateMemory(
        @Path("id") id: Long,
        @Body body: Map<String, @JvmSuppressWildcards Any>
    ): Response<ApiResponse<MemoryItemDto>>

    @DELETE("ai/memories/{id}")
    suspend fun deleteMemory(@Path("id") id: Long): Response<ApiResponse<Unit>>

    @GET("ai/persona")
    suspend fun getPersona(): Response<ApiResponse<PersonaData>>

    @PUT("ai/persona")
    suspend fun updatePersona(@Body body: Map<String, String>): Response<ApiResponse<Unit>>

    // --- 用户个性化 ---

    @GET("ai/user-profile")
    suspend fun getUserProfile(): Response<ApiResponse<UserProfileData>>

    @PUT("ai/user-profile")
    suspend fun updateUserProfile(@Body body: Map<String, String>): Response<ApiResponse<Unit>>

    // --- 模型连接 ---

    @GET("ai/provider")
    suspend fun getProvider(): Response<ApiResponse<AiProviderData>>

    @PUT("ai/provider")
    suspend fun setProvider(@Body body: Map<String, String>): Response<ApiResponse<AiProviderData>>

    // --- 心跳与通知 ---

    @GET("ai/heartbeat")
    suspend fun getHeartbeat(): Response<ApiResponse<HeartbeatStatus>>

    @POST("ai/heartbeat")
    suspend fun setHeartbeat(
        @Query("on") on: Boolean,
        @Query("push_on") pushOn: Boolean? = null
    ): Response<ApiResponse<HeartbeatStatus>>

    @POST("ai/heartbeat/trigger")
    suspend fun triggerHeartbeat(): Response<ApiResponse<HeartbeatTriggerResult>>

    @POST("ai/push/test")
    suspend fun testPush(): Response<ApiResponse<PushTestResult>>

    @GET("ai/notifications")
    suspend fun getNotifications(
        @Query("since") since: Long = 0
    ): Response<ApiResponse<List<AiNotificationItem>>>
}
