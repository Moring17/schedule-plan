package com.scheduleplan.data.repository

import com.scheduleplan.BuildConfig
import com.scheduleplan.data.local.dao.*
import com.scheduleplan.data.local.entity.*
import com.scheduleplan.data.remote.ApiService
import com.scheduleplan.data.remote.dto.*
import com.scheduleplan.data.sync.SyncScheduler
import java.lang.reflect.Proxy
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.launch
import kotlinx.coroutines.CoroutineStart
import kotlinx.coroutines.flow.flowOf
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.mockito.Mockito.mock
import retrofit2.Response

/** Repository public behavior with in-memory persistence and a deterministic remote API. */
class PlanRepositorySyncTest {
    private inline fun <reified T> stub(crossinline call: (String, Array<out Any?>) -> Any?): T =
        Proxy.newProxyInstance(T::class.java.classLoader, arrayOf(T::class.java)) { _, method, args ->
            call(method.name, args ?: emptyArray())
        } as T

    private inner class Fixture {
        val rows = linkedMapOf<Long, PlanEntity>()
        val queue = linkedMapOf<Long, PendingSyncEntity>()
        var nextQueue = 1L
        var nextPlan = 1000L
        var meta: SyncMetadataEntity? = null
        var pages: (Int) -> Response<PlanListResponse> = { page ->
            Response.success(PlanListResponse(200, "ok", emptyList(), PlanListMeta(page, 100, 0)))
        }
        var detail: (Long) -> Response<ApiResponse<PlanDto>> = { id ->
            Response.success(ApiResponse(200, "ok", PlanDto(id = id, title = "still remote")))
        }
        var write: (String, Array<out Any?>) -> Any? = { name, _ -> error("Unexpected API: $name") }
        val dao = stub<PlanDao> { name, a ->
            when (name) {
                "getAllPlansWithTags" -> flowOf(rows.values.filter { it.deletedAt == null }.map { PlanWithTags(it, emptyList()) })
                "getPlanWithTagsById" -> rows[a[0]]?.takeIf { it.deletedAt == null }?.let { PlanWithTags(it, emptyList()) }
                "getPlanEntityById" -> rows[a[0]]
                "getPlanByServerId" -> rows.values.find { it.serverId == a[0] }
                "getActiveSyncedPlans" -> rows.values.filter { it.serverId != null && it.deletedAt == null }
                "insertPlan" -> { val p = a[0] as PlanEntity; val id = if (p.id == 0L) nextPlan++ else p.id; rows[id] = p.copy(id = id); id }
                "updatePlan" -> { val p = a[0] as PlanEntity; rows[p.id] = p; Unit }
                "hardDeletePlan" -> { rows.remove((a[0] as PlanEntity).id); Unit }
                "bindServerId" -> { val id = a[0] as Long; rows[id] = rows.getValue(id).copy(serverId = a[1] as Long, isSynced = true); Unit }
                "markAsSynced" -> { (a[0] as List<*>).filterIsInstance<Long>().forEach { id -> rows[id] = rows.getValue(id).copy(isSynced = true) }; Unit }
                else -> error("Unexpected DAO: $name")
            }
        }
        val pending = stub<PendingSyncDao> { name, a ->
            when (name) {
                "getAll" -> queue.values.toList()
                "insert" -> { val item = a[0] as PendingSyncEntity; queue[nextQueue] = item.copy(id = nextQueue++); Unit }
                "deleteById" -> { queue.remove(a[0]); Unit }
                "deleteByEntity" -> { queue.entries.removeAll { it.value.entityType == a[0] && it.value.action == a[1] && it.value.entityId == a[2] }; Unit }
                "replaceEntityAction" -> {
                    val entityType = a[0] as String
                    val action = a[1] as String
                    val entityId = a[2] as Long
                    val serverId = a[3] as Long?
                    val createdAt = a[4] as Long
                    queue.entries.removeAll {
                        it.value.entityType == entityType && it.value.entityId == entityId
                    }
                    queue[nextQueue] = PendingSyncEntity(
                        id = nextQueue++,
                        entityType = entityType,
                        action = action,
                        entityId = entityId,
                        serverId = serverId,
                        createdAt = createdAt
                    )
                    Unit
                }
                else -> error("Unexpected queue: $name")
            }
        }
        val tags = stub<TagDao> { name, _ ->
            when (name) {
                "deleteCrossRefsByPlanId", "insertCrossRef" -> Unit
                "getTagById" -> null
                "getTagsByPlanId" -> emptyList<TagEntity>()
                else -> error("Unexpected tag: $name")
            }
        }
        val metadata = stub<SyncMetadataDao> { name, a ->
            when (name) {
                "get" -> meta
                "upsert" -> { meta = a[0] as SyncMetadataEntity; Unit }
                else -> error(name)
            }
        }
        val api = stub<ApiService> { name, a ->
            when (name) {
                "getPlans" -> pages(a[0] as Int)
                "getTags" -> Response.success(ApiResponse(200, "ok", emptyList<TagDto>()))
                "getPlan" -> detail(a[0] as Long)
                else -> write(name, a)
            }
        }
        val repo = PlanRepository(dao, tags, metadata, pending, api, mock(SyncScheduler::class.java))
    }

