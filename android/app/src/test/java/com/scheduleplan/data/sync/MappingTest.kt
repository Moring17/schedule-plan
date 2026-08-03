package com.scheduleplan.data.sync

import com.scheduleplan.domain.model.PlanStatus
import com.scheduleplan.domain.model.Priority
import org.junit.Assert.assertEquals
import org.junit.Test
import java.time.LocalDateTime

class MappingTest {

    @Test
    fun priorityMapsBothDirections() {
        assertEquals("high", priorityToServer(Priority.HIGH))
        assertEquals("low", priorityToServer(Priority.LOW))
        assertEquals(Priority.LOW.value, priorityValueFromServer("low"))
        assertEquals(Priority.MEDIUM.value, priorityValueFromServer("unknown"))
    }

    @Test
    fun statusMapsBothDirections() {
        assertEquals("in_progress", statusToServer(PlanStatus.IN_PROGRESS))
        assertEquals("done", statusToServer(PlanStatus.COMPLETED))
        assertEquals("已完成", statusLabelFromServer("done"))
        assertEquals("待开始", statusLabelFromServer("unknown"))
    }

    @Test
    fun isoTimeParsesAndFormats() {
        val time = LocalDateTime.of(2026, 8, 3, 10, 30)
        assertEquals("2026-08-03T10:30:00", toIsoString(time))
        assertEquals(time, parseIsoTime("2026-08-03T10:30:00"))
    }
}
