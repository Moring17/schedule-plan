package com.scheduleplan.data.repository

import com.scheduleplan.data.ai.AiOfflineQueue
import com.scheduleplan.data.local.dao.AiCacheDao
import com.scheduleplan.data.local.dao.AiPendingWriteDao
import com.scheduleplan.data.local.entity.AiCacheEntity
import com.scheduleplan.data.local.entity.AiPendingWriteEntity
import com.scheduleplan.data.remote.AiApiService
import com.scheduleplan.data.remote.dto.UserProfileData
import java.io.IOException
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

/**
 * 回归：离线刷新不得清空缓存数据（排障 4.45）。
 *
 * 复现链：进页先读缓存（有数据）→ 后台 refresh* 并行刷新 → 离线网络失败 →
 * 旧实现 refreshList/refreshObject 的 catch 返回空列表/默认值 → ViewModel 的
 * onSuccess 用空结果覆盖缓存 → 日记页空白、记忆页框内全无内容、悄悄话消失。
 */
class AiFeaturesRepositoryOfflineRefreshTest {

    /** 内存版 AiCacheDao（Room 接口的 JVM 替身）。 */
    private class FakeCacheDao : AiCacheDao {
        val store = mutableMapOf<String, AiCacheEntity>()
        override suspend fun getJson(key: String): String? = store[key]?.json
        override suspend fun get(key: String): AiCacheEntity? = store[key]
        override suspend fun upsert(entity: AiCacheEntity) {
            store[entity.key] = entity
        }
        override suspend fun clearAll() {
            store.clear()
        }
    }

    /** 内存版 AiPendingWriteDao。 */
    private class FakePendingDao : AiPendingWriteDao {
        val rows = mutableListOf<AiPendingWriteEntity>()
        override suspend fun getByKind(kind: String): List<AiPendingWriteEntity> =
            rows.filter { it.kind == kind }
        override suspend fun getAll(): List<AiPendingWriteEntity> = rows
        override suspend fun insert(row: AiPendingWriteEntity): Long {
            rows.add(row.copy(id = rows.size + 1L))
            return row.id
        }
        override suspend fun deleteById(id: Long) {
            rows.removeAll { it.id == id }
        }
        override suspend fun deleteByKind(kind: String) {
            rows.removeAll { it.kind == kind }
        }
    }

    /** 全离线 ApiService：任何方法都抛 IOException，模拟后端不可达。 */
    private fun offlineApi(): AiApiService {
        val handler = java.lang.reflect.InvocationHandler { _, _, _ ->
            throw IOException("offline")
        }
        return Proxy.newProxyInstance(
            AiApiService::class.java.classLoader,
            arrayOf(AiApiService::class.java),
            handler
        ) as AiApiService
    }

    private fun repository(api: AiApiService, cache: AiCacheDao): AiFeaturesRepository =
        AiFeaturesRepository(
            api = api,
            aiCacheDao = cache,
            offlineQueue = AiOfflineQueue(FakePendingDao(), api)
        )

    // ---------- refreshList：悄悄话 / 日记 / 记忆列表 ----------

    @Test
    fun refreshWhispers_keepsCachedData_whenOffline() = runBlocking {
        val cache = FakeCacheDao().apply {
            upsert(AiCacheEntity("whispers", """[{"id":1,"who":"her","text":"记得的悄悄话"}]""", 0L))
        }
        val repo = repository(offlineApi(), cache)

        val result = repo.refreshWhispers()

        assertEquals("离线刷新失败应回退缓存而非返回空列表", 1, result.size)
        assertEquals("记得的悄悄话", result[0].text)
    }

    @Test
    fun refreshDiaryStories_keepsCachedData_whenOffline() = runBlocking {
        val cache = FakeCacheDao().apply {
            upsert(
                AiCacheEntity(
                    "diary_timeline",
                    """[{"id":1,"date":"2026-08-31","content":"今天记了一笔"}]""",
                    0L
                )
            )
        }
        val repo = repository(offlineApi(), cache)

        val result = repo.refreshDiaryStories()

        assertEquals(1, result.size)
        assertEquals("今天记了一笔", result[0].content)
    }