    @Test fun sync_preservesPlansBeyondFirstPage() = runBlocking {
        assumeTrue(BuildConfig.BACKEND_ENABLED)
        val f = Fixture()
        f.rows[101] = PlanEntity(id = 101, serverId = 101, title = "old", isSynced = true)
        f.pages = { page ->
            val data = if (page == 1) (1L..100L).map { PlanDto(id = it, title = "remote $it") }
                else listOf(PlanDto(id = 101, title = "page two"))
            Response.success(PlanListResponse(200, "ok", data, PlanListMeta(page, 100, 101)))
        }
        assertTrue(f.repo.syncFromServer().success)
        assertEquals("page two", f.repo.getPlanById(101)?.title)
    }

    @Test fun sync_keepsLocalEditWhenPushFails() = runBlocking {
        assumeTrue(BuildConfig.BACKEND_ENABLED)
        val f = Fixture()
        f.rows[1] = PlanEntity(id = 1, serverId = 1, title = "my unsent edit", isSynced = false)
        f.pending.insert(PendingSyncEntity(entityType = "plan", action = "update", entityId = 1))
        f.write = { _, _ -> throw java.io.IOException("offline write") }
        f.pages = { Response.success(PlanListResponse(200, "ok", listOf(PlanDto(id = 1, title = "stale")), PlanListMeta(1,100,1))) }
        f.repo.syncFromServer()
        assertEquals("my unsent edit", f.repo.getPlanById(1)?.title)
        assertFalse(f.repo.getPlanById(1)!!.isSynced)
    }

    @Test fun concurrentPush_createsOnlyOneRemotePlan() = runBlocking {
        assumeTrue(BuildConfig.BACKEND_ENABLED)
        val f = Fixture()
        f.rows[1] = PlanEntity(id = 1, title = "new")
        f.pending.insert(PendingSyncEntity(entityType = "plan", action = "create", entityId = 1))
        var creates = 0
        lateinit var finish: kotlin.coroutines.Continuation<Any?>
        val response = Response.success(ApiResponse(200, "ok", PlanDto(id = 20, title = "new")))
        f.write = { name, args ->
            check(name == "createPlan")
            creates++
            if (creates == 1) {
                @Suppress("UNCHECKED_CAST")
                val continuation = args.last() as kotlin.coroutines.Continuation<Any?>
                finish = continuation
                kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
            } else response
        }
        val first = launch(start = CoroutineStart.UNDISPATCHED) { f.repo.pushPendingChanges() }
        val second = launch(start = CoroutineStart.UNDISPATCHED) { f.repo.pushPendingChanges() }
        finish.resumeWith(Result.success(response))
        first.join()
        second.join()
        assertEquals(1, creates)
        assertTrue(f.repo.getPlanById(1)!!.isSynced)
    }

    @Test fun editDuringCreate_isNotAcknowledgedByOldResponse() = runBlocking {
        assumeTrue(BuildConfig.BACKEND_ENABLED)
        val f = Fixture()
        f.rows[1] = PlanEntity(id = 1, title = "first draft")
        f.pending.insert(PendingSyncEntity(entityType = "plan", action = "create", entityId = 1))
        lateinit var finish: kotlin.coroutines.Continuation<Any?>
        f.write = { name, args ->
            if (name == "createPlan") {
                @Suppress("UNCHECKED_CAST")
                val continuation = args.last() as kotlin.coroutines.Continuation<Any?>
                finish = continuation
                kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
            } else throw java.io.IOException("later write offline")
        }
        val first = launch(start = CoroutineStart.UNDISPATCHED) { f.repo.pushPendingChanges() }
        val edit = launch(start = CoroutineStart.UNDISPATCHED) {
            f.repo.updatePlan(f.repo.getPlanById(1)!!.copy(title = "latest draft"))
        }
        assertEquals("latest draft", f.repo.getPlanById(1)?.title)
        finish.resumeWith(Result.success(Response.success(ApiResponse(200, "ok", PlanDto(id = 20, title = "first draft")))))
        first.join()
        edit.join()
        assertEquals("latest draft", f.repo.getPlanById(1)?.title)
        assertFalse("the later edit is still pending", f.repo.getPlanById(1)!!.isSynced)
    }

