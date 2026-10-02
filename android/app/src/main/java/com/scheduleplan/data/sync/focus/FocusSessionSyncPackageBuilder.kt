package com.scheduleplan.data.sync.focus

import com.scheduleplan.domain.focus.FocusSessionSnapshot
import com.scheduleplan.domain.focus.analysis.FocusBehaviorScore
import com.scheduleplan.domain.focus.analysis.FocusBehaviorScoreResult
import com.scheduleplan.domain.focus.physiology.HrvWindowCalculator
import com.scheduleplan.domain.focus.physiology.PhysiologyTrendPolicy

data class FocusSyncFacts(val snapshot: FocusSessionSnapshot, val planServerId: Long? = null,
    val tagServerId: Long? = null, val sensorPacketCount: Int = 0, val hasDeviceRr: Boolean = false,
    val packets: List<SensorPacketRecord> = emptyList(), val gaps: List<SensorGapRecord> = emptyList(),
    val windows: List<HrvWindowRecord> = emptyList(), val suggestions: List<LocalSuggestionRecord> = emptyList())

/** Input facts are read consistently once. Never re-analyzes a previously frozen revision. */
class FocusSessionSyncPackageBuilder {
    fun build(clientId: String, facts: FocusSyncFacts, rawAllowed: Boolean = false): PreparedFocusRevision {
        FocusSyncCodec.identity(clientId)
        val session = facts.snapshot.session
        require(!session.isActive && session.endedAt != null && session.result != null)
        require((session.status.name == "COMPLETED") == (session.result.name == "COMPLETED"))
        require(session.endedAt >= session.startedAt && session.targetDurationSec >= 0)
        require(session.planTitleSnapshot.codePointCount(0, session.planTitleSnapshot.length) <= 200)
        require(session.mainTagNameSnapshot.codePointCount(0, session.mainTagNameSnapshot.length) <= 100)
        require(facts.planServerId == null || facts.planServerId > 0)
        require(facts.tagServerId == null || facts.tagServerId > 0)
        require(facts.sensorPacketCount >= 0)
        val revision = FocusSyncCodec.timestamp(session.updatedAt)
        val behavior = FocusBehaviorScore.calculate(facts.snapshot, session.endedAt)
        val scored = behavior as? FocusBehaviorScoreResult.Scored
        val events = facts.snapshot.events.sortedWith(compareBy({ it.startedAt }, { it.id.toString() })).map {
            require(it.id > 0 && it.startedAt in session.startedAt..session.endedAt)
            require(it.endedAt == null || it.endedAt in it.startedAt..session.endedAt)
            val marker = Regex("focus-rest-suggestion:(\\d+):(\\d+)").matchEntire(it.reason.orEmpty())
            val reason = when { it.reason == null -> null
                it.reason == "screen_pinning_released" -> "SCREEN_PINNING_RELEASED"
                marker != null -> "LOCAL_REST_SUGGESTION"
                else -> "OTHER" }
            EventRecord(it.id.toString(), it.type.name, it.source.name,
                FocusSyncCodec.timestamp(it.startedAt), it.endedAt?.let(FocusSyncCodec::timestamp), reason,
                marker?.groupValues?.get(1)?.toLong()?.let(FocusSyncCodec::timestamp))
        }
        require(events.map { it.eventKey }.distinct().size == events.size)
        val versions = wire("behavior" to FocusBehaviorScore.ALGORITHM_VERSION,
            "hrv" to HrvWindowCalculator.ALGORITHM_VERSION, "trend" to PhysiologyTrendPolicy.ALGORITHM_VERSION)
        val sessionValue = wire("planServerId" to facts.planServerId,
            "planTitleSnapshot" to session.planTitleSnapshot, "mainTagServerId" to facts.tagServerId,
            "mainTagNameSnapshot" to session.mainTagNameSnapshot,
            "plannedStartAt" to session.plannedStartAt?.let(FocusSyncCodec::timestamp),
            "targetDurationMillis" to Math.multiplyExact(session.targetDurationSec, 1000L),
            "startedAt" to FocusSyncCodec.timestamp(session.startedAt),
            "endedAt" to FocusSyncCodec.timestamp(session.endedAt), "status" to session.status.name,
            "result" to session.result.name, "createdAt" to FocusSyncCodec.timestamp(session.createdAt),
            "updatedAt" to revision)
        val behaviorValue = wire("scoreStatus" to if (scored == null) "INSUFFICIENT_DURATION" else "SCORED",
            "totalDurationMillis" to behavior.totalDurationMillis,
            "evaluableDurationMillis" to behavior.evaluableDurationMillis,
            "effectiveDurationMillis" to behavior.effectiveDurationMillis,
            "longestContinuousDurationMillis" to behavior.longestContinuousDurationMillis,
            "abnormalExitDurationMillis" to behavior.abnormalExitDurationMillis,
            "abnormalExitCount" to behavior.abnormalExitCount,
            "targetAchievementRate" to behavior.targetAchievementRate,
            "startDeviationMillis" to behavior.startDeviationMillis,
            "sessionResult" to session.result.name, "effectiveRateScore" to scored?.effectiveRateScore,
            "continuityScore" to scored?.continuityScore,
            "distractionControlScore" to scored?.distractionControlScore, "totalScore" to scored?.totalScore)
        validateChildren(facts)
        if (rawAllowed) require(facts.packets.size == facts.sensorPacketCount)
        val domains: Map<FocusDataType, List<FocusWireValue>> = linkedMapOf(
            FocusDataType.EVENTS to events,
            FocusDataType.SENSOR_PACKETS to if (rawAllowed) facts.packets.sortedWith(
                compareBy({ it.receivedAt }, { it.connectionGeneration }, { it.sequenceNo })) else emptyList(),
            FocusDataType.SENSOR_GAPS to facts.gaps.sortedWith(compareBy({ it.startedAt }, { it.gapKey })),
            FocusDataType.HRV_WINDOWS to facts.windows.sortedBy { it.windowEndedAt }.map {
                it.copy(qualityReasons = it.qualityReasons.distinct().sorted(), trendReasons = it.trendReasons.distinct().sorted()) },
            FocusDataType.LOCAL_SUGGESTIONS to facts.suggestions.sortedWith(compareBy({ it.generatedAt }, { it.windowEndedAt })))
        val expected = domains.mapValues { it.value.size }.toMutableMap()
        expected[FocusDataType.SENSOR_PACKETS] = facts.sensorPacketCount
        val manifest = FocusSyncCodec.objectJson(listOf("contractVersion" to FocusSyncCodec.CONTRACT,
            "clientSessionId" to clientId, "clientUpdatedAt" to revision, "analysisVersions" to versions,
            "session" to sessionValue, "behavior" to behaviorValue, "physiologySummary" to physiology(facts),
            "expectedRecords" to wire(*FocusDataType.entries.map { it.countField to expected.getValue(it) }.toTypedArray())))
        if (manifest.toByteArray(Charsets.UTF_8).size > FocusSyncCodec.MAX_BODY_BYTES)
            throw FocusSyncFailure("LOCAL_PAYLOAD_TOO_LARGE")
        return PreparedFocusRevision(clientId, revision, manifest, expected,
            domains.flatMap { (type, records) -> FocusSyncCodec.chunks(clientId, revision, type, records) })
    }

