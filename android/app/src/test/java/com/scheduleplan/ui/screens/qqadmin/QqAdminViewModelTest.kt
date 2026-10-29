package com.scheduleplan.ui.screens.qqadmin

import com.google.gson.JsonObject
import com.google.gson.JsonParser
import com.scheduleplan.data.remote.dto.QqSection
import com.scheduleplan.data.remote.dto.QqFields
import com.scheduleplan.data.remote.dto.QqFieldKind
import com.scheduleplan.data.repository.QqAdminGateway
import com.scheduleplan.data.repository.QqAdminFailure
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.test.*
import org.junit.After
import org.junit.Before
import org.junit.Test
import org.junit.Assert.*

@OptIn(ExperimentalCoroutinesApi::class)
class QqAdminViewModelTest {
    @Before fun setup() { Dispatchers.setMain(StandardTestDispatcher()) }
    @After fun cleanup() { Dispatchers.resetMain() }

    @Test fun `configuration remains unknown until fresh data arrives`() = runTest {
        val gateway = FakeGateway()
        val model = QqAdminViewModel(gateway)
        runCurrent()
        assertTrue(model.uiState.value.loading)
        assertTrue(model.uiState.value.forms.isEmpty())
        gateway.overviewResult.complete(overviewFixture())
        advanceUntilIdle()
        assertFalse(model.uiState.value.loading)
        assertTrue(model.uiState.value.fresh)
        assertEquals("false", model.uiState.value.forms[QqSection.GLOBAL]?.draft?.get("replyPaused"))
        assertEquals("group:20001", model.uiState.value.selectedKey)
    }

    @Test fun `explicit save locks duplicate clicks and only writes changed fields`() = runTest {
        val gateway = FakeGateway().apply { overviewResult.complete(overviewFixture()) }
        val model = QqAdminViewModel(gateway)
        advanceUntilIdle()
        model.edit(QqSection.GLOBAL, "imageReadingEnabled", "false")
        model.save(QqSection.GLOBAL)
        model.save(QqSection.GLOBAL)
        runCurrent()
        assertTrue(model.uiState.value.writing)
        assertEquals(1, gateway.writes.size)
        assertEquals("""{"imageReadingEnabled":false}""", gateway.writes[0].third.toString())
        gateway.saveResult.complete(JsonParser.parseString("""{"replyPaused":false,"extractionEnabled":true,"workingEnabled":true,"imageReadingEnabled":false}""").asJsonObject)
        advanceUntilIdle()
        assertFalse(model.uiState.value.writing)
        assertFalse(model.uiState.value.forms[QqSection.GLOBAL]!!.dirty)
        assertEquals("false", model.uiState.value.forms[QqSection.GLOBAL]!!.draft["imageReadingEnabled"])
    }

    @Test fun `conflict preserves draft and old version until user adopts server state`() = runTest {
        val gateway = FakeGateway().apply { overviewResult.complete(overviewFixture()) }
        val model = QqAdminViewModel(gateway)
        advanceUntilIdle()
        model.edit(QqSection.TARGET, "paused", "true")
        gateway.saveResult.completeExceptionally(QqAdminFailure("STALE_TARGET_REFRESH_REQUIRED", httpStatus = 409))
        model.save(QqSection.TARGET)
        advanceUntilIdle()
        assertTrue(QqSection.TARGET in model.uiState.value.blocked)
        val newer = overviewFixture().apply { getAsJsonArray("targets")[0].asJsonObject.addProperty("version", 10) }
        gateway.overviewResult = CompletableDeferred(newer)
        model.refresh()
        advanceUntilIdle()
        val form = model.uiState.value.forms[QqSection.TARGET]!!
        assertEquals("9", form.origin["version"])
        assertEquals("10", form.remote["version"])
        assertEquals("true", form.draft["paused"])
        model.save(QqSection.TARGET)
        runCurrent()
        assertEquals(1, gateway.writes.size)
        model.acceptServer(QqSection.TARGET)
        assertFalse(QqSection.TARGET in model.uiState.value.blocked)
        assertEquals("10", model.uiState.value.forms[QqSection.TARGET]!!.origin["version"])
        assertEquals("false", model.uiState.value.forms[QqSection.TARGET]!!.draft["paused"])
    }

