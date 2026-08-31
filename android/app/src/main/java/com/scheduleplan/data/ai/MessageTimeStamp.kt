package com.scheduleplan.data.ai

import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.format.DateTimeFormatter

/**
 * 消息时间标注（纯函数，可单测）。
 *
 * 两套规则：
 * - [aiStamp]：AI 上下文用，与后端 `context._msg_stamp` 同款——**只标必要的**，
 *   第一条 / 跨天 / 与上一条间隔 > 60 分钟才带，短格式，token 增量最小化；
 *   连续对话不标（AI 从【当前时间】锚点推断"刚才"，也不破坏前缀缓存）。
 * - [uiLabel]：聊天页显示用（微信式）——第一条 / 与上一条间隔 > 5 分钟 / 跨天
 *   才显示时间标签，格式「HH:mm / 昨天 HH:mm / MM-dd HH:mm / yyyy-MM-dd HH:mm」。
 */
object MessageTimeStamp {

    private val HM = DateTimeFormatter.ofPattern("HH:mm")
    private val MDHM = DateTimeFormatter.ofPattern("MM-dd HH:mm")
    private val YMDHM = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")

    private const val AI_GAP_MS = 60 * 60 * 1000L   // AI 上下文：> 1 小时才标
    private const val UI_GAP_MS = 5 * 60 * 1000L    // 界面：> 5 分钟才标（微信式）

    /** AI 上下文标注：返回短时间戳或 null。epoch ms → 本地墙钟（与服务端落库墙钟一致时语义对齐）。 */
    fun aiStamp(ts: Long, prevTs: Long): String? {
        if (ts <= 0) return null
        val ldt = toLocal(ts)
        if (prevTs <= 0) return ldt.format(MDHM)
        val prev = toLocal(prevTs)
        if (ldt.toLocalDate() != prev.toLocalDate()) return ldt.format(MDHM)
        if (ts - prevTs > AI_GAP_MS) return ldt.format(HM)
        return null
    }

    /** 界面时间标签：返回人类可读文本或 null（不显示）。now 可注入便于测试。 */
    fun uiLabel(ts: Long, prevTs: Long, now: Long = System.currentTimeMillis()): String? {
        if (ts <= 0) return null
        val ldt = toLocal(ts)
        val today = Instant.ofEpochMilli(now).atZone(ZoneId.systemDefault()).toLocalDate()
        return when {
            prevTs <= 0 || ts - prevTs > UI_GAP_MS || ldt.toLocalDate() != toLocal(prevTs).toLocalDate() -> {
                when {
                    ldt.toLocalDate() == today -> ldt.format(HM)
                    ldt.toLocalDate() == today.minusDays(1) -> "昨天 " + ldt.format(HM)
                    ldt.year == today.year -> ldt.format(MDHM)
                    else -> ldt.format(YMDHM)
                }
            }
            else -> null
        }
    }

    private fun toLocal(epochMs: Long): LocalDateTime =
        Instant.ofEpochMilli(epochMs).atZone(ZoneId.systemDefault()).toLocalDateTime()
}
