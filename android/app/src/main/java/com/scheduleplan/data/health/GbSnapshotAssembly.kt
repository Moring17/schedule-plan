package com.scheduleplan.data.health

import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

internal fun validRestingHeartRate(value: Int?): Int? = value?.takeIf { it > 0 }

/** GB 原始活动值的统一校验；压力瞬时 0 是未测量，汇总压力 0 仍可有效。 */
internal fun activityReading(
    timestampMs: Long,
    heartRate: Int?,
    spo2: Int?,
    stress: Int?,
    steps: Int? = null
): GbActivitySample = GbActivitySample(
    timestampMs = timestampMs,
    heartRate = heartRate?.takeIf { it > 0 },
    spo2 = spo2?.takeIf { it in 50..100 },
    stress = stress?.takeIf { it in 1..100 },
    steps = steps?.takeIf { it > 0 }
)

/** 一张快照的所有日间指标必须来自同一天；当天任一有效活动值优先于旧汇总。 */
internal fun assembleDailySnapshot(
    summaries: List<GbHealthSnapshot>,
    activity: List<GbActivitySample>,
    today: LocalDate,
    zone: ZoneId = ZoneId.systemDefault()
): GbHealthSnapshot {
    val window = (today.toEpochDay() - 2)..today.toEpochDay()
    fun GbHealthSnapshot.hasData() = steps > 0 ||
        listOfNotNull(calories, hrResting, hrAvg, hrMax, spo2, stress).isNotEmpty()
    val validSummaries = summaries.filter { it.dataDay in window && it.hasData() }
    val samplesByDay = activity.filter {
        listOfNotNull(it.heartRate, it.spo2, it.stress, it.steps).isNotEmpty()
    }.groupBy { Instant.ofEpochMilli(it.timestampMs).atZone(zone).toLocalDate().toEpochDay() }
        .filterKeys { it in window }
    val day = (validSummaries.map { it.dataDay } + samplesByDay.keys).maxOrNull()
        ?: return GbHealthSnapshot(dataDay = today.toEpochDay())
    // 汇总查询按时间倒序，保留该日最新有效整行的既有规则。
    val summary = validSummaries.firstOrNull { it.dataDay == day } ?: GbHealthSnapshot(dataDay = day)
    val samples = samplesByDay[day].orEmpty().sortedByDescending { it.timestampMs }
    val heartRates = samples.mapNotNull { it.heartRate }
    return summary.copy(
        steps = summary.steps.takeIf { it > 0 } ?: samples.mapNotNull { it.steps }.maxOrNull() ?: 0,
        hrAvg = summary.hrAvg ?: heartRates.takeIf { it.isNotEmpty() }?.average()?.toInt(),
        hrMax = summary.hrMax ?: heartRates.maxOrNull(),
        spo2 = summary.spo2 ?: samples.firstNotNullOfOrNull { it.spo2 },
        stress = summary.stress ?: samples.firstNotNullOfOrNull { it.stress }
    )
}
