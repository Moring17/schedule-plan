package com.scheduleplan.data.focus

import com.google.gson.JsonParser
import com.google.gson.Gson
import com.scheduleplan.BuildConfig
import com.scheduleplan.data.local.AppDatabase
import com.scheduleplan.data.local.dao.FocusAdviceDao
import com.scheduleplan.data.local.entity.FocusAdviceActionEntity
import com.scheduleplan.data.local.entity.FocusAdviceEntity
import com.scheduleplan.data.local.entity.FocusAdviceApplicationEntity
import kotlinx.coroutines.flow.MutableStateFlow
import com.scheduleplan.data.remote.FocusReportApi
import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import org.junit.Assert.*
import org.junit.Assume.assumeTrue
import org.junit.Test
import org.mockito.Mockito.*
import retrofit2.Retrofit
import java.time.LocalDate

/** Real workflow/store/HTTP client; only durable DB and external HTTP boundaries are substituted. */
class FocusAdviceRepositoryTest {
    @Test fun `uncertain decision retries exact UUID and reads current state instead of original receipt`() = runBlocking {
        assumeTrue(BuildConfig.FOCUS_LONGITUDINAL_ENABLED && BuildConfig.BACKEND_ENABLED)
        val db = mock(AppDatabase::class.java)
        val dao = AdviceDatabase()
        `when`(db.focusAdviceDao()).thenReturn(dao)
        val report = reportWithCandidate()
        val calls = mutableListOf<String>()
        val decisions = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            val path = chain.request().url.encodedPath
            calls += path
            val (status, state) = when {
                path.endsWith("/decision") -> {
                    decisions += Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8()
                    if (decisions.size == 1) 503 to "PROPOSED" else 200 to "ACCEPTED"
                }
                path.endsWith("/advice/42") -> 200 to "APPLIED"
                else -> 200 to "PROPOSED"
            }
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(status).message("isolated")
                .body(if (status != 200) "{}".toResponseBody("application/json".toMediaType()) else
                    Gson().toJson(mapOf("code" to 200, "data" to adviceFixture(report, state))).toResponseBody("application/json".toMediaType())).build()
        }.build()
        val client = FocusReportClient(Retrofit.Builder().baseUrl("https://isolated.invalid/api/v1/").client(http).build().create(FocusReportApi::class.java))
        try { FocusAdviceRepository(client, RoomFocusAdviceStore(db)).decide(report, report.candidates.single(), "ACCEPTED"); fail("Expected uncertain decision") }
        catch (expected: FocusReportFailure) { assertEquals(503, expected.status) }
        val current = FocusAdviceRepository(client, RoomFocusAdviceStore(db)).decide(report, report.candidates.single(), "ACCEPTED")
        assertEquals("APPLIED", current.state)
        assertEquals("APPLIED", RoomFocusAdviceStore(db).localAdvice(42)!!.state)
        assertEquals(1, calls.count { it.endsWith("/focus/advice") })
        assertEquals(2, decisions.size)
        assertEquals(decisions.first(), decisions.last())
        assertEquals("ACCEPTED", JsonParser.parseString(decisions.first()).asJsonObject["decision"].asString)
    }
    @Test fun `uncertain create retains original UUID and exact body after repository recreation`() = runBlocking {
        assumeTrue(BuildConfig.FOCUS_LONGITUDINAL_ENABLED && BuildConfig.BACKEND_ENABLED)
        val db = mock(AppDatabase::class.java)
        val dao = AdviceDatabase()
        `when`(db.focusAdviceDao()).thenReturn(dao)
        val bodies = mutableListOf<String>()
        val http = OkHttpClient.Builder().addInterceptor { chain ->
            assertTrue(chain.request().url.encodedPath.endsWith("/focus/advice"))
            bodies += Buffer().also { chain.request().body!!.writeTo(it) }.readUtf8()
            Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(503).message("isolated")
                .body("{}".toResponseBody("application/json".toMediaType())).build()
        }.build()
        val client = FocusReportClient(Retrofit.Builder().baseUrl("https://isolated.invalid/api/v1/").client(http).build().create(FocusReportApi::class.java))
        val report = reportWithCandidate()
        repeat(2) {
            val repo = FocusAdviceRepository(client, RoomFocusAdviceStore(db))
            try { repo.decide(report, report.candidates.single(), "ACCEPTED"); fail("Expected HTTP failure") }
            catch (expected: FocusReportFailure) { assertEquals(503, expected.status) }
        }
        assertEquals(2, bodies.size)
        assertEquals(bodies.first(), bodies.last())
        val body = JsonParser.parseString(bodies.first()).asJsonObject
        com.scheduleplan.data.sync.focus.FocusSyncCodec.identity(body["requestId"].asString)
        assertFalse(body.has("owner"))
        assertEquals(1, dao.actions.size)
    }
}