    @Test fun `uncertain write cannot be cleared by adopting a stale snapshot`() = runTest {
        val gateway = FakeGateway().apply { overviewResult.complete(overviewFixture()) }
        val model = QqAdminViewModel(gateway)
        advanceUntilIdle()
        model.edit(QqSection.GLOBAL, "imageReadingEnabled", "false")
        gateway.saveResult.completeExceptionally(QqAdminFailure("QQ_ADMIN_NETWORK_FAILED", uncertain = true))
        model.save(QqSection.GLOBAL)
        advanceUntilIdle()
        assertFalse(model.uiState.value.fresh)
        model.acceptServer(QqSection.GLOBAL)
        assertTrue(QqSection.GLOBAL in model.uiState.value.blocked)
        model.save(QqSection.GLOBAL)
        runCurrent()
        assertEquals(1, gateway.writes.size)
    }

    @Test fun `advanced context saves selected scope and adopts readback`() = runTest {
        val gateway = FakeGateway().apply { overviewResult.complete(overviewFixture()) }
        val model = QqAdminViewModel(gateway)
        advanceUntilIdle()
        model.loadAdvanced(QqSection.CONTEXT)
        gateway.contextResult.complete(JsonParser.parseString("""{"config":{"contextTokens":32768}}""").asJsonObject)
        advanceUntilIdle()
        model.edit(QqSection.CONTEXT, "contextTokens", "65536")
        gateway.saveResult.complete(JsonParser.parseString("""{"config":{"contextTokens":65536}}""").asJsonObject)
        model.save(QqSection.CONTEXT)
        advanceUntilIdle()
        assertEquals("group:20001", gateway.writes.single().second)
        assertEquals("""{"contextTokens":65536}""", gateway.writes.single().third.toString())
        assertFalse(model.uiState.value.forms[QqSection.CONTEXT]!!.dirty)
        assertEquals("65536", model.uiState.value.forms[QqSection.CONTEXT]!!.remote["contextTokens"])
    }

    @Test fun `scope switch requires explicit discard and never sends previous draft`() = runTest {
        val fixture = overviewFixture().apply {
            val another = getAsJsonArray("targets")[0].asJsonObject.deepCopy()
            another.addProperty("key", "group:20002"); another.addProperty("target_id", "20002")
            another.addProperty("version", 12); getAsJsonArray("targets").add(another)
        }
        val gateway = FakeGateway().apply { overviewResult.complete(fixture) }
        val model = QqAdminViewModel(gateway)
        advanceUntilIdle()
        model.edit(QqSection.TARGET, "paused", "true")
        model.select("group:20002")
        assertEquals("group:20001", model.uiState.value.selectedKey)
        model.select("group:20002", true)
        assertEquals("group:20002", model.uiState.value.selectedKey)
        assertFalse(model.uiState.value.forms[QqSection.TARGET]!!.dirty)
        assertEquals("12", model.uiState.value.forms[QqSection.TARGET]!!.origin["version"])
        assertTrue(gateway.writes.isEmpty())
    }

    @Test fun `refresh cannot retarget a removed conversation draft`() = runTest {
        val gateway = FakeGateway().apply { overviewResult.complete(overviewFixture()) }
        val model = QqAdminViewModel(gateway)
        advanceUntilIdle()
        model.edit(QqSection.TARGET, "paused", "true")
        val fixture = overviewFixture().apply {
            getAsJsonArray("targets")[0].asJsonObject.addProperty("key", "group:20002")
        }
        gateway.overviewResult = CompletableDeferred(fixture)
        model.refresh(); advanceUntilIdle()
        assertEquals("group:20001", model.uiState.value.selectedKey)
        assertFalse(QqSection.TARGET in model.uiState.value.ready)
        model.save(QqSection.TARGET); runCurrent()
        assertTrue(gateway.writes.isEmpty())
    }

    @Test fun `ambient single choice atomically disables the other mode`() = runTest {
        val fixture = overviewFixture().apply {
            val upgrade = JsonObject().apply {
                addProperty("enabled", true); addProperty("version", 3)
                add("conversations", JsonParser.parseString("""["group:20001"]"""))
                add("features", JsonObject().apply { QqFields.features.forEach { addProperty(it.key.substringAfter('.'), false) } })
                add("policy", JsonObject().apply { QqFields.policy.forEach { field ->
                    if (field.kind == QqFieldKind.WORDS) add(field.key.substringAfter('.'), com.google.gson.JsonArray())
                    else addProperty(field.key.substringAfter('.'), field.min)
                } })
            }
            upgrade.getAsJsonObject("features").addProperty("probability", true)
            add("upgrade", upgrade)
        }
        val gateway = FakeGateway().apply { overviewResult.complete(fixture) }
        val model = QqAdminViewModel(gateway); advanceUntilIdle()
        model.ambient("shadow"); model.save(QqSection.UPGRADE); runCurrent()
        val body = gateway.writes.single().third
        assertEquals(3, body.get("version").asInt)
        assertFalse(body.getAsJsonObject("features").get("probability").asBoolean)
        assertTrue(body.getAsJsonObject("features").get("shadow").asBoolean)
        gateway.saveResult.complete(fixture.getAsJsonObject("upgrade").deepCopy().apply {
            addProperty("version", 4); getAsJsonObject("features").apply { addProperty("probability", false); addProperty("shadow", true) }
        })
        advanceUntilIdle()
        assertFalse(model.uiState.value.forms[QqSection.UPGRADE]!!.dirty)
    }

