package com.scheduleplan.data.repository

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.scheduleplan.data.local.dao.AiCacheDao
import com.scheduleplan.data.local.entity.AiCacheEntity
import com.scheduleplan.data.remote.AiApiService
import com.scheduleplan.data.remote.dto.AiNotificationItem
import com.scheduleplan.data.remote.dto.AiProviderData
import com.scheduleplan.data.remote.dto.CalData
import com.scheduleplan.data.remote.dto.DiaryStoryItem
import com.scheduleplan.data.remote.dto.HeartbeatStatus
import com.scheduleplan.data.remote.dto.HeartbeatTriggerResult
import com.scheduleplan.data.remote.dto.HerDiaryItem
import com.scheduleplan.data.remote.dto.MemoryItemDto
import com.scheduleplan.data.remote.dto.NightNoteItem
import com.scheduleplan.data.remote.dto.PushTestResult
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
    private val aiCacheDao: AiCacheDao,
    private val offlineQueue: com.scheduleplan.data.ai.AiOfflineQueue
) {

    private val gson = Gson()

    companion object {
        /** 缓存新鲜窗口：窗口内直接用缓存（秒开）；过期后网络优先，服务端更新才能进 App。 */
        private const val CACHE_TTL_MS = 60_000L
    }

    private fun <T> unwrap(r: retrofit2.Response<com.scheduleplan.data.remote.dto.ApiResponse<T>>): T? {
        if (!r.isSuccessful) {
            throw IOException("HTTP ${r.code()}")
        }
        return r.body()?.data
    }

    /** 读当前缓存值（未命中/解析失败返回 null）。 */
    private suspend fun <T> readCached(key: String, type: java.lang.reflect.Type): T? =
        aiCacheDao.get(key)?.let { e ->
            runCatching { gson.fromJson<T>(e.json, type) }.getOrNull()
        }

    // 注意：allowFetch 必须放在 fetch 之前——trailing lambda 绑定最后一个参数，
    // 否则所有旧调用 `cacheOrFetchList(k, t) { ... }` 的 lambda 会被塞给 Boolean。
    private suspend fun <T> cacheOrFetchList(
        key: String,
        type: java.lang.reflect.Type,
        allowFetch: Boolean = true,
        fetch: suspend () -> List<T>
    ): List<T> {
        val entity = aiCacheDao.get(key)
        val cached = readCached<List<T>>(key, type)
        if (entity != null && System.currentTimeMillis() - entity.updatedAt < CACHE_TTL_MS) {
            return cached ?: emptyList()
        }
        if (!allowFetch) {
            // 离线构建（OfflinePromptBuilder）：缓存过期也绝不碰网络——否则每个请求
            // 干等 connectTimeout（实测 40 秒），直连对话"太慢"的元凶
            return cached ?: emptyList()
        }
        return try {
            val data = fetch()
            writeCache(key, data)
            data
        } catch (e: Exception) {
            // 网络不可达：回退旧缓存（离线兜底），而不是把服务端更新永远挡在 App 外
            cached ?: emptyList()
        }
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
        // 网络失败：回退旧缓存——绝不返回空列表，否则 ViewModel 的 onSuccess
        // 会把离线页面上的缓存数据清空（日记空白/记忆框全空/悄悄话消失）
        readCached<List<T>>(key, type) ?: emptyList()
    }

    private suspend fun <T> cacheOrFetchObject(
        key: String,
        type: java.lang.reflect.Type,
        default: T,
        allowFetch: Boolean = true,
        fetch: suspend () -> T
    ): T {
        val entity = aiCacheDao.get(key)
        val cached = readCached<T>(key, type)
        if (entity != null && System.currentTimeMillis() - entity.updatedAt < CACHE_TTL_MS) {
            return cached ?: default
        }
        if (!allowFetch) {
            // 离线构建：缓存过期也绝不碰网络（见 cacheOrFetchList 注释）
            return cached ?: default
        }
        return try {
            val data = fetch()
            writeCache(key, data)
            data
        } catch (e: Exception) {
            cached ?: default
        }
    }

    private suspend fun <T> writeCache(key: String, data: T) {
        aiCacheDao.upsert(
            AiCacheEntity(
                key = key,
                json = gson.toJson(data),
                updatedAt = System.currentTimeMillis()
            )
        )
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
        // 网络失败：回退旧缓存，绝不返回 default（空字符串/空对象）——
        // 否则记忆页人设框、用户个性化框离线时被清空
        readCached<T>(key, type) ?: default
    }

    suspend fun getWhispers(allowFetch: Boolean = true): List<WhisperItem> = cacheOrFetchList(
        "whispers",
        object : TypeToken<List<WhisperItem>>() {}.type,
        allowFetch = allowFetch,
        fetch = { unwrap(api.getWhispers()).orEmpty() }
    )

    suspend fun refreshWhispers(): List<WhisperItem> = refreshList(
        "whispers",
        object : TypeToken<List<WhisperItem>>() {}.type
    ) { unwrap(api.getWhispers()).orEmpty() }

    /** 离线新增先写缓存并使用负 id 展示；恢复联网后由队列补传。 */
    suspend fun postWhisper(who: String, text: String): List<WhisperItem> = try {
        unwrap(api.postWhisper(mapOf("who" to who, "text" to text)))
        refreshWhispersIfPossible() ?: getWhispers(allowFetch = false)
    } catch (e: Exception) {
        val rowId = offlineQueue.enqueue(
            com.scheduleplan.data.ai.PendingKinds.WHISPER,
            gson.toJson(mapOf("who" to who, "text" to text))
        )
        val optimistic = getWhispers(allowFetch = false) + WhisperItem(
            id = -rowId,
            who = who,
            text = text
        )
        cacheList("whispers", optimistic)
        optimistic
    }

    /** 离线删除立即从缓存隐藏；服务器已有记录则进入删除补传队列。 */
    suspend fun deleteWhisper(id: Long): List<WhisperItem> {
        val updated = getWhispers(allowFetch = false).filterNot { it.id == id }
        cacheList("whispers", updated)
        if (id < 0) {
            offlineQueue.removeById(-id)
            return updated
        }
        return try {
            unwrap(api.deleteWhisper(id))
            refreshWhispersIfPossible() ?: updated
        } catch (e: Exception) {
            offlineQueue.enqueue(
                com.scheduleplan.data.ai.PendingKinds.WHISPER_DELETE,
                gson.toJson(mapOf("id" to id.toString()))
            )
            updated
        }
    }

    // --- 离线写队列访问器（渲染乐观条目 / 删除待传草稿 / 补传） ---

    suspend fun pendingWhispers(): List<WhisperItem> =
        offlineQueue.items(com.scheduleplan.data.ai.PendingKinds.WHISPER).map { row ->
            val payload = gson.fromJson(row.payload, Map::class.java)
            val text = payload["text"]?.toString() ?: ""
            WhisperItem(id = -row.id, who = payload["who"]?.toString() ?: "her", text = text)
        }

    suspend fun pendingHerDiary(): List<HerDiaryItem> =
        offlineQueue.items(com.scheduleplan.data.ai.PendingKinds.HERS).map { row ->
            val text = gson.fromJson(row.payload, Map::class.java)["text"]?.toString() ?: ""
            HerDiaryItem(id = -row.id, text = text)
        }

    suspend fun pendingQuotes(): List<QuoteItem> =
        offlineQueue.items(com.scheduleplan.data.ai.PendingKinds.QUOTE).map { row ->
            val quote = gson.fromJson(row.payload, Map::class.java)["quote"]?.toString() ?: ""
            QuoteItem(id = -row.id, quote = quote)
        }

    /** 删除一条还没补传的离线草稿（tempId 为负数，取绝对值即队列行 id）。 */
    suspend fun removePendingWrite(kind: String, tempId: Long) =
        offlineQueue.removeById(-tempId)

    /** 联网补传所有离线草稿；全清返回 true。 */
    suspend fun flushOfflineWrites(): Boolean = offlineQueue.flush()

    private suspend fun refreshWhispersIfPossible(): List<WhisperItem>? =
        try {
            val list = unwrap(api.getWhispers()).orEmpty()
            cacheList("whispers", list)
            list
        } catch (e: Exception) {
            null
        }

    suspend fun getCal(year: Int, month: Int, allowFetch: Boolean = true): CalData = cacheOrFetchObject(
        "cal",
        CalData::class.java,
        CalData(),
        allowFetch = allowFetch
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

    suspend fun getDiaryStories(allowFetch: Boolean = true): List<DiaryStoryItem> = cacheOrFetchList(
        "diary_timeline",
        object : TypeToken<List<DiaryStoryItem>>() {}.type,
        allowFetch = allowFetch
    ) { unwrap(api.getDiaryStories()).orEmpty() }

    suspend fun refreshDiaryStories(): List<DiaryStoryItem> = refreshList(
        "diary_timeline",
        object : TypeToken<List<DiaryStoryItem>>() {}.type
    ) { unwrap(api.getDiaryStories()).orEmpty() }

    suspend fun getHerDiary(allowFetch: Boolean = true): List<HerDiaryItem> = cacheOrFetchList(
        "diary_hers",
        object : TypeToken<List<HerDiaryItem>>() {}.type,
        allowFetch = allowFetch
    ) { unwrap(api.getDiaryHers()).orEmpty() }

    suspend fun refreshHerDiary(): List<HerDiaryItem> = refreshList(
        "diary_hers",
        object : TypeToken<List<HerDiaryItem>>() {}.type
    ) { unwrap(api.getDiaryHers()).orEmpty() }

    suspend fun getNightNotes(allowFetch: Boolean = true): List<NightNoteItem> = cacheOrFetchList(
        "diary_night",
        object : TypeToken<List<NightNoteItem>>() {}.type,
        allowFetch = allowFetch
    ) { unwrap(api.getDiaryNight()).orEmpty() }

    suspend fun refreshNightNotes(): List<NightNoteItem> = refreshList(
        "diary_night",
        object : TypeToken<List<NightNoteItem>>() {}.type
    ) { unwrap(api.getDiaryNight()).orEmpty() }

    suspend fun getQuotes(allowFetch: Boolean = true): List<QuoteItem> = cacheOrFetchList(
        "diary_quotes",
        object : TypeToken<List<QuoteItem>>() {}.type,
        allowFetch = allowFetch
    ) { unwrap(api.getDiaryQuotes()).orEmpty() }

    suspend fun refreshQuotes(): List<QuoteItem> = refreshList(
        "diary_quotes",
        object : TypeToken<List<QuoteItem>>() {}.type
    ) { unwrap(api.getDiaryQuotes()).orEmpty() }

    /** 记一条到你的本子；成功后刷新缓存并返回最新列表，失败入离线队列返回 null。 */
    suspend fun postHerDiary(text: String): List<HerDiaryItem>? = try {
        unwrap(api.postHerDiary(mapOf("text" to text)))
        refreshHerDiaryIfPossible()
    } catch (e: Exception) {
        offlineQueue.enqueue(com.scheduleplan.data.ai.PendingKinds.HERS, """{"text":${gson.toJson(text)}}""")
        null
    }

    suspend fun deleteHerDiary(id: Long): List<HerDiaryItem>? = try {
        unwrap(api.deleteHerDiary(id))
        refreshHerDiaryIfPossible()
    } catch (e: Exception) {
        null
    }

    suspend fun deleteNightNote(id: Long): List<NightNoteItem>? = try {
        unwrap(api.deleteNightNote(id))
        refreshNightNotesIfPossible()
    } catch (e: Exception) {
        null
    }

    suspend fun postQuote(quote: String, note: String?): List<QuoteItem>? = try {
        unwrap(api.postQuote(mapOf("quote" to quote, "note" to (note ?: ""))))
        refreshQuotesIfPossible()
    } catch (e: Exception) {
        offlineQueue.enqueue(com.scheduleplan.data.ai.PendingKinds.QUOTE, """{"quote":${gson.toJson(quote)}}""")
        null
    }

    suspend fun deleteQuote(id: Long): List<QuoteItem>? = try {
        unwrap(api.deleteQuote(id))
        refreshQuotesIfPossible()
    } catch (e: Exception) {
        null
    }

    /**
     * 变更后的列表回读：成功时返回最新数据并更新缓存；失败时返回 null
     * （而不是把空列表写进缓存、把界面清空）。
     */
    private suspend fun refreshHerDiaryIfPossible(): List<HerDiaryItem>? =
        try {
            val list = unwrap(api.getDiaryHers()).orEmpty()
            cacheList("diary_hers", list)
            list
        } catch (e: Exception) {
            null
        }

    private suspend fun refreshNightNotesIfPossible(): List<NightNoteItem>? =
        try {
            val list = unwrap(api.getDiaryNight()).orEmpty()
            cacheList("diary_night", list)
            list
        } catch (e: Exception) {
            null
        }

    private suspend fun refreshQuotesIfPossible(): List<QuoteItem>? =
        try {
            val list = unwrap(api.getDiaryQuotes()).orEmpty()
            cacheList("diary_quotes", list)
            list
        } catch (e: Exception) {
            null
        }

    private suspend fun <T> cacheList(key: String, data: List<T>) {
        aiCacheDao.upsert(
            AiCacheEntity(
                key = key,
                json = gson.toJson(data),
                updatedAt = System.currentTimeMillis()
            )
        )
    }

    suspend fun getMemories(allowFetch: Boolean = true): List<MemoryItemDto> = cacheOrFetchList(
        "memories",
        object : TypeToken<List<MemoryItemDto>>() {}.type,
        allowFetch = allowFetch,
        fetch = { unwrap(api.getMemories()).orEmpty() }
    )

    suspend fun refreshMemories(): List<MemoryItemDto> = refreshList(
        "memories",
        object : TypeToken<List<MemoryItemDto>>() {}.type
    ) { unwrap(api.getMemories()).orEmpty() }

    /** 新记忆先写进本地列表；离线时使用负 id 标识待补传的乐观条目。 */
    suspend fun createMemory(
        title: String,
        content: String,
        importance: Int,
        layer: String = layerForImportance(importance),
        status: String = "pending",
        injectionEnabled: Boolean = false
    ): List<MemoryItemDto> {
        val cached = getMemories(allowFetch = false)
        val normalizedImportance = importanceForLayer(layer, importance)
        return try {
            unwrap(api.createMemory(mapOf(
                "title" to title,
                "content" to content,
                "importance" to normalizedImportance,
                "layer" to layer,
                "status" to status,
                "injection_enabled" to injectionEnabled,
                "source_message_ids" to emptyList<Long>()
            )))
            refreshMemories()
        } catch (e: Exception) {
            val rowId = offlineQueue.enqueue(
                com.scheduleplan.data.ai.PendingKinds.MEMORY_CREATE,
                gson.toJson(mapOf(
                    "title" to title,
                    "content" to content,
                    "importance" to normalizedImportance,
                    "layer" to layer,
                    "status" to status,
                    "injection_enabled" to injectionEnabled,
                    "source_message_ids" to emptyList<Long>()
                ))
            )
            val optimistic = cached + MemoryItemDto(
                id = -rowId,
                type = "memory",
                content = content,
                title = title,
                importance = normalizedImportance,
                layer = layer,
                status = status,
                injectionEnabled = injectionEnabled
            )
            cacheList("memories", optimistic)
            optimistic
        }
    }

    /** 编辑先更新 Room 缓存；断网时把最终字段写入补传队列。 */
    suspend fun updateMemory(memory: MemoryItemDto): List<MemoryItemDto> {
        val updated = getMemories(allowFetch = false).map {
            if (it.id == memory.id) memory else it
        }
        cacheList("memories", updated)
        if (memory.id < 0) return updated
        val payload = mapOf(
            "id" to memory.id,
            "title" to (memory.title?.takeIf { it.isNotBlank() } ?: memory.content.take(120)),
            "content" to memory.content,
            "importance" to memory.importance,
            "layer" to if (memory.layer.isBlank()) layerForImportance(memory.importance) else memory.layer,
            "status" to memory.status,
            "injection_enabled" to memory.injectionEnabled,
            "source_message_ids" to memory.sourceMessageIds
        )
        try {
            unwrap(api.updateMemory(memory.id, payload))
        } catch (e: Exception) {
            offlineQueue.replace(
                com.scheduleplan.data.ai.PendingKinds.MEMORY_UPDATE,
                gson.toJson(payload)
            )
        }
        return updated
    }

    private fun layerForImportance(importance: Int): String = when {
        importance >= 5 -> "L3"
        importance >= 3 -> "L2"
        else -> "L1"
    }

    private fun importanceForLayer(layer: String, fallback: Int): Int = when (layer) {
        "L1" -> 2
        "L2" -> 4
        "L3" -> 5
        else -> fallback
    }

    /** 删除同样先更新缓存；待补传的新记忆直接撤销对应创建任务。 */
    suspend fun deleteMemory(id: Long): List<MemoryItemDto> {
        val updated = getMemories(allowFetch = false).filterNot { it.id == id }
        cacheList("memories", updated)
        if (id < 0) {
            offlineQueue.removeById(-id)
            return updated
        }
        try {
            unwrap(api.deleteMemory(id))
        } catch (e: Exception) {
            offlineQueue.enqueue(
                com.scheduleplan.data.ai.PendingKinds.MEMORY_DELETE,
                gson.toJson(mapOf("id" to id.toString()))
            )
        }
        return updated
    }

    suspend fun getPersona(allowFetch: Boolean = true): String = cacheOrFetchObject(
        "persona",
        String::class.java,
        "",
        allowFetch = allowFetch,
        fetch = { unwrap(api.getPersona())?.content ?: "" }
    )

    suspend fun refreshPersona(): String = refreshObject(
        "persona",
        String::class.java,
        ""
    ) { unwrap(api.getPersona())?.content ?: "" }

    suspend fun updatePersona(content: String) {
        writeCache("persona", content)
        try {
            unwrap(api.updatePersona(mapOf("content" to content)))
        } catch (e: Exception) {
            offlineQueue.replace(
                com.scheduleplan.data.ai.PendingKinds.PERSONA,
                gson.toJson(mapOf("content" to content))
            )
        }
    }

    /** 后端是否可达（心跳状态接口含 DB 查询，可作存活探测）。 */
    suspend fun isBackendHealthy(): Boolean = try {
        api.getHeartbeat().isSuccessful
    } catch (e: Exception) {
        false
    }

    suspend fun getProvider(): AiProviderData? = unwrap(api.getProvider())

    suspend fun setProvider(provider: String): AiProviderData? =
        unwrap(api.setProvider(mapOf("provider" to provider)))

    suspend fun getHeartbeatStatus(): HeartbeatStatus? =
        unwrap(api.getHeartbeat())

    suspend fun setHeartbeat(on: Boolean, pushOn: Boolean? = null): HeartbeatStatus? =
        unwrap(api.setHeartbeat(on, pushOn))

    suspend fun triggerHeartbeat(): HeartbeatTriggerResult? =
        unwrap(api.triggerHeartbeat())

    suspend fun testPush(): PushTestResult? =
        unwrap(api.testPush())

    suspend fun getNotifications(since: Long = 0): List<AiNotificationItem> =
        unwrap(api.getNotifications(since)).orEmpty()

    suspend fun getUserProfile(allowFetch: Boolean = true): UserProfileData = cacheOrFetchObject(
        "user_profile",
        UserProfileData::class.java,
        UserProfileData(),
        allowFetch = allowFetch,
        fetch = { unwrap(api.getUserProfile()) ?: UserProfileData() }
    )

    suspend fun refreshUserProfile(): UserProfileData = refreshObject(
        "user_profile",
        UserProfileData::class.java,
        UserProfileData()
    ) { unwrap(api.getUserProfile()) ?: UserProfileData() }

    suspend fun updateUserProfile(profile: UserProfileData) {
        // 先落缓存，离线时编辑立即可见且离线直连上下文能直接读到新称呼。
        writeCache("user_profile", profile)
        val payload = mapOf(
            "nickname" to profile.nickname,
            "relationship" to profile.relationship,
            "preferences" to profile.preferences,
            "habits" to profile.habits,
            "notes" to profile.notes
        )
        try {
            unwrap(api.updateUserProfile(payload))
        } catch (e: Exception) {
            offlineQueue.replace(
                com.scheduleplan.data.ai.PendingKinds.USER_PROFILE,
                gson.toJson(payload)
            )
        }
    }
}