    private fun physiology(facts: FocusSyncFacts): FocusWireValue {
        val capability = when {
            facts.sensorPacketCount == 0 -> "NONE"
            !facts.hasDeviceRr -> "BPM_ONLY"
            facts.windows.any { it.quality == "SUFFICIENT" } -> "RR_VALID"
            else -> "RR_INSUFFICIENT"
        }
        require(!facts.hasDeviceRr || facts.sensorPacketCount > 0)
        val latest = if (capability == "NONE") null else facts.windows.maxByOrNull { it.windowEndedAt }
        require(latest?.quality != "SUFFICIENT" || capability == "RR_VALID")
        val reason = when (capability) { "NONE" -> "NO_SENSOR_SAMPLES"
            "BPM_ONLY" -> "NO_DEVICE_RR"; "RR_INSUFFICIENT" -> "NO_SUFFICIENT_HRV_WINDOW"; else -> null }
        return wire("capability" to capability, "unavailableReasons" to listOfNotNull(reason),
            "latestQuality" to latest?.quality, "latestQualityReasons" to latest?.qualityReasons.orEmpty().sorted(),
            "latestMeanHeartRateBpm" to latest?.meanHeartRateBpm, "latestRmssdMillis" to latest?.rmssdMillis,
            "latestSdnnMillis" to latest?.sdnnMillis, "latestLoadScore" to latest?.currentLoadScore,
            "latestTrend" to latest?.trend,
            "baselineAvailable" to (latest?.baselineMeanHeartRateBpm != null && latest.baselineLnRmssd != null))
    }

