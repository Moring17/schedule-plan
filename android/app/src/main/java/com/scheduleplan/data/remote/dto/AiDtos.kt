package com.scheduleplan.data.remote.dto

import com.google.gson.annotations.SerializedName

data class AiHistoryItem(
    @SerializedName("id") val id: Long,
    @SerializedName("role") val role: String,
    @SerializedName("content") val content: String,
    @SerializedName("thinking") val thinking: String? = null,
    @SerializedName("created_at") val createdAt: String? = null
)

data class WhisperItem(
    @SerializedName("id") val id: Long,
    @SerializedName("who") val who: String,
    @SerializedName("text") val text: String,
    @SerializedName("created_at") val createdAt: String? = null
)

data class CalData(
    @SerializedName("events") val events: List<CalEventItem> = emptyList(),
    @SerializedName("moods") val moods: Map<String, MoodItem> = emptyMap()
)

data class CalEventItem(
    @SerializedName("id") val id: Long,
    @SerializedName("date") val date: String,
    @SerializedName("text") val text: String,
    @SerializedName("time") val time: String? = null,
    @SerializedName("yearly") val yearly: Boolean = false,
    @SerializedName("special") val special: Boolean = false
)

data class MoodItem(
    @SerializedName("mood") val mood: String,
    @SerializedName("note") val note: String? = null
)

data class DiaryStoryItem(
    @SerializedName("id") val id: Long,
    @SerializedName("date") val date: String,
    @SerializedName("title") val title: String? = null,
    @SerializedName("content") val content: String,
    @SerializedName("keywords") val keywords: String? = null,
    @SerializedName("intensity") val intensity: Int = 3,
    @SerializedName("valence") val valence: Int = 0,
    @SerializedName("arousal") val arousal: Int = 3,
    @SerializedName("unresolved") val unresolved: Boolean = false
)

data class HerDiaryItem(
    @SerializedName("id") val id: Long,
    @SerializedName("text") val text: String,
    @SerializedName("created_at") val createdAt: String? = null
)

data class NightNoteItem(
    @SerializedName("id") val id: Long,
    @SerializedName("date") val date: String,
    @SerializedName("time") val time: String,
    @SerializedName("content") val content: String
)

data class QuoteItem(
    @SerializedName("id") val id: Long,
    @SerializedName("quote") val quote: String,
    @SerializedName("note") val note: String? = null,
    @SerializedName("ref_date") val refDate: String? = null
)

data class MemoryItemDto(
    @SerializedName("id") val id: Long,
    @SerializedName("type") val type: String,
    @SerializedName("content") val content: String,
    @SerializedName("title") val title: String? = null,
    @SerializedName("importance") val importance: Int = 3,
    @SerializedName("layer") val layer: String = "",
    @SerializedName("status") val status: String = "approved",
    @SerializedName("injection_enabled") val injectionEnabled: Boolean = true,
    @SerializedName("source_message_ids") val sourceMessageIds: List<Long> = emptyList(),
    @SerializedName("is_unresolved") val isUnresolved: Boolean = false,
    @SerializedName("ref_date") val refDate: String? = null,
    @SerializedName("tags") val tags: String? = null,
    @SerializedName("created_at") val createdAt: String? = null,
    @SerializedName("updated_at") val updatedAt: String? = null
)

data class MemoryCreatedDto(
    @SerializedName("id") val id: Long
)

data class PersonaData(
    @SerializedName("content") val content: String
)

data class AiProviderOption(
    @SerializedName("provider") val provider: String = "",
    @SerializedName("model") val model: String = "",
    @SerializedName("base_url") val baseUrl: String = "",
    @SerializedName("configured") val configured: Boolean = false
)

data class AiProviderData(
    @SerializedName("provider") val provider: String = "",
    @SerializedName("model") val model: String = "",
    @SerializedName("configured") val configured: Boolean = false,
    @SerializedName("providers") val providers: List<AiProviderOption> = emptyList()
)

data class HeartbeatStatus(
    @SerializedName("on") val on: Boolean = true,
    @SerializedName("push_on") val pushOn: Boolean = true,
    @SerializedName("count") val count: Int = 0,
    @SerializedName("max") val max: Int = 2,
    @SerializedName("last_at") val lastAt: String? = null,
    @SerializedName("provider") val provider: String? = null,
    @SerializedName("topic_configured") val topicConfigured: Boolean = false,
    @SerializedName("topic") val topic: String? = null
)

data class HeartbeatTriggerResult(
    @SerializedName("ok") val ok: Boolean = false,
    @SerializedName("reason") val reason: String? = null,
    @SerializedName("night_id") val nightId: String? = null,
    @SerializedName("count") val count: Int? = null,
    @SerializedName("message") val message: String? = null
)

data class PushTestResult(
    @SerializedName("id") val id: Long = 0,
    @SerializedName("delivered") val delivered: Boolean = false,
    @SerializedName("provider") val provider: String? = null,
    @SerializedName("topic") val topic: String? = null
)

data class AiNotificationItem(
    @SerializedName("id") val id: Long,
    @SerializedName("type") val type: String? = null,
    @SerializedName("title") val title: String,
    @SerializedName("body") val body: String,
    @SerializedName("created_at") val createdAt: String? = null
)

data class UserProfileData(
    @SerializedName("nickname") val nickname: String = "",
    @SerializedName("relationship") val relationship: String = "",
    @SerializedName("preferences") val preferences: String = "",
    @SerializedName("habits") val habits: String = "",
    @SerializedName("notes") val notes: String = ""
)
