package com.scheduleplan.ui.screens.partner

import android.content.Context
import android.content.SharedPreferences
import androidx.lifecycle.viewModelScope
import com.google.gson.JsonParser
import com.scheduleplan.BuildConfig
import com.scheduleplan.data.ai.*
import com.scheduleplan.data.focus.FocusReviewContextProvider
import com.scheduleplan.data.focus.FocusReportScope
import com.scheduleplan.data.health.*
import com.scheduleplan.data.local.AppDatabase
import com.scheduleplan.data.local.dao.*
import com.scheduleplan.data.local.entity.*
import com.scheduleplan.data.prefs.*
import com.scheduleplan.data.remote.*
import com.scheduleplan.data.repository.*
import com.scheduleplan.data.sync.SyncScheduler
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.setMain
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.*
import org.junit.Assert.*
import org.junit.rules.TemporaryFolder
import org.mockito.Mockito.*
import retrofit2.Retrofit
import retrofit2.converter.gson.GsonConverterFactory
import java.util.concurrent.CopyOnWriteArrayList

/** The real UI model, repositories and clients; substitutes are only DB/filesystem/HTTP. */
@OptIn(ExperimentalCoroutinesApi::class)
class FocusReviewChatIntegrationTest {
    @get:Rule val files = TemporaryFolder()
    @Before fun setUp() { Dispatchers.setMain(Dispatchers.Unconfined) }
    @After fun tearDown() { Dispatchers.resetMain() }

    @Test fun `review prepares draft waits for sync uses backend and restores send after error`() = exercise(false)
    @Test fun `range prepares draft never auto sends or uses direct and retains scope on retry`() = exercise(true)