    @Test fun `background stale snapshot cannot submit a draft`() = runTest {
        val gateway = FakeGateway().apply { overviewResult.complete(overviewFixture()) }
        val model = QqAdminViewModel(gateway); advanceUntilIdle()
        model.edit(QqSection.GLOBAL, "replyPaused", "true")
        model.markStale(); model.save(QqSection.GLOBAL); runCurrent()
        assertFalse(model.uiState.value.fresh)
        assertTrue(model.uiState.value.forms[QqSection.GLOBAL]!!.dirty)
        assertTrue(gateway.writes.isEmpty())
    }

    @Test fun `late advanced read does not populate a newly selected group`() = runTest {
        val fixture = overviewFixture().apply {
            val another = getAsJsonArray("targets")[0].asJsonObject.deepCopy().apply { addProperty("key", "group:20002") }
            getAsJsonArray("targets").add(another)
        }
        val gateway = FakeGateway().apply { overviewResult.complete(fixture) }
        val model = QqAdminViewModel(gateway); advanceUntilIdle()
        model.loadAdvanced(QqSection.CONTEXT); runCurrent()
        model.select("group:20002")
        gateway.contextResult.complete(JsonParser.parseString("""{"config":{"contextTokens":32768}}""").asJsonObject)
        advanceUntilIdle()
        assertEquals("group:20002", model.uiState.value.selectedKey)
        assertFalse(QqSection.CONTEXT in model.uiState.value.forms)
        assertFalse(QqSection.CONTEXT in model.uiState.value.ready)
    }

    @Test fun `saving legacy auto adopts both auto and target versions`() = runTest {
        val config = JsonObject().apply {
            addProperty("version", 4)
            QqFields.auto.forEach { field -> when(field.kind) {
                QqFieldKind.BOOLEAN -> addProperty(field.key, false)
                QqFieldKind.WORDS -> add(field.key, com.google.gson.JsonArray())
                else -> addProperty(field.key, field.min)
            } }
        }
        val gateway = FakeGateway().apply {
            overviewResult.complete(overviewFixture())
            autoResult.complete(JsonObject().apply { add("config", config) })
        }
        val model = QqAdminViewModel(gateway); advanceUntilIdle()
        model.loadAdvanced(QqSection.AUTO); advanceUntilIdle()
        model.edit(QqSection.AUTO, "keywords", "合成")
        gateway.saveResult.complete(JsonObject().apply {
            add("config", config.deepCopy().apply { addProperty("version", 5); add("keywords", JsonParser.parseString("""["合成"]""")) })
            add("target", overviewFixture().getAsJsonArray("targets")[0].asJsonObject.apply { addProperty("version", 10) })
        })
        model.save(QqSection.AUTO); advanceUntilIdle()
        assertEquals(4, gateway.writes.single().third.get("version").asInt)
        assertEquals("5", model.uiState.value.forms[QqSection.AUTO]!!.origin["version"])
        assertEquals("10", model.uiState.value.forms[QqSection.TARGET]!!.origin["version"])
        assertFalse(model.uiState.value.dirty)
    }

    @Test fun `selected group error is independent of the owner overview`() = runTest {
        val gateway = FakeGateway().apply {
            overviewResult.complete(overviewFixture())
            runtimeResponse = { runtimeFixture(it, "MODEL_TOOL_RESPONSE_INVALID") }
        }
        val model = QqAdminViewModel(gateway); advanceUntilIdle()
        assertEquals(listOf("group:20001"), gateway.runtimeRequests)
        assertEquals("MODEL_TOOL_RESPONSE_INVALID", model.uiState.value.runtime!!.lastError)
        assertTrue(model.uiState.value.runtime!!.qqOnline)
        assertTrue(model.uiState.value.fresh)
    }

