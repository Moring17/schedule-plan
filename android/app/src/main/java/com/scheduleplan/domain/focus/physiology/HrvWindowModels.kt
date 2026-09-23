package com.scheduleplan.domain.focus.physiology

enum class HrvWindowQuality {
    SUFFICIENT,
    INSUFFICIENT
}

enum class HrvWindowQualityReason {
    NO_RR,
    TOO_FEW_VALID_RR,
    COVERAGE_TOO_LOW,
    REJECTION_RATIO_TOO_HIGH,
    SENSOR_GAP,
    FOCUS_EXCLUSION,
    INVALID_TIMELINE
}

data class HrvWindowResult(
    val windowStartedAtMillis: Long,
    val windowEndedAtMillis: Long,
    val meanHeartRateBpm: Double?,
    val validRrCount: Int,
    val totalRrCount: Int,
    val coverage: Double,
    val rejectionRatio: Double?,
    val quality: HrvWindowQuality,
    val qualityReasons: Set<HrvWindowQualityReason>,
    val rmssdMillis: Double?,
    val lnRmssd: Double?,
    val sdnnMillis: Double?,
    val algorithmVersion: String
)

data class PhysiologyWindowBlock(
    val startedAtMillis: Long,
    val endedAtMillis: Long?,
    val reason: HrvWindowQualityReason
) {
    init {
        require(
            reason == HrvWindowQualityReason.SENSOR_GAP ||
                reason == HrvWindowQualityReason.FOCUS_EXCLUSION
        )
    }
}