    private fun exercise(rangeMode: Boolean) = runBlocking {
        val context = mock(Context::class.java)
        `when`(context.applicationContext).thenReturn(context)
        `when`(context.filesDir).thenReturn(files.root)
        `when`(context.getSharedPreferences(anyString(), anyInt())).thenReturn(mock(SharedPreferences::class.java))
        val directPrefs = AiDirectPreferences(context, SecureApiKeyStore(context))
        directPrefs.setRouteMode(AiRouteMode.DIRECT)
        assertEquals(AiRouteMode.DIRECT, directPrefs.settings.first().routeMode)
        val db = mock(AppDatabase::class.java)
        val focusDao = mock(FocusSessionDao::class.java)
        val syncDao = mock(FocusSyncDao::class.java)
        val local = FocusSessionEntity(7, null, "测试", null, "学习", null,
            300, 0, 300_000, "COMPLETED", "COMPLETED", null, 0, 300_000)
        val sync = MutableStateFlow(FocusSessionSyncStateEntity(7,
            "00000000-0000-4000-8000-000000000001", "1970-01-01T00:05:00.000Z",
            BuildConfig.API_BASE_URL, "PENDING", createdAt = 0, updatedAt = 300_000))
        `when`(db.focusSessionDao()).thenReturn(focusDao)
        `when`(db.focusSyncDao()).thenReturn(syncDao)
        `when`(focusDao.observeSession(7)).thenReturn(flowOf(FocusSessionWithEvents(local, emptyList())))
        `when`(syncDao.observeState(7)).thenReturn(sync)
        val requests = CopyOnWriteArrayList<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val request = chain.request()
            assertEquals(BuildConfig.API_BASE_URL.substringBefore("/api/v1/"),
                request.url.toString().substringBefore("/api/v1/"))
            if (request.url.encodedPath.endsWith("/ai/chat")) {
                requests += Buffer().also { request.body!!.writeTo(it) }.readUtf8()
                val ending = if (requests.size == 1) "event: error\ndata: {\"message\":\"timeout\"}\n\n"
                    else "event: done\ndata: {\"message_id\":43}\n\n"
                Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(("event: tool_result\ndata: {\"name\":\"get_focus_session_summary\",\"ok\":false," +
                        "\"summary\":\"专注数据暂不可用（MCP_TIMEOUT）\"}\n\n" +
                        "event: delta\ndata: {\"text\":\"保留这段回复\"}\n\n" + ending)
                        .replace("get_focus_session_summary", if (rangeMode) "get_focus_tag_report" else "get_focus_session_summary")
                        .toResponseBody("text/event-stream".toMediaType())).build()
            } else Response.Builder().request(request).protocol(Protocol.HTTP_1_1).code(503).message("isolated")
                .body("{}".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val retrofit = Retrofit.Builder().baseUrl(BuildConfig.API_BASE_URL).client(http)
            .addConverterFactory(GsonConverterFactory.create()).build()
        val api = retrofit.create(AiApiService::class.java)
        val features = AiFeaturesRepository(api, mock(AiCacheDao::class.java),
            AiOfflineQueue(mock(AiPendingWriteDao::class.java), api))
        val healthPrefs = GbHealthPreferences(context)
        val healthDao = mock(GbHealthDailyDao::class.java)
        val health = HealthContextBuilder(healthPrefs, healthDao)
        val plans = PlanRepository(mock(PlanDao::class.java), mock(TagDao::class.java),
            mock(SyncMetadataDao::class.java), mock(PendingSyncDao::class.java),
            retrofit.create(ApiService::class.java), SyncScheduler(context))
        val repository = AiChatRepository(MessageDatabase(), api, AiChatClient(http),
            DirectChatClient(http, DirectTools(plans, GadgetbridgeImporter(context, healthPrefs, healthDao), health, features)),
            db, health)
        val model = ChatViewModel(repository, features, directPrefs, ThemePreferences(context),
            OfflinePromptBuilder(features, plans, healthPrefs, health, context), FocusReviewContextProvider(db))
        try {
            val scope = FocusReportScope.last28Days(listOf(3L), java.time.LocalDate.parse("2026-10-03"))
            if (rangeMode) {
                model.selectFocusAnalysis(scope.chatContext())
                assertNull(model.uiState.value.focusReview)
                assertTrue(model.uiState.value.canSend)
            } else {
                model.selectFocusReview(7)
                assertFalse(model.uiState.value.canSend)
                assertTrue(model.uiState.value.input.contains("复盘本次专注"))
                model.send()
                assertTrue(requests.isEmpty())
                sync.value = sync.value.copy(state = "COMPLETE", serverSessionId = 901)
                withTimeout(5_000) { model.uiState.first { it.focusReview?.context != null } }
            }
            assertTrue(requests.isEmpty()) // Entry and sync completion never auto-send.
            val draft = model.uiState.value.input
            model.send()
            val failed = withTimeout(5_000) { model.uiState.first { it.connection == ChatConnection.ERROR } }
            assertEquals(draft, failed.input)
            assertFalse(failed.direct)
            assertEquals("专注数据暂不可用（MCP_TIMEOUT）", failed.focusToolNotice)
            assertEquals("保留这段回复", failed.streaming?.content ?: failed.messages.lastOrNull()?.content)
            val body = JsonParser.parseString(requests.single()).asJsonObject
            if (rangeMode) {
                assertFalse(body.has("focus_context"))
                val selected = body["focus_analysis_context"].asJsonObject
                assertEquals(3L, selected["primary_tag_ids"].asJsonArray.single().asLong)
                assertEquals(scope.dateFrom, selected["date_from"].asString)
                assertEquals(scope.dateTo, selected["date_to"].asString)
            } else assertEquals(901L, body["focus_context"].asJsonObject["server_session_id"].asLong)
            assertFalse(body.has("health_summary"))
            // Wait for failure persistence to finish, then retry through the same public send entry.
            withTimeout(5_000) { model.uiState.first { it.messages.any { row -> row.role == "assistant" } } }
            model.send()
            val done = withTimeout(5_000) { model.uiState.first { requests.size == 2 && it.connection == ChatConnection.IDLE } }
            assertEquals("专注数据暂不可用（MCP_TIMEOUT）", done.focusToolNotice)
            assertEquals("", done.input)
            if (rangeMode) assertEquals(body["focus_analysis_context"],
                JsonParser.parseString(requests.last()).asJsonObject["focus_analysis_context"])
        } finally { model.viewModelScope.cancel() }
    }

    private class MessageDatabase : AiMessageDao {
        private val rows = MutableStateFlow<List<AiMessageEntity>>(emptyList())
        override fun observeMessages(sessionId: String) = rows.map { it.filter { row -> row.sessionId == sessionId } }
        override suspend fun getRecent(sessionId: String, limit: Int) = rows.value.filter { it.sessionId == sessionId }.takeLast(limit).reversed()
        override suspend fun getUnuploaded(sessionId: String) = rows.value.filter { it.sessionId == sessionId && !it.uploaded }
        override suspend fun insert(message: AiMessageEntity): Long {
            val id = (rows.value.maxOfOrNull { it.id } ?: 0) + 1
            rows.value += message.copy(id = id)
            return id
        }
        override suspend fun markAllUploaded(sessionId: String) { rows.value = rows.value.map { if (it.sessionId == sessionId) it.copy(uploaded = true) else it } }
        override suspend fun clearSession(sessionId: String) { rows.value = rows.value.filterNot { it.sessionId == sessionId } }
        override suspend fun trim() { rows.value = rows.value.takeLast(300) }
    }
}
