package com.scheduleplan.data.focus

import com.google.gson.Gson
import com.google.gson.JsonElement
import com.google.gson.JsonObject
import com.scheduleplan.data.sync.focus.FocusSyncCodec

data class FocusMetric(val n: Int, val missing: Int, val median: Double?, val min: Double?, val max: Double?)
data class FocusAvailability(val behavior: String, val planAssociation: String, val physiology: String)
data class FocusReportBehavior(val version: String, val metrics: Map<String, FocusMetric>?,
    val comparison: JsonElement?, val targetComposition: List<JsonObject>, val otherTargetCount: Int)
data class FocusReportPhysiology(val version: String, val unavailableReason: String?,
    val reasonCounts: Map<String, Int>, val versionCounts: Map<String, Int>,
    val windowExclusionCounts: Map<String, Int>, val metrics: Map<String, FocusMetric>?,
    val pairedBehaviorScore: FocusMetric?, val behaviorComparison: JsonElement?, val comparisonUnavailableReason: String?)
data class FocusReportTag(val primaryTagId: Long, val label: String?, val labelBasis: String,
    val counts: Map<String, com.google.gson.JsonElement>, val availability: FocusAvailability,
    val behavior: FocusReportBehavior, val planAssociation: JsonObject, val physiology: FocusReportPhysiology)
data class FocusCandidateEvidence(val primaryTagId: Long, val cohortDigest: String, val metrics: Map<String, FocusMetric>)
data class FocusCandidate(val candidateId: String, val kind: String, val reason: String,
    val evidenceRef: FocusCandidateEvidence, val parameter: Int?, val unit: String?, val source: String,
    val limitations: List<String>) {
    fun title(): String = when (kind) {
        "TRY_TARGET_DURATION" -> "尝试 $parameter 分钟专注"
        "REDUCE_INTERRUPTION" -> "尝试减少中断"
        "PREPARE_START" -> "尝试开始前准备"
        else -> "不支持的建议"
    }
}
data class FocusTagReport(val reportVersion: String, val policyVersion: String, val scope: FocusWireScope,
    val asOf: String, val cohortDigest: String, val cohortCount: Int, val tags: List<FocusReportTag>,
    val candidates: List<FocusCandidate>, val evidence: List<JsonObject>, val evidenceOmitted: Int,
    val limitations: List<String>)
data class FocusAdviceView(val id: Long, val state: String, val scope: FocusWireScope,
    val reportVersion: String, val policyVersion: String, val cohortDigest: String, val candidate: FocusCandidate,
    val generatedAt: String, val source: String, val limitations: List<String>, val createdAt: String,
    val decidedAt: String?, val applicationCount: Int, val applications: List<JsonObject>, val applicationsOmitted: Int)