    @Test fun `late runtime response cannot replace a newly selected group`() = runTest {
        val delayed = CompletableDeferred<JsonObject>()
        val fixture = overviewFixture().apply {
            val another = getAsJsonArray("targets")[0].asJsonObject.deepCopy().apply { addProperty("key", "group:20002") }
            getAsJsonArray("targets").add(another)
        }
        val gateway = FakeGateway().apply {
            overviewResult.complete(fixture)
            runtimeResponse = { scope -> if (scope == "group:20001") kotlinx.coroutines.withContext(kotlinx.coroutines.NonCancellable) { delayed.await() } else runtimeFixture(scope) }
        }
        val model = QqAdminViewModel(gateway); advanceUntilIdle()
        assertTrue(model.uiState.value.runtimeLoading)
        model.select("group:20002"); advanceUntilIdle()
        assertEquals("group:20002", model.uiState.value.runtime!!.conversation)
        delayed.complete(runtimeFixture("group:20001", "MODEL_EMPTY_RESPONSE")); advanceUntilIdle()
        assertEquals("group:20002", model.uiState.value.runtime!!.conversation)
        assertNull(model.uiState.value.runtime!!.lastError)
    }

    @Test fun `old backend runtime unavailability keeps controls usable without owner fallback`() = runTest {
        val gateway = FakeGateway().apply {
            overviewResult.complete(overviewFixture())
            runtimeResponse = { throw QqAdminFailure("QQ_ADMIN_NOT_AVAILABLE", httpStatus = 404) }
        }
        val model = QqAdminViewModel(gateway); advanceUntilIdle()
        assertTrue(model.uiState.value.fresh)
        assertTrue(QqSection.GLOBAL in model.uiState.value.ready)
        assertNull(model.uiState.value.runtime)
        assertEquals("QQ_ADMIN_NOT_AVAILABLE", model.uiState.value.runtimeFailure)
        model.edit(QqSection.GLOBAL, "replyPaused", "true")
        assertTrue(model.uiState.value.forms[QqSection.GLOBAL]!!.dirty)
    }

    @Test fun `wrong scope runtime is rejected instead of showing another conversation`() = runTest {
        val gateway = FakeGateway().apply {
            overviewResult.complete(overviewFixture())
            runtimeResponse = { runtimeFixture("private:10001") }
        }
        val model = QqAdminViewModel(gateway); advanceUntilIdle()
        assertNull(model.uiState.value.runtime)
        assertEquals("QQ_ADMIN_INVALID_RESPONSE", model.uiState.value.runtimeFailure)
    }

    class FakeGateway : QqAdminGateway {
        var autoResult = CompletableDeferred<JsonObject>()
        var contextResult = CompletableDeferred<JsonObject>()
        var overviewResult = CompletableDeferred<JsonObject>()
        val runtimeRequests = mutableListOf<String>()
        var runtimeResponse: suspend (String) -> JsonObject = { runtimeFixture(it) }
        val writes = mutableListOf<Triple<QqSection, String?, JsonObject>>()
        var saveResult = CompletableDeferred<JsonObject>()
        override suspend fun capabilities() = JsonParser.parseString("""{"available":true,"schemaVersion":1}""").asJsonObject
        override suspend fun overview() = overviewResult.await().deepCopy()
        override suspend fun runtime(scope: String): JsonObject { runtimeRequests += scope; return runtimeResponse(scope) }
        override suspend fun context(scope: String): JsonObject = contextResult.await()
        override suspend fun groupAuto(scope: String): JsonObject = autoResult.await()
        override suspend fun participation(scope: String): JsonObject = error("not requested")
        override suspend fun save(section: QqSection, scope: String?, body: JsonObject): JsonObject {
            writes += Triple(section, scope, body.deepCopy())
            return saveResult.await()
        }
    }

    companion object {
        fun runtimeFixture(scope: String, error: String? = null) = JsonObject().apply {
            addProperty("conversation", scope); addProperty("observedAt", "2026-10-28T06:00:00Z")
            add("runtime", JsonObject().apply {
                add("gateway", JsonObject().apply { addProperty("connected", true); addProperty("online", true) })
                addProperty("busy", false); addProperty("globalBusy", false); addProperty("lastError", error)
            })
        }
        fun overviewFixture() = JsonParser.parseString("""
          {"schemaVersion":1,"fetchedAt":"2026-10-28T06:00:00Z","serviceReachable":true,
           "gateway":{"connected":false,"online":false},
           "global":{"replyPaused":false,"extractionEnabled":true,"workingEnabled":true,"imageReadingEnabled":true},
           "targets":[{"key":"group:20001","kind":"group","target_id":"20001","name":"合成验证群","enabled":true,"paused":false,"version":9,"auto_enabled":true,"history_limit":100,"removed":false}],
           "upgrade":null,"errors":[]}
        """).asJsonObject
    }
}
