package com.scheduleplan.data.local.entity

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.PrimaryKey

/** Gadgetbridge 每日健康聚合：一天一行，GB 是唯一写方（upsert 整行 REPLACE）。 */
@Entity(tableName = "gb_health_daily")
data class GbHealthDailyEntity(
    @PrimaryKey @ColumnInfo(name = "epoch_day") val epochDay: Long,
    @ColumnInfo(name = "steps") val steps: Int,
    @ColumnInfo(name = "calories") val calories: Int?,
    @ColumnInfo(name = "hr_resting") val hrResting: Int?,
    @ColumnInfo(name = "hr_avg") val hrAvg: Int?,
    @ColumnInfo(name = "hr_max") val hrMax: Int?,
    @ColumnInfo(name = "spo2_avg") val spo2Avg: Int?,
    @ColumnInfo(name = "stress_avg") val stressAvg: Int?,
    @ColumnInfo(name = "sleep_total_min") val sleepTotalMin: Int?,
    @ColumnInfo(name = "sleep_deep_min") val sleepDeepMin: Int?,
    @ColumnInfo(name = "sleep_light_min") val sleepLightMin: Int?,
    @ColumnInfo(name = "sleep_rem_min") val sleepRemMin: Int?,
    @ColumnInfo(name = "sleep_start_ts") val sleepStartTs: Long?,
    @ColumnInfo(name = "sleep_end_ts") val sleepEndTs: Long?,
    @ColumnInfo(name = "updated_at") val updatedAt: Long
)