    @Test
    fun refreshMemories_keepsCachedData_whenOffline() = runBlocking {
        val cache = FakeCacheDao().apply {
            upsert(
                AiCacheEntity(
                    "memories",
                    """[{"id":1,"type":"profile","content":"用户是男生","importance":5}]""",
                    0L
                )
            )
        }
        val repo = repository(offlineApi(), cache)

        val result = repo.refreshMemories()

        assertEquals(1, result.size)
        assertEquals("用户是男生", result[0].content)
    }

    // ---------- refreshObject：人设 / 用户个性化 ----------

    @Test
    fun refreshPersona_keepsCachedData_whenOffline() = runBlocking {
        val cache = FakeCacheDao().apply {
            upsert(AiCacheEntity("persona", "\"小棠：一只会说话的猫\"", 0L))
        }
        val repo = repository(offlineApi(), cache)

        val result = repo.refreshPersona()

        assertEquals("离线刷新失败应回退缓存人设而非空字符串", "小棠：一只会说话的猫", result)
    }

    @Test
    fun refreshUserProfile_keepsCachedData_whenOffline() = runBlocking {
        val cache = FakeCacheDao().apply {
            upsert(
                AiCacheEntity(
                    "user_profile",
                    """{"nickname":"小明","relationship":"朋友","preferences":"咖啡","habits":"晚睡","notes":""}""",
                    0L
                )
            )
        }
        val repo = repository(offlineApi(), cache)

        val result = repo.refreshUserProfile()

        assertEquals("小明", result.nickname)
        assertEquals("晚睡", result.habits)
    }

    // ---------- 无缓存时保持旧行为（返回空/默认，页面空态而非崩溃） ----------

    @Test
    fun refreshWhispers_returnsEmpty_whenNoCacheAndOffline() = runBlocking {
        val repo = repository(offlineApi(), FakeCacheDao())

        val result = repo.refreshWhispers()

        assertEquals("无缓存离线应返回空列表（页面空态）", 0, result.size)
    }

    @Test
    fun refreshPersona_returnsEmpty_whenNoCacheAndOffline() = runBlocking {
        val repo = repository(offlineApi(), FakeCacheDao())

        val result = repo.refreshPersona()

        assertEquals("无缓存离线应返回空人设", "", result)
    }

    @Test
    fun updateUserProfile_cachesAndQueuesLatestValue_whenOffline() = runBlocking {
        val cache = FakeCacheDao()
        val pending = FakePendingDao()
        val repo = AiFeaturesRepository(
            api = offlineApi(),
            aiCacheDao = cache,
            offlineQueue = AiOfflineQueue(pending, offlineApi())
        )

        repo.updateUserProfile(UserProfileData(nickname = "第一次"))
        repo.updateUserProfile(UserProfileData(nickname = "最终称呼"))

        assertEquals("最终称呼", repo.getUserProfile(allowFetch = false).nickname)
        val rows = pending.getByKind("user_profile")
        assertEquals("离线连续编辑只保留最终版本", 1, rows.size)
        assertEquals(true, rows.single().payload.contains("最终称呼"))
    }


    @Test
    fun postHerDiary_isAvailableFromPendingQueue_whenOffline() = runBlocking {
        val pending = FakePendingDao()
        val api = offlineApi()
        val repo = AiFeaturesRepository(api, FakeCacheDao(), AiOfflineQueue(pending, api))

        assertNull(repo.postHerDiary("离线本子"))

        val visible = repo.pendingHerDiary()
        assertEquals(1, visible.size)
        assertEquals(-1L, visible.single().id)
        assertEquals("离线本子", visible.single().text)
    }

    @Test
    fun postQuote_isAvailableFromPendingQueue_whenOffline() = runBlocking {
        val pending = FakePendingDao()
        val api = offlineApi()
        val repo = AiFeaturesRepository(api, FakeCacheDao(), AiOfflineQueue(pending, api))

        assertNull(repo.postQuote("离线摘录", null))

        val visible = repo.pendingQuotes()
        assertEquals(1, visible.size)
        assertEquals(-1L, visible.single().id)
        assertEquals("离线摘录", visible.single().quote)
    }
}
