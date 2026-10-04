package com.scheduleplan.data.focus

import com.google.gson.annotations.SerializedName
import com.scheduleplan.data.sync.focus.FocusSyncCodec
import java.time.LocalDate
import java.time.ZoneId

/** User-selected local natural days; wire scope is UTC [from, to), by endedAt. */
data class FocusReportScope(
    val primaryTagIds: List<Long>, val dateFrom: String, val dateTo: String,
    val timeZone: String = "Asia/Shanghai"
) {
    init {
        require(primaryTagIds.size in 1..5 && primaryTagIds.distinct().size == primaryTagIds.size && primaryTagIds.all { it > 0 })
        val span = FocusSyncCodec.millis(dateTo) - FocusSyncCodec.millis(dateFrom)
        require(span in 1..180L * 86_400_000)
        ZoneId.of(timeZone)
    }
    fun wire() = FocusWireScope(primaryTagIds.sorted(), dateFrom, dateTo)
    fun chatContext() = FocusAnalysisContext(primaryTagIds.sorted(), dateFrom, dateTo)
    companion object {
        fun last28Days(ids: List<Long>, today: LocalDate = LocalDate.now(ZoneId.of("Asia/Shanghai"))) =
            localDays(ids, today.minusDays(28), today.minusDays(1))
        fun localDays(ids: List<Long>, first: LocalDate, lastInclusive: LocalDate,
            zone: ZoneId = ZoneId.of("Asia/Shanghai")): FocusReportScope {
            require(!lastInclusive.isBefore(first))
            return FocusReportScope(ids.sorted(),
                FocusSyncCodec.timestamp(first.atStartOfDay(zone).toInstant().toEpochMilli()),
                FocusSyncCodec.timestamp(lastInclusive.plusDays(1).atStartOfDay(zone).toInstant().toEpochMilli()), zone.id)
        }
    }
}

data class FocusWireScope(val primaryTagIds: List<Long>, val dateFrom: String, val dateTo: String)

data class FocusAnalysisContext(
    @SerializedName("primary_tag_ids") val primaryTagIds: List<Long>,
    @SerializedName("date_from") val dateFrom: String,
    @SerializedName("date_to") val dateTo: String
) {
    fun validated(): FocusAnalysisContext {
        FocusReportScope(primaryTagIds, dateFrom, dateTo)
        return this
    }
}
