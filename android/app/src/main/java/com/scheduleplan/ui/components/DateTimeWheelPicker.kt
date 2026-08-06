package com.scheduleplan.ui.components

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Row
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import java.time.LocalDateTime
import java.time.YearMonth

/**
 * 四列循环滚轮（月/日/时/分）时间选择器：年份固定为 initial 的年份（新建为当前年），
 * 月变化时日期列按当月天数重建并钳制。
 */
@Composable
fun DateTimeWheelPicker(
    initial: LocalDateTime,
    onDateTimeChange: (LocalDateTime) -> Unit,
    modifier: Modifier = Modifier
) {
    // 固定年份：新建时 initial 为当前日期，编辑时保留计划原年份
    val year = initial.year
    val monthList = (1..12).map { "${it}月" }
    val hourList = (0..23).map { "%02d".format(it) }
    val minuteList = (0..59).map { "%02d".format(it) }

    var month by remember { mutableIntStateOf(initial.monthValue) }
    var day by remember { mutableIntStateOf(initial.dayOfMonth) }
    var hour by remember { mutableIntStateOf(initial.hour) }
    var minute by remember { mutableIntStateOf(initial.minute) }

    val daysInMonth = remember(year, month) {
        YearMonth.of(year, month).lengthOfMonth()
    }
    val dayList = remember(daysInMonth) { (1..daysInMonth).map { "$it" } }

    fun emit() {
        onDateTimeChange(
            LocalDateTime.of(year, month, day.coerceIn(1, daysInMonth), hour, minute)
        )
    }

    Row(
        modifier = modifier,
        horizontalArrangement = Arrangement.SpaceEvenly
    ) {
        WheelPicker(
            items = monthList,
            initialIndex = initial.monthValue - 1,
            onIndexChange = { month = it + 1; emit() },
            modifier = Modifier.weight(1f)
        )
        // 日列：月份天数变化时重建，保证钳制后的日期正确居中
        key(daysInMonth) {
            WheelPicker(
                items = dayList,
                initialIndex = (day.coerceIn(1, daysInMonth) - 1).coerceAtLeast(0),
                onIndexChange = { day = it + 1; emit() },
                modifier = Modifier.weight(1f)
            )
        }
        WheelPicker(
            items = hourList,
            initialIndex = initial.hour,
            onIndexChange = { hour = it; emit() },
            modifier = Modifier.weight(1f)
        )
        WheelPicker(
            items = minuteList,
            initialIndex = initial.minute,
            onIndexChange = { minute = it; emit() },
            modifier = Modifier.weight(1f)
        )
    }
}
