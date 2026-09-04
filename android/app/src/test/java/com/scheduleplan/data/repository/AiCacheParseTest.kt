package com.scheduleplan.data.repository

import com.google.gson.Gson
import com.google.gson.reflect.TypeToken
import com.scheduleplan.data.remote.dto.MemoryItemDto
import com.scheduleplan.data.remote.dto.UserProfileData
import com.scheduleplan.ui.screens.memories.titleOrExcerpt
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Test

/** 复现：离线缓存 JSON → Gson 反序列化 DTO 是否可用。 */
class AiCacheParseTest {

    @Test
    fun parseMemoriesCache() {
        val json =
            """[{"content":"用户性别是 he 不要用 she","created_at":"2026-08-29T09:14:31","id":5,"importance":5,"is_unresolved":false,"tags":"称呼,性别","type":"profile"}]"""
        val type = object : TypeToken<List<MemoryItemDto>>() {}.type
        val list: List<MemoryItemDto> = Gson().fromJson(json, type)
        assertNotNull(list)
        assertEquals(1, list.size)
        assertEquals(5L, list[0].id)
        assertEquals("称呼,性别", list[0].tags)
        assertEquals("用户性别是 he 不要用 she", list[0].titleOrExcerpt())
    }

    @Test
    fun parseUserProfileCache() {
        val json =
            """{"habits":"晚睡","nickname":"小明","notes":"其他","preferences":"咖啡","relationship":"朋友"}"""
        val profile: UserProfileData = Gson().fromJson(json, UserProfileData::class.java)
        assertNotNull(profile)
        assertEquals("小明", profile.nickname)
        assertEquals("晚睡", profile.habits)
    }
}
