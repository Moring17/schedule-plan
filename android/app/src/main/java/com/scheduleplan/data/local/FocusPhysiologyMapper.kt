package com.scheduleplan.data.local

import com.scheduleplan.data.local.entity.FocusSensorSampleEntity
import com.scheduleplan.data.local.entity.FocusHrvWindowEntity
import com.scheduleplan.domain.focus.physiology.HeartRateMeasurement
import com.scheduleplan.domain.focus.physiology.HeartRatePacket
import com.scheduleplan.domain.focus.physiology.RrSource
import com.scheduleplan.domain.focus.physiology.SensorContactStatus
import com.scheduleplan.domain.focus.physiology.HrvWindowResult
import com.scheduleplan.domain.focus.physiology.HrvWindowQuality
import com.scheduleplan.domain.focus.physiology.HrvWindowQualityReason
import com.scheduleplan.domain.focus.physiology.PhysiologyTrendEvaluation
import com.scheduleplan.domain.focus.physiology.PhysiologyTrendReason
import com.scheduleplan.domain.focus.physiology.PhysiologicalLoadTrend
import com.scheduleplan.domain.focus.physiology.FocusRestSuggestion
import com.scheduleplan.domain.focus.analysis.FocusRestSuggestionStatus
import com.scheduleplan.domain.focus.analysis.FocusRestSuggestionRecord
import org.json.JSONArray

object FocusPhysiologyMapper {
    fun HrvWindowResult.toHrvWindowEntity(
        sessionId: Long,
        evaluation: PhysiologyTrendEvaluation
    ): FocusHrvWindowEntity {
        if (quality == HrvWindowQuality.INSUFFICIENT) {
            require(rmssdMillis == null && lnRmssd == null && sdnnMillis == null)
            require(evaluation.currentLoadScore == null)
        }
        return FocusHrvWindowEntity(
            sessionId = sessionId,
            windowStartedAt = windowStartedAtMillis,
            windowEndedAt = windowEndedAtMillis,
            meanHeartRateBpm = meanHeartRateBpm,
            validRrCount = validRrCount,
            totalRrCount = totalRrCount,
            coverage = coverage,
            rejectionRatio = rejectionRatio,
            quality = quality.name,
            qualityReasonsJson = enumNamesJson(qualityReasons),
            rmssdMillis = rmssdMillis,
            lnRmssd = lnRmssd,
            sdnnMillis = sdnnMillis,
            hrvAlgorithmVersion = algorithmVersion,
            baselineMeanHeartRateBpm = evaluation.baselineMeanHeartRateBpm,
            baselineLnRmssd = evaluation.baselineLnRmssd,
            currentLoadScore = evaluation.currentLoadScore,
            trend = evaluation.trend.name,
            trendReasonsJson = enumNamesJson(evaluation.reasons),
            trendAlgorithmVersion = evaluation.algorithmVersion,
            suggestionDurationMinutes = evaluation.restSuggestion?.durationMinutes,
            suggestionGeneratedAt = evaluation.restSuggestion?.generatedAtMillis,
            suggestionStatus = evaluation.restSuggestion?.let {
                FocusRestSuggestionStatus.PENDING.name
            },
            suggestionRespondedAt = null
        )
    }

    fun FocusHrvWindowEntity.toHrvWindowResult(): HrvWindowResult = HrvWindowResult(
        windowStartedAtMillis = windowStartedAt,
        windowEndedAtMillis = windowEndedAt,
        meanHeartRateBpm = meanHeartRateBpm,
        validRrCount = validRrCount,
        totalRrCount = totalRrCount,
        coverage = coverage,
        rejectionRatio = rejectionRatio,
        quality = enumValueOf<HrvWindowQuality>(quality),
        qualityReasons = enumNames<HrvWindowQualityReason>(qualityReasonsJson),
        rmssdMillis = rmssdMillis,
        lnRmssd = lnRmssd,
        sdnnMillis = sdnnMillis,
        algorithmVersion = hrvAlgorithmVersion
    )

