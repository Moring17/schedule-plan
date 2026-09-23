package com.scheduleplan.domain.focus.physiology

import kotlin.math.ln
import kotlin.math.sqrt

object HrvWindowCalculator {
    const val ALGORITHM_VERSION = "m8d-d1-v1"
    private const val WINDOW_MILLIS = 60_000.0
    private const val MIN_RR_MILLIS = 300.0
    private const val MAX_RR_MILLIS = 2_000.0
    private const val MIN_VALID_RR = 30
    private const val MIN_COVERAGE = 0.70
    private const val MAX_REJECTION_RATIO = 0.20

    fun calculate(
        range: PhysiologyWindowRange,
        packets: List<HeartRatePacket>,
        blocks: List<PhysiologyWindowBlock> = emptyList()
    ): HrvWindowResult {
        val packetsInWindow = packets.filter { packet ->
            packet.receivedAtMillis > range.startedAtMillis &&
                packet.receivedAtMillis <= range.endedAtMillis
        }
        val timeline = RrTimeline.build(packetsInWindow)
        val invalidTimeline = timeline is RrTimelineResult.Invalid
        val intervals = when (timeline) {
            is RrTimelineResult.Built -> timeline.intervals
            is RrTimelineResult.Invalid -> emptyList()
        }.filter { interval ->
            interval.endedAtMillis > range.startedAtMillis &&
                interval.endedAtMillis <= range.endedAtMillis
        }.sortedBy(TimedRrInterval::endedAtMillis)
        val validIntervals = intervals.filter { interval ->
            interval.durationMillis in MIN_RR_MILLIS..MAX_RR_MILLIS
        }
        val totalRrCount = intervals.size
        val validRrCount = validIntervals.size
        val coverage = (
            validIntervals.sumOf(TimedRrInterval::durationMillis) / WINDOW_MILLIS
            ).coerceIn(0.0, 1.0)
        val rejectionRatio = if (totalRrCount == 0) {
            null
        } else {
            (totalRrCount - validRrCount).toDouble() / totalRrCount
        }
        val qualityReasons = buildSet {
            blocks.asSequence()
                .filter { block ->
                    block.startedAtMillis < range.endedAtMillis &&
                        (block.endedAtMillis ?: Long.MAX_VALUE) > range.startedAtMillis
                }
                .mapTo(this) { it.reason }
            if (invalidTimeline) add(HrvWindowQualityReason.INVALID_TIMELINE)
            if (totalRrCount == 0) add(HrvWindowQualityReason.NO_RR)
            if (validRrCount < MIN_VALID_RR) add(HrvWindowQualityReason.TOO_FEW_VALID_RR)
            if (coverage < MIN_COVERAGE) add(HrvWindowQualityReason.COVERAGE_TOO_LOW)
            if (rejectionRatio != null && rejectionRatio > MAX_REJECTION_RATIO) {
                add(HrvWindowQualityReason.REJECTION_RATIO_TOO_HIGH)
            }
        }
        val sufficient = qualityReasons.isEmpty()
        val rrMillis = validIntervals.map(TimedRrInterval::durationMillis)
        val rmssd = if (sufficient) rmssd(rrMillis) else null
        val meanHeartRateBpm = packetsInWindow
            .map { it.measurement.heartRateBpm.toDouble() }
            .takeIf(List<Double>::isNotEmpty)
            ?.average()

        return HrvWindowResult(
            windowStartedAtMillis = range.startedAtMillis,
            windowEndedAtMillis = range.endedAtMillis,
            meanHeartRateBpm = meanHeartRateBpm,
            validRrCount = validRrCount,
            totalRrCount = totalRrCount,
            coverage = coverage,
            rejectionRatio = rejectionRatio,
            quality = if (sufficient) {
                HrvWindowQuality.SUFFICIENT
            } else {
                HrvWindowQuality.INSUFFICIENT
            },
            qualityReasons = qualityReasons,
            rmssdMillis = rmssd,
            lnRmssd = rmssd?.takeIf { it > 0.0 }?.let(::ln),
            sdnnMillis = if (sufficient) sampleStandardDeviation(rrMillis) else null,
            algorithmVersion = ALGORITHM_VERSION
        )
    }

    private fun rmssd(values: List<Double>): Double {
        val squaredDifferences = values.zipWithNext { first, second ->
            val difference = second - first
            difference * difference
        }
        return sqrt(squaredDifferences.average())
    }

    private fun sampleStandardDeviation(values: List<Double>): Double {
        val mean = values.average()
        val squaredDeviationSum = values.sumOf { value ->
            val difference = value - mean
            difference * difference
        }
        return sqrt(squaredDeviationSum / (values.size - 1))
    }
}
