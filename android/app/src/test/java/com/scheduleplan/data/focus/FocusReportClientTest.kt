package com.scheduleplan.data.focus

import kotlinx.coroutines.runBlocking
import okhttp3.*
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.ResponseBody.Companion.toResponseBody
import org.junit.Assert.*
import org.junit.Test
import retrofit2.Retrofit
import java.time.LocalDate

class FocusReportClientTest {
    @Test fun `fractional duration is not silently coerced to an approved integer preset`() {
        val candidate = reportWithCandidate().candidateJson()
        candidate.addProperty("parameter", 25.5)
        val report = com.google.gson.JsonParser.parseString(reportFixture()).asJsonObject["data"].asJsonObject
        report["candidates"].asJsonArray.add(candidate)
        assertThrows(FocusReportFailure::class.java) {
            FocusReportContract.report(report, FocusReportScope.last28Days(listOf(3L), LocalDate.parse("2026-10-03")))
        }
    }
    @Test fun `report uses selected scope and independent branches without zero filling`() = runBlocking {
        var captured: Request? = null
        val client = FocusReportClient(Retrofit.Builder().baseUrl("https://isolated.invalid/api/v1/")
            .client(OkHttpClient.Builder().addInterceptor { chain ->
                captured = chain.request()
                Response.Builder().request(chain.request()).protocol(Protocol.HTTP_1_1).code(200).message("OK")
                    .body(reportFixture().toResponseBody("application/json".toMediaType())).build()
            }.build()).build().create(com.scheduleplan.data.remote.FocusReportApi::class.java))
        val scope = FocusReportScope.last28Days(listOf(3L), LocalDate.parse("2026-10-03"))
        val report = client.report(scope)
        assertEquals("3", captured!!.url.queryParameter("primary_tag_ids"))
        assertEquals(scope.dateFrom, captured!!.url.queryParameter("date_from"))
        assertEquals(scope.dateTo, captured!!.url.queryParameter("date_to"))
        assertEquals("READY", report.tags.single().availability.behavior)
        assertEquals("ACCUMULATING", report.tags.single().availability.planAssociation)
        assertEquals("UNAVAILABLE", report.tags.single().availability.physiology)
        assertNull(report.tags.single().behavior.metrics!!["startDeviationMillis"]!!.median)
        assertEquals(5, report.tags.single().behavior.metrics!!["startDeviationMillis"]!!.missing)
    }
}

private fun FocusTagReport.candidateJson() = com.google.gson.JsonParser.parseString(com.google.gson.Gson().toJson(candidates.single())).asJsonObject

internal fun reportFixture() = """{
 "code":200,"data":{
 "reportVersion":"focus-tag-report.v1","policyVersion":"m8f-f5-advice-v1",
 "scope":{"primaryTagIds":[3],"dateFrom":"2026-09-04T16:00:00.000Z","dateTo":"2026-10-02T16:00:00.000Z"},
 "asOf":"2026-10-03T00:00:00.000Z","cohortDigest":"${"a".repeat(64)}","cohortCount":5,
 "tags":[{"primaryTagId":3,"label":"同名学习","labelBasis":"LATEST_SESSION_NAME_SNAPSHOT",
 "counts":{"total":5,"behaviorValid":5,"excluded":0,"reasonCounts":{},"versionCounts":{"m8d-d1-behavior-v1":5},"independentPlans":2,"knownPlanOutcomes":2,"unknownPlanOutcomes":3,"rrCapability":0,"rrValid":0},
 "availability":{"behavior":"READY","planAssociation":"ACCUMULATING","physiology":"UNAVAILABLE"},
 "behavior":{"version":"m8d-d1-behavior-v1","metrics":{"startDeviationMillis":{"n":0,"missing":5,"median":null,"min":null,"max":null}},"comparison":null,"targetComposition":[],"otherTargetCount":0},
 "planAssociation":{"basis":"TERMINAL_PLAN_OBSERVATION_NOT_CAUSAL","unavailableReason":"NEED_FIVE_PAIRED_PLANS","counts":{"identified":2,"paired":2,"done":1,"notDone":1,"cancelled":0,"unknown":3,"noBehavior":0,"missingIdentitySessions":0},"done":null,"notDone":null,"difference":null},
 "physiology":{"version":"m8d-d1-v1","unavailableReason":"NO_RR_VALID_SESSIONS","reasonCounts":{},"versionCounts":{},"windowExclusionCounts":{},"metrics":null,"pairedBehaviorScore":null,"behaviorComparison":null,"comparisonUnavailableReason":"NEED_FIVE_RR_SESSIONS"}}],
 "candidates":[],"evidence":[],"evidenceOmitted":0,"limitations":["DESCRIPTIVE_NOT_CAUSAL"]}}
""".trimIndent()