    @Test fun deleteDuringCreate_hidesImmediatelyAndDeletesRemote() = runBlocking {
        assumeTrue(BuildConfig.BACKEND_ENABLED)
        val f = Fixture()
        f.rows[1] = PlanEntity(id = 1, title = "discard me")
        f.pending.insert(PendingSyncEntity(entityType = "plan", action = "create", entityId = 1))
        lateinit var finish: kotlin.coroutines.Continuation<Any?>
        var deletedRemote: Long? = null
        f.write = { name, args ->
            if (name == "createPlan") {
                @Suppress("UNCHECKED_CAST")
                val c = args.last() as kotlin.coroutines.Continuation<Any?>
                finish = c
                kotlin.coroutines.intrinsics.COROUTINE_SUSPENDED
            } else {
                check(name == "deletePlan")
                deletedRemote = args[0] as Long
                Response.success(ApiResponse(200, "ok", Unit))
            }
        }
        val first = launch(start = CoroutineStart.UNDISPATCHED) { f.repo.pushPendingChanges() }
        val deletion = launch(start = CoroutineStart.UNDISPATCHED) { f.repo.deletePlan(1) }
        val visibleWhileWaiting = f.repo.getPlanById(1)
        finish.resumeWith(Result.success(Response.success(ApiResponse(200, "ok", PlanDto(id = 20, title = "discard me")))))
        first.join()
        deletion.join()
        assertNull(visibleWhileWaiting)
        assertNull(f.repo.getPlanById(1))
        assertEquals(20L, deletedRemote)
    }

    @Test fun incompleteSecondPage_keepsLocalRowsAndReportsFailure() = runBlocking {
        assumeTrue(BuildConfig.BACKEND_ENABLED)
        val f = Fixture()
        f.rows[101] = PlanEntity(id = 101, serverId = 101, title = "keep", isSynced = true)
        f.pages = { page ->
            if (page == 2) throw java.io.IOException("page failed")
            Response.success(PlanListResponse(200, "ok", (1L..100L).map { PlanDto(id = it, title = "remote") }, PlanListMeta(1,100,101)))
        }
        assertFalse(f.repo.syncFromServer().success)
        assertEquals("keep", f.repo.getPlanById(101)?.title)
    }

    @Test fun absentFromList_butDetailExists_isNotDeleted() = runBlocking {
        assumeTrue(BuildConfig.BACKEND_ENABLED)
        val f = Fixture()
        f.rows[1] = PlanEntity(id = 1, serverId = 1, title = "keep", isSynced = true)
        assertTrue(f.repo.syncFromServer().success)
        assertEquals("keep", f.repo.getPlanById(1)?.title)
    }

    @Test fun absentFromList_andDetailMissing_isHardDeleted() = runBlocking {
        assumeTrue(BuildConfig.BACKEND_ENABLED)
        val f = Fixture()
        f.rows[1] = PlanEntity(id = 1, serverId = 1, title = "remove", isSynced = true)
        f.detail = { Response.error(404, "".toResponseBody()) }

        assertTrue(f.repo.syncFromServer().success)

        assertFalse(f.rows.containsKey(1))
    }


    @Test fun failedDeletion_isNotResurrectedByPull() = runBlocking {
        assumeTrue(BuildConfig.BACKEND_ENABLED)
        val f = Fixture()
        f.rows[1] = PlanEntity(id = 1, serverId = 1, title = "delete", isSynced = true)
        f.write = { _, _ -> throw java.io.IOException("offline") }
        f.repo.deletePlan(1)
        f.pages = { Response.success(PlanListResponse(200, "ok", listOf(PlanDto(id = 1, title = "old")), PlanListMeta(1,100,1))) }
        assertFalse(f.repo.syncFromServer().success)
        assertNull(f.repo.getPlanById(1))
        f.write = { name, _ -> check(name == "deletePlan"); Response.success(ApiResponse(200, "ok", Unit)) }
        f.repo.pushPendingChanges()
        assertNull(f.repo.getPlanById(1))
    }

    @Test fun cancelledPush_propagatesCancellationAndKeepsPending() = runBlocking {
        assumeTrue(BuildConfig.BACKEND_ENABLED)
        val f = Fixture()
        f.rows[1] = PlanEntity(id = 1, title = "keep")
        f.pending.insert(PendingSyncEntity(entityType = "plan", action = "create", entityId = 1))
        f.write = { _, _ -> throw kotlinx.coroutines.CancellationException("cancel") }
        var cancelled = false
        try { f.repo.pushPendingChanges() } catch (_: kotlinx.coroutines.CancellationException) { cancelled = true }
        assertTrue(cancelled)
        assertFalse(f.repo.getPlanById(1)!!.isSynced)
    }

    @Test fun reviewSync_neverCallsBackend() = runBlocking {
        assumeTrue(!BuildConfig.BACKEND_ENABLED)
        val f = Fixture()
        f.pages = { error("review must never reach the network") }
        assertTrue(f.repo.syncFromServer().success)
    }
}
