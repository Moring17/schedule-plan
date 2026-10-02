package com.scheduleplan.ui.screens.partner

import android.Manifest
import android.content.pm.PackageManager
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.assertIsEnabled
import androidx.compose.ui.test.assertIsNotEnabled
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithContentDescription
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.lifecycle.viewModelScope
import androidx.room.Room
import androidx.test.platform.app.InstrumentationRegistry
import androidx.work.WorkManager
import com.google.gson.JsonParser
import com.scheduleplan.BuildConfig
import com.scheduleplan.data.ai.AiOfflineQueue
import com.scheduleplan.data.ai.DirectTools
import com.scheduleplan.data.ai.OfflinePromptBuilder
import com.scheduleplan.data.focus.FocusReviewContextProvider
import com.scheduleplan.data.health.GadgetbridgeImporter
import com.scheduleplan.data.health.GbHealthPreferences
import com.scheduleplan.data.health.HealthContextBuilder
import com.scheduleplan.data.local.AppDatabase
import com.scheduleplan.data.local.entity.PlanEntity
import com.scheduleplan.data.local.entity.TagEntity
import com.scheduleplan.data.prefs.AiDirectPreferences
import com.scheduleplan.data.prefs.AiRouteMode
import com.scheduleplan.data.prefs.SecureApiKeyStore
import com.scheduleplan.data.prefs.ThemePreferences
import com.scheduleplan.data.prefs.ThemeSettings
import com.scheduleplan.data.remote.AiApiService
import com.scheduleplan.data.remote.AiChatClient
import com.scheduleplan.data.remote.ApiService
import com.scheduleplan.data.remote.DirectChatClient
import com.scheduleplan.data.repository.AiChatRepository
import com.scheduleplan.data.repository.AiFeaturesRepository
import com.scheduleplan.data.repository.PlanRepository
import com.scheduleplan.data.repository.RoomFocusSessionController
import com.scheduleplan.data.sync.FocusSyncScheduler
import com.scheduleplan.data.sync.SyncScheduler
import com.scheduleplan.data.sync.focus.*
import com.scheduleplan.domain.focus.FocusClock
import com.scheduleplan.domain.focus.FocusCommand
import com.scheduleplan.domain.focus.FocusCommandResult
import com.scheduleplan.domain.focus.FocusSessionStatus
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Rule
import org.junit.Test
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.TimeUnit

/** Real Room/controller/sync/chat/Compose. Only time and external receivers are synthetic. */
class FocusReviewAcceptanceTest {
    @get:Rule val compose = createComposeRule()