    private fun validateChildren(facts: FocusSyncFacts) {
        val session = facts.snapshot.session
        val start = session.startedAt; val end = requireNotNull(session.endedAt)
        fun time(value: String) = FocusSyncCodec.millis(value).also { require(it in start..end) }
        require(facts.packets.map { it.connectionGeneration to it.sequenceNo }.distinct().size == facts.packets.size)
        facts.packets.forEach {
            time(it.receivedAt); require(it.connectionGeneration > 0 && it.sequenceNo >= 0)
            require(it.heartRateBpm in 1..65535 && it.rrRaw1024.all { rr -> rr in 0..65535 })
            require(it.rrSource in listOf("DEVICE", "ABSENT") && (it.rrSource == "DEVICE") == it.rrRaw1024.isNotEmpty())
            require(it.sensorContact in listOf("NOT_SUPPORTED", "DETECTED", "NOT_DETECTED"))
            require(it.energyExpended == null || it.energyExpended in 0..65535)
        }
        require(facts.gaps.map { it.gapKey }.distinct().size == facts.gaps.size)
        facts.gaps.forEach {
            require(time(it.endedAt) >= time(it.startedAt)); require(it.gapKey.matches(Regex("[0-9]{1,20}")))
            require(it.reasonCode in listOf("DISCONNECTED", "CONNECTING", "CONNECTION_FAILED", "BLUETOOTH_OFF",
                "PERMISSION_REQUIRED", "INCOMPATIBLE_DEVICE", "SERVICE_STOPPED", "STORAGE_UNAVAILABLE", "OTHER"))
        }
        require(facts.windows.map { it.windowEndedAt }.distinct().size == facts.windows.size)
        facts.windows.forEach {
            require(time(it.windowEndedAt) > time(it.windowStartedAt))
            require(it.hrvAlgorithmVersion == HrvWindowCalculator.ALGORITHM_VERSION &&
                it.trendAlgorithmVersion == PhysiologyTrendPolicy.ALGORITHM_VERSION)
            require(it.quality in listOf("SUFFICIENT", "INSUFFICIENT"))
            require(it.validRrCount in 0..it.totalRrCount && it.coverage in 0.0..1.0)
            require(it.rejectionRatio == null || it.rejectionRatio in 0.0..1.0)
            require(it.meanHeartRateBpm == null || it.meanHeartRateBpm > 0)
            require(it.rmssdMillis == null || it.rmssdMillis >= 0)
            require(it.sdnnMillis == null || it.sdnnMillis >= 0)
            require(it.currentLoadScore == null || it.currentLoadScore in 0.0..100.0)
            require(it.baselineMeanHeartRateBpm == null || it.baselineMeanHeartRateBpm > 0)
            require(it.qualityReasons.all { reason -> reason in listOf("NO_RR", "TOO_FEW_VALID_RR", "COVERAGE_TOO_LOW",
                "REJECTION_RATIO_TOO_HIGH", "SENSOR_GAP", "FOCUS_EXCLUSION", "INVALID_TIMELINE") })
            require(it.trend in listOf("WARMING_UP", "BASELINE_RANGE", "ELEVATED_SINGLE_WINDOW", "SUSTAINED_ELEVATION", "INDETERMINATE"))
            require(it.trendReasons.all { reason -> reason in listOf("NOT_ENOUGH_BASELINE_WINDOWS", "CURRENT_WINDOW_UNAVAILABLE",
                "HIGH_HEART_RATE", "NON_CONSECUTIVE_ELEVATION", "INSUFFICIENT_FOCUS_DURATION", "SESSION_NOT_FOCUSING",
                "OPEN_EXCLUSION", "COOLDOWN_ACTIVE", "SUGGESTION_LIMIT_REACHED") })
            if (it.quality == "INSUFFICIENT") require(listOf(it.rmssdMillis, it.lnRmssd, it.sdnnMillis, it.currentLoadScore).all { v -> v == null })
            else require(listOf(it.rmssdMillis, it.lnRmssd, it.sdnnMillis).all { v -> v != null })
        }
        require(facts.suggestions.map { it.windowEndedAt }.distinct().size == facts.suggestions.size)
        facts.suggestions.forEach {
            time(it.windowEndedAt); val generated = FocusSyncCodec.millis(it.generatedAt)
            require(it.status in listOf("PENDING", "ACCEPTED", "IGNORED") && it.source == "LOCAL_ALGORITHM")
            require(it.durationMinutes > 0 && (it.status == "PENDING") == (it.respondedAt == null))
            it.respondedAt?.let { response -> require(FocusSyncCodec.millis(response) >= generated) }
        }
    }

    private fun wire(vararg fields: Pair<String, Any?>): FocusWireValue =
        object : FocusWireValue { override fun fields() = fields.toList() }
}
