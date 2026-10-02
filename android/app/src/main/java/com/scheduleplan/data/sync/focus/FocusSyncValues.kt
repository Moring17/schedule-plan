package com.scheduleplan.data.sync.focus

/** Wire values are deliberately independent of Room entities and UI models. */
interface FocusWireValue { fun fields(): List<Pair<String, Any?>> }

enum class FocusDataType(val countField: String) {
    EVENTS("events"), SENSOR_PACKETS("sensorPackets"), SENSOR_GAPS("sensorGaps"),
    HRV_WINDOWS("hrvWindows"), LOCAL_SUGGESTIONS("localSuggestions")
}

data class SensorPacketRecord(
    val connectionGeneration: Int, val sequenceNo: Long, val receivedAt: String,
    val heartRateBpm: Int, val rrSource: String, val rrRaw1024: List<Int>,
    val energyExpended: Int?, val sensorContact: String
) : FocusWireValue {
    override fun fields() = listOf("connectionGeneration" to connectionGeneration,
        "sequenceNo" to sequenceNo, "receivedAt" to receivedAt, "heartRateBpm" to heartRateBpm,
        "rrSource" to rrSource, "rrRaw1024" to rrRaw1024, "energyExpended" to energyExpended,
        "sensorContact" to sensorContact)
}

data class EventRecord(val eventKey: String, val type: String, val source: String,
    val startedAt: String, val endedAt: String?, val reasonCode: String?,
    val relatedWindowEndedAt: String?) : FocusWireValue {
    override fun fields() = listOf("eventKey" to eventKey, "type" to type, "source" to source,
        "startedAt" to startedAt, "endedAt" to endedAt, "reasonCode" to reasonCode,
        "relatedWindowEndedAt" to relatedWindowEndedAt)
}

data class SensorGapRecord(val gapKey: String, val startedAt: String, val endedAt: String,
    val reasonCode: String) : FocusWireValue {
    override fun fields() = listOf("gapKey" to gapKey, "startedAt" to startedAt,
        "endedAt" to endedAt, "reasonCode" to reasonCode)
}

data class HrvWindowRecord(
    val windowStartedAt: String, val windowEndedAt: String, val meanHeartRateBpm: Double?,
    val validRrCount: Int, val totalRrCount: Int, val coverage: Double, val rejectionRatio: Double?,
    val quality: String, val qualityReasons: List<String>, val rmssdMillis: Double?,
    val lnRmssd: Double?, val sdnnMillis: Double?, val hrvAlgorithmVersion: String,
    val baselineMeanHeartRateBpm: Double?, val baselineLnRmssd: Double?,
    val currentLoadScore: Double?, val trend: String, val trendReasons: List<String>,
    val trendAlgorithmVersion: String
) : FocusWireValue {
    override fun fields() = listOf("windowStartedAt" to windowStartedAt, "windowEndedAt" to windowEndedAt,
        "meanHeartRateBpm" to meanHeartRateBpm, "validRrCount" to validRrCount, "totalRrCount" to totalRrCount,
        "coverage" to coverage, "rejectionRatio" to rejectionRatio, "quality" to quality,
        "qualityReasons" to qualityReasons, "rmssdMillis" to rmssdMillis, "lnRmssd" to lnRmssd,
        "sdnnMillis" to sdnnMillis, "hrvAlgorithmVersion" to hrvAlgorithmVersion,
        "baselineMeanHeartRateBpm" to baselineMeanHeartRateBpm, "baselineLnRmssd" to baselineLnRmssd,
        "currentLoadScore" to currentLoadScore, "trend" to trend, "trendReasons" to trendReasons,
        "trendAlgorithmVersion" to trendAlgorithmVersion)
}

data class LocalSuggestionRecord(val windowEndedAt: String, val durationMinutes: Int,
    val generatedAt: String, val status: String, val respondedAt: String?,
    val source: String = "LOCAL_ALGORITHM") : FocusWireValue {
    override fun fields() = listOf("windowEndedAt" to windowEndedAt, "durationMinutes" to durationMinutes,
        "generatedAt" to generatedAt, "status" to status, "respondedAt" to respondedAt, "source" to source)
}

data class FocusDomainStatus(val expectedRecords: Int, val requiredRecords: Int,
    val receivedRecords: Int, val receivedChunks: List<Int>, val state: String)
data class FocusRemoteStatus(val serverSessionId: Long, val clientSessionId: String,
    val clientUpdatedAt: String, val state: String, val domains: Map<String, FocusDomainStatus>)
data class FocusChunkPayload(val dataType: FocusDataType, val chunkIndex: Int, val totalChunks: Int,
    val recordCount: Int, val recordsSha256: String, val recordsJson: String, val body: String)
data class PreparedFocusRevision(val clientSessionId: String, val clientUpdatedAt: String,
    val manifestBody: String, val expected: Map<FocusDataType, Int>, val chunks: List<FocusChunkPayload>)

class FocusSyncFailure(val errorCode: String, val httpStatus: Int = 0,
    val retryAfterMillis: Long? = null) : Exception(errorCode)