private fun adviceFixture(report: FocusTagReport, state: String) = mapOf("id" to 42, "state" to state,
    "scope" to report.scope, "reportVersion" to report.reportVersion, "policyVersion" to report.policyVersion,
    "cohortDigest" to report.cohortDigest, "candidate" to report.candidates.single(), "generatedAt" to report.asOf,
    "source" to "DETERMINISTIC_REPORT_POLICY", "limitations" to listOf("ACCEPTANCE_IS_NOT_APPLICATION", "APPLICATION_IS_NOT_PROVEN_EFFECT"),
    "createdAt" to report.asOf, "decidedAt" to if (state == "PROPOSED") null else report.asOf,
    "applicationCount" to if (state == "APPLIED") 1 else 0, "applications" to emptyList<Any>(),
    "applicationsOmitted" to if (state == "APPLIED") 1 else 0)

private class AdviceDatabase : FocusAdviceDao {
    val actions = mutableMapOf<String, FocusAdviceActionEntity>()
    private val records = MutableStateFlow<List<FocusAdviceEntity>>(emptyList())
    override suspend fun insertAction(value: FocusAdviceActionEntity) = if (actions.putIfAbsent(value.intentKey, value) == null) 1L else -1L
    override suspend fun action(backend: String, key: String) = actions[key]
    override suspend fun updateAction(value: FocusAdviceActionEntity) { actions[value.intentKey] = value }
    override suspend fun saveAdvice(value: FocusAdviceEntity) { records.value = records.value.filterNot { it.adviceId == value.adviceId } + value }
    override suspend fun advice(backend: String, id: Long) = records.value.firstOrNull { it.adviceId == id }
    override fun observeAdvice(backend: String) = records
    override suspend fun insertApplication(value: FocusAdviceApplicationEntity) = Unit
    override suspend fun updateApplication(value: FocusAdviceApplicationEntity) = Unit
    override suspend fun application(backend: String, id: Long): FocusAdviceApplicationEntity? = null
    override suspend fun pending(backend: String) = emptyList<FocusAdviceApplicationEntity>()
    override suspend fun wakeAuthentication(backend: String) = Unit
    override suspend fun wakeDisabled(backend: String, id: Long) = Unit
    override fun observeApplications(backend: String) = MutableStateFlow(emptyList<FocusAdviceApplicationEntity>())
}

internal fun reportWithCandidate(): FocusTagReport {
    val root = JsonParser.parseString(reportFixture()).asJsonObject["data"].asJsonObject
    val candidate = JsonParser.parseString("""{"candidateId":"${"b".repeat(64)}","kind":"TRY_TARGET_DURATION",
        "reason":"HISTORICAL_CONTINUOUS_AND_TARGET_ALLOW_PRESET","evidenceRef":{"primaryTagId":3,"cohortDigest":"${"a".repeat(64)}",
        "metrics":{"targetDurationMillis":{"n":5,"missing":0,"median":1500000,"min":1500000,"max":1500000}}},
        "parameter":25,"unit":"MINUTES","source":"DETERMINISTIC_REPORT_POLICY","limitations":["TRIAL_NOT_PROVEN_EFFECT","USER_CHOICE_NO_AUTOMATIC_EXECUTION"]}""")
    root["candidates"].asJsonArray.add(candidate)
    return FocusReportContract.report(root, FocusReportScope.last28Days(listOf(3L), LocalDate.parse("2026-10-03")))
}