    @Test fun endedSessionSyncsAndReviewReplyIsVisibleAndPersisted(): Unit = runBlocking {
        val instrumentation = InstrumentationRegistry.getInstrumentation()
        val context = instrumentation.targetContext
        // Never seed or delete a database in the user's review App.
        assumeTrue("Requires the explicitly authorized independent E6 package",
            context.packageName == "com.scheduleplan.e6accept")
        assertEquals(PackageManager.PERMISSION_DENIED,
            context.checkSelfPermission(Manifest.permission.INTERNET))
        assertEquals(PackageManager.PERMISSION_DENIED,
            instrumentation.context.checkSelfPermission(Manifest.permission.INTERNET))
        assertEquals("https://backend.invalid/api/v1/", BuildConfig.API_BASE_URL)
        assertTrue(BuildConfig.FOCUS_SYNC_ENABLED)
        assertFalse(BuildConfig.FOCUS_RAW_SYNC_ENABLED)
        val dbName = "e6-synthetic-review.db"
        val db = Room.databaseBuilder(context, AppDatabase::class.java, dbName).build()
        var model: ChatViewModel? = null
        try {
            var now = 0L
            val planId = db.planDao().insertPlan(PlanEntity(title = "E6 合成专注", startTime = 0,
                endTime = 300_000, createdAt = 0, updatedAt = 0))
            val tagId = db.tagDao().insertTag(TagEntity(name = "E6 合成学习"))
            val store = RoomFocusSyncStore(db, FocusCaptureReadiness(db))
            val controller = RoomFocusSessionController(db, db.focusSessionDao(), db.planDao(),
                db.tagDao(), db.pendingSyncDao(), SyncScheduler(context), FocusClock { now },
                FocusSessionSyncCoordinator(store, FocusSyncScheduler(context)))
            val start = controller.execute(FocusCommand.Start(planId, tagId, 300)) as FocusCommandResult.Success
            val localId = start.snapshot.session.id
            now = 300_000
            assertTrue(controller.execute(FocusCommand.Complete) is FocusCommandResult.Success)
            assertEquals(FocusSessionStatus.COMPLETED, controller.observeSession(localId).first()!!.session.status)
            val original = store.observeState(localId).first()!!
            assertEquals("PENDING", original.state)

            val requests = CopyOnWriteArrayList<String>()
            val reply = "行为总分 100 / 100；无设备 RR，不生成 HRV、压力或医学结论。"
            val http = OkHttpClient.Builder().addInterceptor { chain ->
                val request = chain.request()
                check(request.url.host == "backend.invalid")
                if (request.url.encodedPath.endsWith("/ai/chat")) {
                    requests += Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                    Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("synthetic")
                        .body(("event: tool_result\ndata: {\"name\":\"get_focus_session_summary\",\"ok\":true,\"summary\":\"专注摘要已读取\"}\n\n" +
                            "event: delta\ndata: {\"text\":\"$reply\"}\n\n" +
                            "event: done\ndata: {\"message_id\":43}\n\n" +
                            "event: error\ndata: {\"message\":\"late-timeout\"}\n\n")
                            .toResponseBody("text/event-stream".toMediaType())).build()
                } else Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(503).message("synthetic")
                    .body("{}".toResponseBody("application/json".toMediaType())).build()
            }.build()
            val retrofit = Retrofit.Builder().baseUrl(BuildConfig.API_BASE_URL).client(http)
                .addConverterFactory(GsonConverterFactory.create()).build()
            val api = retrofit.create(AiApiService::class.java)
            val features = AiFeaturesRepository(api, db.aiCacheDao(), AiOfflineQueue(db.aiPendingWriteDao(), api))
            val healthPrefs = GbHealthPreferences(context)
            val health = HealthContextBuilder(healthPrefs, db.gbHealthDailyDao())
            val plans = PlanRepository(db.planDao(), db.tagDao(), db.syncMetadataDao(), db.pendingSyncDao(),
                retrofit.create(ApiService::class.java), SyncScheduler(context))
            val planBeforeReview = plans.getPlanById(planId)
            val repository = AiChatRepository(db.aiMessageDao(), api, AiChatClient(http),
                DirectChatClient(http, DirectTools(plans, GadgetbridgeImporter(context, healthPrefs,
                    db.gbHealthDailyDao()), health, features)), db, health)
            val direct = AiDirectPreferences(context, SecureApiKeyStore(context))
            direct.setRouteMode(AiRouteMode.DIRECT)
            val chat = withContext(Dispatchers.Main) {
                ChatViewModel(repository, features, direct, ThemePreferences(context),
                    OfflinePromptBuilder(features, plans, healthPrefs, health, context), FocusReviewContextProvider(db))
                    .also { it.selectFocusReview(localId) }
            }
            model = chat
            compose.setContent {
                val state by chat.uiState.collectAsState()
                MaterialTheme { ChatContent(state, ThemeSettings(), chat::onInputChange, chat::send) }
            }
            compose.waitUntil(5_000) { chat.uiState.value.focusReview != null }
            compose.onNodeWithContentDescription("发送").assertIsNotEnabled()
            assertTrue(requests.isEmpty())

            var eventsReceived = false
            fun remoteStatus() = FocusRemoteStatus(901, original.clientSessionId,
                "1970-01-01T00:05:00.000Z", if (eventsReceived) "COMPLETE" else "PARTIAL",
                FocusDataType.entries.associate { type -> type.name to if (type == FocusDataType.EVENTS)
                    FocusDomainStatus(2, 2, if (eventsReceived) 2 else 0,
                        if (eventsReceived) listOf(0) else emptyList(), if (eventsReceived) "COMPLETE" else "PENDING")
                    else FocusDomainStatus(0, 0, 0, emptyList(), "NOT_REQUIRED") })
            val receiver = object : FocusSyncTransport {
                override suspend fun putManifest(clientId: String, body: String): FocusRemoteStatus {
                    assertEquals(original.clientSessionId, clientId)
                    return remoteStatus()
                }
                override suspend fun putChunk(clientId: String, chunk: FocusChunkPayload): FocusRemoteStatus {
                    assertEquals(FocusDataType.EVENTS, chunk.dataType)
                    assertEquals(2, chunk.recordCount)
                    eventsReceived = true
                    return remoteStatus()
                }
                override suspend fun getStatus(clientId: String) = remoteStatus()
            }
            FocusSynchronizer(store, receiver, true, false, BuildConfig.API_BASE_URL,
                { 300_000L }, { 0L }).syncDue()
            compose.waitUntil(5_000) { chat.uiState.value.focusReview?.context?.serverSessionId == 901L }
            assertNotEquals(901L, localId)
            assertTrue(requests.isEmpty()) // Sync completion is not an automatic paid chat request.
            compose.onNodeWithContentDescription("发送").assertIsEnabled().performClick()
            compose.waitUntil(5_000) { chat.uiState.value.connection == ChatConnection.IDLE &&
                chat.uiState.value.messages.any { it.role == "assistant" && it.content == reply } }
            compose.onNodeWithText(reply).assertIsDisplayed()
            compose.onNodeWithText("专注摘要已读取").assertIsDisplayed()
            assertFalse(chat.uiState.value.direct)
            assertNull(chat.uiState.value.error) // done closes the stream before the late timeout.
            val body = JsonParser.parseString(requests.single()).asJsonObject
            val identity = body["focus_context"].asJsonObject
            assertEquals(901L, identity["server_session_id"].asLong)
            assertEquals(original.clientSessionId, identity["client_session_id"].asString)
            assertEquals("1970-01-01T00:05:00.000Z", identity["client_updated_at"].asString)
            assertEquals(setOf("session_id", "message", "focus_context"), body.keySet())
            assertEquals(reply, repository.observeMessages().first().last { it.role == "assistant" }.content)
            assertEquals(planBeforeReview, plans.getPlanById(planId))
            compose.runOnIdle { chat.onInputChange("继续普通对话") }
            compose.onNodeWithContentDescription("发送").assertIsEnabled()
        } finally {
            withContext(Dispatchers.Main) { model?.viewModelScope?.cancel() }
            WorkManager.getInstance(context).cancelAllWork().result.get(5, TimeUnit.SECONDS)
            db.close()
            context.deleteDatabase(dbName) // Only the guarded E6 synthetic fixture, never schedule_plan.db.
        }
    }
}
