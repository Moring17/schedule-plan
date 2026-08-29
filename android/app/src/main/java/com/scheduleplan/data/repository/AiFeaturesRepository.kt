package com.scheduleplan.data.repository

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.scheduleplan.data.local.dao.AiCacheDao
import com.scheduleplan.data.local.entity.AiCacheEntity
import com.scheduleplan.data.remote.AiApiService
import com.scheduleplan.data.remote.dto.AiNotificationItem
import com.scheduleplan.data.remote.dto.CalData
import com.scheduleplan.data.remote.dto.DiaryStoryItem
import com.scheduleplan.data.remote.dto.HeartbeatStatus
import com.scheduleplan.data.remote.dto.HeartbeatTriggerResult
import com.scheduleplan.data.remote.dto.HerDiaryItem
import com.scheduleplan.data.remote.dto.MemoryItemDto
import com.scheduleplan.data.remote.dto.NightNoteItem
import com.scheduleplan.data.remote.dto.QuoteItem
import com.scheduleplan.data.remote.dto.UserProfileData
import com.scheduleplan.data.remote.dto.WhisperItem
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** 悄悄话 / 日历 / 日记 / 记忆与人设的 UI 数据访问（网络优先，失败回退本地缓存）。 */
@Singleton
class AiFeaturesRepository @Inject constructor(
    private val api: AiApiService,
    private val aiCacheDao: AiCacheDao
) {

    private val gson = Gson()

    private fun <T> unwrap(r: retrofit2.Response<com.scheduleplan.data.remote.dto.ApiResponse<T>>): T? {
        if (!r.isSuccessful) {
            throw IOException("HTTP ${r.code()}")
        }
        return r.body()?.data
    }

    private suspend fun <T> cacheOrFetchList(
        key: String,
        type: java.lang.reflect.Type,
        fetch: suspend () -> List<T>
    ): List<T> {
        aiCacheDao.getJson(key)?.let { cached ->
            runCatching { gson.fromJson<List<T>>(cached, type) }.getOrNull()?.let {
                return it
            }
        }
        return refreshList(key, type, fetch)
    }

    private suspend fun <T> refreshList(
        key: String,
        type: java.lang.reflect.Type,
        fetch: suspend () -> List<T>
    ): List<T> = try {
        val data = fetch()
        aiCacheDao.upsert(
            AiCacheEntity(
                key = key,
                json = gson.toJson(data),
                updatedAt = System.currentTimeMillis()
            )
        )
        data
    } catch (e: Exception) {
        emptyList()
    }

    private suspend fun <T> cacheOrFetchObject(
        key: String,
        type: java.lang.reflect.Type,
        default: T,
        fetch: suspend () -> T
    ): T {
        aiCacheDao.getJson(key)?.let { cached ->
            runCatching { gson.fromJson<T>(cached, type) }.getOrNull()?.let {
                return it
            }
        }
        return refreshObject(key, type, default, fetch)
    }

    private suspend fun <T> refreshObject(
        key: String,
        type: java.lang.reflect.Type,
        default: T,
        fetch: suspend () -> T
    ): T = try {
        val data = fetch()
        aiCacheDao.upsert(
            AiCacheEntity(
                key = key,
                json = gson.toJson(data),
                updatedAt = System.currentTimeMillis()
            )
        )
        data
    } catch (e: Exception) {
        default
    }

    suspend fun getWhispers(): List<WhisperItem> = cacheOrFetchList(
        "whispers",
        object : TypeToken<List<WhisperItem>>() {}.type
    ) { unwrap(api.getWhispers()).orEmpty() }

    suspend fun refreshWhispers(): List<WhisperItem> = refreshList(
        "whispers",
        object : TypeToken<List<WhisperItem>>() {}.type
    ) { unwrap(api.getWhispers()).orEmpty() }

    suspend fun postWhisper(who: String, text: String) {
        api.postWhisper(mapOf("who" to who, "text" to text))
    }

    suspend fun deleteWhisper(id: Long) {
        api.deleteWhisper(id)
    }

    suspend fun getCal(year: Int, month: Int): CalData = cacheOrFetchObject(
        "cal",
        CalData::class.java,
        CalData()
    ) { unwrap(api.getCal(year, month)) ?: CalData() }

    suspend fun refreshCal(year: Int, month: Int): CalData = refreshObject(
        "cal",
        CalData::class.java,
        CalData()
    ) { unwrap(api.getCal(year, month)) ?: CalData() }

    suspend fun addCalEvent(date: String, text: String, time: String?) {
        api.postCalEvent(
            mapOf(
                "date" to date,
                "text" to text,
                "time" to (time ?: ""),
                "yearly" to false,
                "special" to false
            )
        )
    }

    suspend fun deleteCalEvent(id: Long) {
        api.deleteCalEvent(id)
    }

    suspend fun setMood(date: String, mood: String, note: String? = null) {
        api.putMood(mapOf("date" to date, "mood" to mood, "note" to (note ?: "")))
    }

    suspend fun getDiaryStories(): List<DiaryStoryItem> = cacheOrFetchList(
        "diary_timeline",
        object : TypeToken<List<DiaryStoryItem>>() {}.type
    ) { unwrap(api.getDiaryStories()).orEmpty() }

    suspend fun refreshDiaryStories(): List<DiaryStoryItem> = refreshList(
        "diary_timeline",
        object : TypeToken<List<DiaryStoryItem>>() {}.type
    ) { unwrap(api.getDiaryStories()).orEmpty() }

    suspend fun getHerDiary(): List<HerDiaryItem> = cacheOrFetchList(
        "diary_hers",
        object : TypeToken<List<HerDiaryItem>>() {}.type
    ) { unwrap(api.getDiaryHers()).orEmpty() }

    suspend fun refreshHerDiary(): List<HerDiaryItem> = refreshList(
        "diary_hers",
        object : TypeToken<List<HerDiaryItem>>() {}.type
    ) { unwrap(api.getDiaryHers()).orEmpty() }

    suspend fun getNightNotes(): List<NightNoteItem> = cacheOrFetchList(
        "diary_night",
        object : TypeToken<List<NightNoteItem>>() {}.type
    ) { unwrap(api.getDiaryNight()).orEmpty() }

    suspend fun refreshNightNotes(): List<NightNoteItem> = refreshList(
        "diary_night",
        object : TypeToken<List<NightNoteItem>>() {}.type
    ) { unwrap(api.getDiaryNight()).orEmpty() }

    suspend fun getQuotes(): List<QuoteItem> = cacheOrFetchList(
        "diary_quotes",
        object : TypeToken<List<QuoteItem>>() {}.type
    ) { unwrap(api.getDiaryQuotes()).orEmpty() }

    suspend fun refreshQuotes(): List<QuoteItem> = refreshList(
        "diary_quotes",
        object : TypeToken<List<QuoteItem>>() {}.type
    ) { unwrap(api.getDiaryQuotes()).orEmpty() }

    suspend fun postHerDiary(text: String) {
        api.postHerDiary(mapOf("text" to text))
    }

    suspend fun postQuote(quote: String, note: String?) {
        api.postQuote(mapOf("quote" to quote, "note" to (note ?: "")))
    }

    suspend fun deleteQuote(id: Long) {
        api.deleteQuote(id)
    }

    suspend fun getMemories(): List<MemoryItemDto> = cacheOrFetchList(
        "memories",
        object : TypeToken<List<MemoryItemDto>>() {}.type
    ) { unwrap(api.getMemories()).orEmpty() }

    suspend fun refreshMemories(): List<MemoryItemDto> = refreshList(
        "memories",
        object : TypeToken<List<MemoryItemDto>>() {}.type
    ) { unwrap(api.getMemories()).orEmpty() }

    suspend fun createMemory(content: String, importance: Int) {
        api.createMemory(mapOf("content" to content, "importance" to importance))
    }

    suspend fun deleteMemory(id: Long) {
        api.deleteMemory(id)
    }

    suspend fun getPersona(): String = cacheOrFetchObject(
        "persona",
        String::class.java,
        ""
    ) { unwrap(api.getPersona())?.content ?: "" }

    suspend fun refreshPersona(): String = refreshObject(
        "persona",
        String::class.java,
        ""
    ) { unwrap(api.getPersona())?.content ?: "" }

    suspend fun updatePersona(content: String) {
        api.updatePersona(mapOf("content" to content))
    }

    /** 后端是否可达（心跳状态接口含 DB 查询，可作存活探测）。 */
    suspend fun isBackendHealthy(): Boolean = try {
        api.getHeartbeat().isSuccessful
    } catch (e: Exception) {
        false
    }

    suspend fun getHeartbeatStatus(): HeartbeatStatus? =
        unwrap(api.getHeartbeat())

    suspend fun setHeartbeat(on: Boolean, pushOn: Boolean? = null): HeartbeatStatus? =
        unwrap(api.setHeartbeat(on, pushOn))

    suspend fun triggerHeartbeat(): HeartbeatTriggerResult? =
        unwrap(api.triggerHeartbeat())

    suspend fun getNotifications(since: Long = 0): List<AiNotificationItem> =
        unwrap(api.getNotifications(since)).orEmpty()

    suspend fun getUserProfile(): UserProfileData = cacheOrFetchObject(
        "user_profile",
        UserProfileData::class.java,
        UserProfileData()
    ) { unwrap(api.getUserProfile()) ?: UserProfileData() }

    suspend fun refreshUserProfile(): UserProfileData = refreshObject(
        "user_profile",
        UserProfileData::class.java,
        UserProfileData()
    ) { unwrap(api.getUserProfile()) ?: UserProfileData() }

    suspend fun updateUserProfile(profile: UserProfileData) {
        api.updateUserProfile(
            mapOf(
                "nickname" to profile.nickname,
                "relationship" to profile.relationship,
                "preferences" to profile.preferences,
                "habits" to profile.habits,
                "notes" to profile.notes
            )
        )
    }
}
