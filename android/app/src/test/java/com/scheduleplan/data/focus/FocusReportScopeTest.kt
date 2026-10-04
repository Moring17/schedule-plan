package com.scheduleplan.data.focus

import org.junit.Assert.*
import org.junit.Test
import java.time.LocalDate
import java.time.ZoneId

class FocusReportScopeTest {
    @Test fun `invalid identities and overlong ranges are rejected before HTTP`() {
        val from = "2026-01-01T00:00:00.000Z"
        val to = "2026-01-02T00:00:00.000Z"
        listOf(emptyList(), listOf(3L, 3L), listOf(0L), listOf(-1L), (1L..6L).toList()).forEach {
            assertThrows(IllegalArgumentException::class.java) { FocusReportScope(it, from, to) }
        }
        assertThrows(IllegalArgumentException::class.java) { FocusReportScope(listOf(3L), to, from) }
        assertThrows(IllegalArgumentException::class.java) { FocusReportScope(listOf(3L), from, "2026-07-01T00:00:00.001Z") }
    }
    @Test fun `default uses 28 completed local natural days and stable remote tag ids`() {
        val scope = FocusReportScope.last28Days(listOf(9L, 3L), LocalDate.parse("2026-10-03"))
        assertEquals(listOf(3L, 9L), scope.primaryTagIds)
        assertEquals("2026-09-04T16:00:00.000Z", scope.dateFrom)
        assertEquals("2026-10-02T16:00:00.000Z", scope.dateTo)
        assertEquals("Asia/Shanghai", scope.timeZone)
        val dst = FocusReportScope.localDays(listOf(3L), LocalDate.parse("2026-03-08"),
            LocalDate.parse("2026-03-08"), ZoneId.of("America/New_York"))
        assertEquals("2026-03-08T05:00:00.000Z", dst.dateFrom)
        assertEquals("2026-03-09T04:00:00.000Z", dst.dateTo)
    }
}
