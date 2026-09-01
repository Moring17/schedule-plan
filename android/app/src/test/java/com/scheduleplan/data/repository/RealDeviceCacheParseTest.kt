package com.scheduleplan.data.repository

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.scheduleplan.data.remote.dto.MemoryItemDto
import org.junit.Assert.assertEquals
import org.junit.Test

/** 真机缓存 JSON 解析验证：确认离线记忆页缓存可被 Gson 读回。 */
class RealDeviceCacheParseTest {

    @Test
    fun parseRealMemoriesCacheJson() {
        val json =
            """[{"content":"用户考研，报考方向为 11408（政治+英语一+数学一+408 计算机学科专业基础综合），以 12 月 20 日为目标节点，考研上岸是短期核心目标。","created_at":"2026-08-29T15:37:42","id":12,"importance":5,"is_unresolved":false,"tags":"考研,11408,408","type":"event"},{"content":"用户的性别代词是 he（他），不是 she。称呼和代指时用\"他\"。","created_at":"2026-08-29T09:14:31","id":5,"importance":5,"is_unresolved":false,"tags":"称呼,代词","type":"profile"}]"""
        val type = object : TypeToken<List<MemoryItemDto>>() {}.type
        val list: List<MemoryItemDto> = Gson().fromJson(json, type)
        assertEquals(2, list.size)
        assertEquals("用户考研，报考方向为 11408（政治+英语一+数学一+408 计算机学科专业基础综合），以 12 月 20 日为目标节点，考研上岸是短期核心目标。", list[0].content)
        assertEquals("用户的性别代词是 he（他），不是 she。称呼和代指时用\"他\"。", list[1].content)
    }
}
