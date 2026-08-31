package com.scheduleplan.data.ai

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter

class MessageTimeStampTest {

    private val NOW = 1_780_000_000_000L // 固定基准（2026-05-28 前后），测试不依赖系统时钟

    private fun ts(daysAgo: Long = 0, hoursAgo: Long = 0, minsAgo: Long = 0): Long =
        NOW - daysAgo * 86_400_000L - hoursAgo * 3_600_000L - minsAgo * 60_000L

    private fun hm(epoch: Long): String =
        Instant.ofEpochMilli(epoch).atZone(ZoneId.systemDefault()).format(DateTimeFormatter.ofPattern("HH:mm"))

    // ---------- aiStamp：AI 上下文（第一条/跨天/间隔>1h 才标） ----------

    @Test
    fun aiStamp_first_message_full() {
        val t = ts(hoursAgo = 3)
        val expect = Instant.ofEpochMilli(t).atZone(ZoneId.systemDefault())
            .format(DateTimeFormatter.ofPattern("MM-dd HH:mm"))
        assertEquals(expect, MessageTimeStamp.aiStamp(t, 0L))
    }

    @Test
    fun aiStamp_consecutive_no_stamp() {
        val prev = ts(minsAgo = 10)
        val same = prev + 30_000L // 30 秒后
        assertNull(MessageTimeStamp.aiStamp(same, prev))
    }

    @Test
    fun aiStamp_gap_over_hour_hhmm() {
        val prev = ts(minsAgo = 90)
        val later = prev + 3_600_000L + 60_000L // 间隔 > 1 小时
        assertEquals(hm(later), MessageTimeStamp.aiStamp(later, prev))
    }

    @Test
    fun aiStamp_gap_under_hour_no_stamp() {
        val prev = ts(minsAgo = 90)
        val later = prev + 30 * 60_000L
        assertNull(MessageTimeStamp.aiStamp(later, prev))
    }

    // ---------- uiLabel：界面（第一条/间隔>5min/跨天显示，微信式） ----------

    @Test
    fun uiLabel_first_message_shown() {
        val t = ts(minsAgo = 3)
        assertEquals(hm(t), MessageTimeStamp.uiLabel(t, 0L, now = NOW))
    }

    @Test
    fun uiLabel_close_messages_hidden() {
        val prev = ts(minsAgo = 3)
        val later = prev + 60_000L // 1 分钟后
        assertNull(MessageTimeStamp.uiLabel(later, prev, now = NOW))
    }

    @Test
    fun uiLabel_gap_over_5min_shown() {
        val prev = ts(minsAgo = 20)
        val later = prev + 6 * 60_000L
        assertEquals(hm(later), MessageTimeStamp.uiLabel(later, prev, now = NOW))
    }

    @Test
    fun uiLabel_yesterday_shown() {
        val t = ts(daysAgo = 1, hoursAgo = 2)
        assertEquals("昨天 " + hm(t), MessageTimeStamp.uiLabel(t, 0L, now = NOW))
    }

    @Test
    fun uiLabel_cross_day_shown() {
        // prev 昨天，later 今天（2 小时前）：跨天且间隔 > 5 分钟 → 显示今天 HH:mm
        val prev = ts(daysAgo = 1, hoursAgo = 2)
        val later = ts(hoursAgo = 2)
        assertEquals(hm(later), MessageTimeStamp.uiLabel(later, prev, now = NOW))
    }
}
