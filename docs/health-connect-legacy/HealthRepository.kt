package com.scheduleplan.data.health

import androidx.health.connect.client.aggregate.AggregateMetric
import androidx.health.connect.client.records.DistanceRecord
import androidx.health.connect.client.records.StepsRecord
import androidx.health.connect.client.request.AggregateRequest
import androidx.health.connect.client.time.TimeRangeFilter
import java.time.Duration
import java.time.LocalDate
import java.time.ZoneId
import javax.inject.Inject
import javax.inject.Singleton

data class DailyStepsDistance(
    val steps: Long?,
    val distanceMeters: Double?
)

@Singleton
class HealthRepository @Inject constructor(
    private val healthConnectManager: HealthConnectManager
) {

    suspend fun readTodayStepsDistance(): DailyStepsDistance? {
        val client = healthConnectManager.clientOrNull() ?: return null
        val todayStart = LocalDate.now().atStartOfDay(ZoneId.systemDefault()).toInstant()
        val todayEnd = todayStart.plus(Duration.ofDays(1))
        val metrics: Set<AggregateMetric<*>> = setOf(
            StepsRecord.COUNT_TOTAL,
            DistanceRecord.DISTANCE_TOTAL
        )
        val request = AggregateRequest(
            metrics,
            TimeRangeFilter.between(todayStart, todayEnd),
            emptySet()
        )
        return try {
            val result = client.aggregate(request)
            DailyStepsDistance(
                steps = result[StepsRecord.COUNT_TOTAL],
                distanceMeters = result[DistanceRecord.DISTANCE_TOTAL]?.inMeters
            )
        } catch (_: Exception) {
            null
        }
    }
}
