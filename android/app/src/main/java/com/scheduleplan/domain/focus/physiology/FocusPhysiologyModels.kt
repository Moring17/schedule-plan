package com.scheduleplan.domain.focus.physiology

enum class RrSource {
    DEVICE,
    ABSENT
}

enum class SensorContactStatus {
    NOT_SUPPORTED,
    DETECTED,
    NOT_DETECTED
}

data class HeartRateMeasurement(
    val heartRateBpm: Int,
    val rrSource: RrSource,
    val rrRaw: List<Int>,
    val energyExpended: Int?,
    val sensorContact: SensorContactStatus
)

enum class HeartRateMeasurementMalformedReason {
    EMPTY_PACKET,
    HEART_RATE_TRUNCATED,
    ENERGY_EXPENDED_TRUNCATED,
    RR_INTERVAL_TRUNCATED,
    UNEXPECTED_TRAILING_DATA
}

sealed interface HeartRateMeasurementParseResult {
    data class Parsed(
        val measurement: HeartRateMeasurement
    ) : HeartRateMeasurementParseResult

    data class Malformed(
        val reason: HeartRateMeasurementMalformedReason
    ) : HeartRateMeasurementParseResult
}

enum class FocusPhysiologyState {
    NOT_CONFIGURED,
    PERMISSION_REQUIRED,
    BLUETOOTH_OFF,
    CONNECTING,
    STREAMING_BPM_ONLY,
    WARMING_UP_RR,
    STREAMING_RR,
    RECONNECTING,
    UNAVAILABLE
}

data class FocusPhysiologySnapshot(
    val sessionId: Long,
    val state: FocusPhysiologyState,
    val latestHeartRateBpm: Int? = null,
    val latestWindow: HrvWindowResult? = null,
    val latestTrendEvaluation: PhysiologyTrendEvaluation? = null
)

sealed interface FocusPhysiologyStartResult {
    data object Started : FocusPhysiologyStartResult
    data object AlreadyRunning : FocusPhysiologyStartResult
    data object NotConfigured : FocusPhysiologyStartResult
    data object PermissionRequired : FocusPhysiologyStartResult
    data object BluetoothOff : FocusPhysiologyStartResult
    data class AnotherSessionRunning(
        val sessionId: Long
    ) : FocusPhysiologyStartResult

    data class Failed(
        val reason: FocusPhysiologyFailure
    ) : FocusPhysiologyStartResult
}

enum class FocusPhysiologyFailure {
    SERVICE_START_REJECTED,
    STORAGE_UNAVAILABLE,
    UNKNOWN
}

data class FocusRestSuggestion(
    val durationMinutes: Int,
    val generatedAtMillis: Long
)
