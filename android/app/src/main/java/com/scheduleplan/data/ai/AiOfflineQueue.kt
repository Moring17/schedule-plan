package com.scheduleplan.data.ai

import com.google.gson.Gson
import com.scheduleplan.data.local.dao.AiPendingWriteDao
import com.scheduleplan.data.local.entity.AiPendingWriteEntity
import com.scheduleplan.data.remote.AiApiService
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** 离线写队列的业务种类（与 ai_pending_writes.kind 对应）。 */
object PendingKinds {
    const val WHISPER = "whisper"
    const val WHISPER_DELETE = "whisper_delete"
    const val HERS = "hers"
    const val QUOTE = "quote"
    const val USER_PROFILE = "user_profile"
    const val MEMORY_CREATE = "memory_create"
    const val MEMORY_UPDATE = "memory_update"
    const val MEMORY_DELETE = "memory_delete"
    const val PERSONA = "persona"
}

/**
 * AI 功能离线写队列：断网时把悄悄话/本子/摘录入队并立即补 POST，
 * 失败留在库里，之后任何一次 flush 成功即清掉。
 */
@Singleton
class AiOfflineQueue @Inject constructor(
    private val pendingDao: AiPendingWriteDao,
    private val api: AiApiService
) {

    private val gson = Gson()

    suspend fun enqueue(kind: String, payloadJson: String): Long =
        pendingDao.insert(AiPendingWriteEntity(kind = kind, payload = payloadJson))

    /** 设置类数据采用覆盖语义：离线期间连续编辑只补传最终版本。 */
    suspend fun replace(kind: String, payloadJson: String) {
        pendingDao.deleteByKind(kind)
        enqueue(kind, payloadJson)
    }

    suspend fun items(kind: String): List<AiPendingWriteEntity> = pendingDao.getByKind(kind)

    suspend fun removeById(id: Long) = pendingDao.deleteById(id)

    /** 尝试把队列里所有种类全部补传；全部成功返回 true。 */
    suspend fun flush(): Boolean {
        var allCleared = true
        for (kind in listOf(
            PendingKinds.WHISPER,
            PendingKinds.WHISPER_DELETE,
            PendingKinds.HERS,
            PendingKinds.QUOTE,
            PendingKinds.USER_PROFILE,
            PendingKinds.MEMORY_CREATE,
            PendingKinds.MEMORY_UPDATE,
            PendingKinds.MEMORY_DELETE,
            PendingKinds.PERSONA
        )) {
            val rows = pendingDao.getByKind(kind)
            for (row in rows) {
                val ok = try {
                    postOne(kind, row.payload)
                } catch (e: Exception) {
                    false
                }
                if (ok) {
                    pendingDao.deleteById(row.id)
                } else {
                    allCleared = false
                }
            }
        }
        return allCleared
    }

    private suspend fun postOne(kind: String, payloadJson: String): Boolean {
        val map = gson.fromJson(payloadJson, Map::class.java)
            as? Map<String, Any?> ?: return false
        fun text(key: String): String = map[key]?.toString().orEmpty()
        fun long(key: String): Long? = when (val value = map[key]) {
            is Number -> value.toLong()
            else -> value?.toString()?.toLongOrNull()
        }
        fun bool(key: String, default: Boolean): Boolean = when (val value = map[key]) {
            is Boolean -> value
            else -> value?.toString()?.toBooleanStrictOrNull() ?: default
        }
        fun sourceIds(): List<Long> = (map["source_message_ids"] as? List<*>)
            .orEmpty()
            .mapNotNull { (it as? Number)?.toLong() }
        val r = when (kind) {
            PendingKinds.WHISPER -> api.postWhisper(mapOf("who" to "her", "text" to text("text")))
            PendingKinds.WHISPER_DELETE -> api.deleteWhisper(long("id") ?: return false)
            PendingKinds.HERS -> api.postHerDiary(mapOf("text" to text("text")))
            PendingKinds.QUOTE -> api.postQuote(mapOf("quote" to text("quote"), "note" to ""))
            PendingKinds.USER_PROFILE -> api.updateUserProfile(
                mapOf(
                    "nickname" to text("nickname"),
                    "relationship" to text("relationship"),
                    "preferences" to text("preferences"),
                    "habits" to text("habits"),
                    "notes" to text("notes")
                )
            )
            PendingKinds.MEMORY_CREATE -> api.createMemory(
                mapOf(
                    "title" to text("title"),
                    "content" to text("content"),
                    "importance" to (long("importance")?.toInt() ?: 3),
                    "layer" to text("layer"),
                    "status" to text("status").ifBlank { "approved" },
                    "injection_enabled" to bool("injection_enabled", true),
                    "source_message_ids" to sourceIds()
                )
            )
            PendingKinds.MEMORY_UPDATE -> api.updateMemory(
                long("id") ?: return false,
                mapOf(
                    "title" to text("title"),
                    "content" to text("content"),
                    "importance" to (long("importance")?.toInt() ?: 3),
                    "layer" to text("layer"),
                    "status" to text("status").ifBlank { "approved" },
                    "injection_enabled" to bool("injection_enabled", true),
                    "source_message_ids" to sourceIds()
                )
            )
            PendingKinds.MEMORY_DELETE -> {
                api.deleteMemory(long("id") ?: return false)
            }
            PendingKinds.PERSONA -> api.updatePersona(mapOf("content" to text("content")))
            else -> return false
        }
        if (!r.isSuccessful) throw IOException("HTTP ${r.code()}")
        return true
    }
}