/** Validate the boundary before enabling user actions. Never recompute report statistics. */
object FocusReportContract {
    private val gson = Gson()
    private val hex = Regex("[0-9a-f]{64}")
    fun report(json: JsonObject, requested: FocusReportScope): FocusTagReport = checked {
        json["candidates"].asJsonArray.forEach { rawCandidate(it.asJsonObject) }
        val value = gson.fromJson(json, FocusTagReport::class.java)
        require(value.reportVersion == "focus-tag-report.v1" && value.policyVersion == "m8f-f5-advice-v1")
        require(value.scope == requested.wire() && hex.matches(value.cohortDigest) && value.cohortCount >= 0)
        FocusSyncCodec.millis(value.asOf)
        require(value.tags.map { it.primaryTagId }.sorted() == requested.primaryTagIds.sorted())
        value.tags.forEach { tag ->
            require(tag.availability.behavior in setOf("READY", "ACCUMULATING"))
            require(tag.availability.planAssociation in STATES && tag.availability.physiology in STATES)
            require(tag.behavior.version == "m8d-d1-behavior-v1" && tag.physiology.version == "m8d-d1-v1")
            listOf("total", "behaviorValid", "excluded", "independentPlans", "knownPlanOutcomes",
                "unknownPlanOutcomes", "rrCapability", "rrValid").forEach { require(tag.counts.getValue(it).asInt >= 0) }
            require(tag.counts.getValue("reasonCounts").isJsonObject && tag.counts.getValue("versionCounts").isJsonObject)
            tag.behavior.metrics?.values?.forEach(::metric)
            tag.physiology.metrics?.values?.forEach(::metric)
            require(tag.planAssociation["basis"].asString == "TERMINAL_PLAN_OBSERVATION_NOT_CAUSAL")
        }
        require(value.candidates.size <= 3 && value.candidates.map { it.candidateId }.distinct().size == value.candidates.size)
        value.candidates.forEach { candidate(it, value.scope, value.cohortDigest) }
        require(value.evidence.size <= 20 && value.evidenceOmitted >= 0 && value.limitations.isNotEmpty())
        value
    }
    fun advice(json: JsonObject): FocusAdviceView = checked {
        rawCandidate(json["candidate"].asJsonObject)
        val value = gson.fromJson(json, FocusAdviceView::class.java)
        require(value.id > 0 && value.state in setOf("PROPOSED", "ACCEPTED", "IGNORED", "APPLIED"))
        require(value.reportVersion == "focus-tag-report.v1" && value.policyVersion == "m8f-f5-advice-v1")
        FocusReportScope(value.scope.primaryTagIds, value.scope.dateFrom, value.scope.dateTo)
        candidate(value.candidate, value.scope, value.cohortDigest)
        FocusSyncCodec.millis(value.createdAt); FocusSyncCodec.millis(value.generatedAt)
        value.decidedAt?.let(FocusSyncCodec::millis)
        require(value.state == "PROPOSED" || value.decidedAt != null)
        require(value.applicationCount >= 0 && value.applications.size <= 20 && value.applicationsOmitted >= 0)
        require(value.applicationCount == value.applications.size + value.applicationsOmitted)
        require(if (value.state == "APPLIED") value.applicationCount > 0 else value.applicationCount == 0)
        require(value.source == "DETERMINISTIC_REPORT_POLICY" && value.limitations.contains("ACCEPTANCE_IS_NOT_APPLICATION"))
        value
    }
    private fun rawCandidate(value: JsonObject) {
        val parameter = value["parameter"]
        if (parameter != null && !parameter.isJsonNull) {
            require(parameter.isJsonPrimitive && parameter.asJsonPrimitive.isNumber && parameter.asString.matches(Regex("25|45|60")))
        }
        val id = value["evidenceRef"].asJsonObject["primaryTagId"]
        require(id.isJsonPrimitive && id.asJsonPrimitive.isNumber && id.asString.matches(Regex("[1-9][0-9]*")))
    }
    private fun candidate(value: FocusCandidate, scope: FocusWireScope, digest: String) {
        require(hex.matches(value.candidateId) && hex.matches(digest))
        require(value.evidenceRef.primaryTagId in scope.primaryTagIds && value.evidenceRef.cohortDigest == digest)
        require(value.source == "DETERMINISTIC_REPORT_POLICY" && value.limitations.contains("TRIAL_NOT_PROVEN_EFFECT"))
        require(value.evidenceRef.metrics.isNotEmpty())
        value.evidenceRef.metrics.values.forEach { metric(it); require(it.n >= 5 && it.median != null) }
        when (value.kind) {
            "TRY_TARGET_DURATION" -> require(value.parameter in listOf(25, 45, 60) && value.unit == "MINUTES" && value.reason == "HISTORICAL_CONTINUOUS_AND_TARGET_ALLOW_PRESET")
            "REDUCE_INTERRUPTION" -> require(value.parameter == null && value.unit == null && value.reason == "REPEATED_ABNORMAL_EXITS")
            "PREPARE_START" -> require(value.parameter == null && value.unit == null && value.reason == "MEDIAN_LATE_START")
            else -> error("Unsupported candidate")
        }
    }
    private fun metric(value: FocusMetric) {
        require(value.n >= 0 && value.missing >= 0)
        if (value.n == 0) require(value.median == null && value.min == null && value.max == null)
        else require(value.median?.isFinite() == true && value.min?.isFinite() == true && value.max?.isFinite() == true &&
            value.min <= value.median && value.median <= value.max)
    }
    private fun <T> checked(block: () -> T): T = try { block() }
        catch (error: Exception) { throw FocusReportFailure("INVALID_REPORT", cause = error) }
    private val STATES = setOf("READY", "ACCUMULATING", "UNAVAILABLE")
}