    fun FocusHrvWindowEntity.toTrendEvaluation(): PhysiologyTrendEvaluation =
        PhysiologyTrendEvaluation(
            baselineMeanHeartRateBpm = baselineMeanHeartRateBpm,
            baselineLnRmssd = baselineLnRmssd,
            currentLoadScore = currentLoadScore,
            trend = enumValueOf<PhysiologicalLoadTrend>(trend),
            restSuggestion = if (suggestionStatus == FocusRestSuggestionStatus.PENDING.name) {
                FocusRestSuggestion(
                    durationMinutes = requireNotNull(suggestionDurationMinutes),
                    generatedAtMillis = requireNotNull(suggestionGeneratedAt)
                )
            } else {
                null
            },
            reasons = enumNames<PhysiologyTrendReason>(trendReasonsJson),
            algorithmVersion = trendAlgorithmVersion
        )

    fun FocusHrvWindowEntity.toSuggestionRecord(): FocusRestSuggestionRecord? {
        val storedStatus = suggestionStatus ?: return null
        return FocusRestSuggestionRecord(
            windowEndedAtMillis = windowEndedAt,
            durationMinutes = requireNotNull(suggestionDurationMinutes),
            generatedAtMillis = requireNotNull(suggestionGeneratedAt),
            status = enumValueOf<FocusRestSuggestionStatus>(storedStatus),
            respondedAtMillis = suggestionRespondedAt
        )
    }

    fun HeartRatePacket.toSampleEntity(): FocusSensorSampleEntity {
        val rr = measurement.rrRaw
        require(rr.all { it in 0..65535 }) { "RR values must be UInt16" }
        require((measurement.rrSource == RrSource.ABSENT) == rr.isEmpty()) {
            "RR source and raw values disagree"
        }
        return FocusSensorSampleEntity(
            sessionId = sessionId,
            connectionGeneration = connectionGeneration,
            sequenceNo = sequenceNo,
            receivedAt = receivedAtMillis,
            heartRateBpm = measurement.heartRateBpm,
            rrSource = measurement.rrSource.name,
            rrRawJson = JSONArray().apply { rr.forEach(::put) }.toString(),
            energyExpended = measurement.energyExpended,
            sensorContact = measurement.sensorContact.name
        )
    }

    fun FocusSensorSampleEntity.toHeartRatePacket(): HeartRatePacket {
        val rr = JSONArray(rrRawJson).let { array ->
            (0 until array.length()).map { index ->
                val value = array.get(index)
                require(value is Number && value.toDouble() == value.toInt().toDouble()) {
                    "RR JSON must contain integers"
                }
                value.toInt().also { require(it in 0..65535) { "RR values must be UInt16" } }
            }
        }
        val source = enumValueOf<RrSource>(rrSource)
        require((source == RrSource.ABSENT) == rr.isEmpty()) {
            "RR source and raw values disagree"
        }
        return HeartRatePacket(
            sessionId = sessionId,
            connectionGeneration = connectionGeneration,
            sequenceNo = sequenceNo,
            receivedAtMillis = receivedAt,
            measurement = HeartRateMeasurement(
                heartRateBpm = heartRateBpm,
                rrSource = source,
                rrRaw = rr,
                energyExpended = energyExpended,
                sensorContact = enumValueOf<SensorContactStatus>(sensorContact)
            )
        )
    }

    private fun enumNamesJson(values: Set<Enum<*>>): String =
        JSONArray().apply { values.map { it.name }.sorted().forEach(::put) }.toString()

    private inline fun <reified T : Enum<T>> enumNames(json: String): Set<T> {
        val array = JSONArray(json)
        return (0 until array.length()).map { index ->
            val name = array.get(index)
            require(name is String) { "Reason JSON must contain enum names" }
            enumValueOf<T>(name)
        }.toSet()
    }
}
