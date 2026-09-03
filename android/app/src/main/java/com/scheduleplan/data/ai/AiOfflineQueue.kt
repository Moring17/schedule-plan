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
        val map: Map<String, String> = gson.fromJson(payloadJson, Map::class.java)
            as? Map<String, String> ?: return false
        val r = when (kind) {
            PendingKinds.WHISPER -> api.postWhisper(mapOf("who" to "her", "text" to (map["text"] ?: "")))
            PendingKinds.WHISPER_DELETE -> api.deleteWhisper(map["id"]?.toLongOrNull() ?: return false)
            PendingKinds.HERS -> api.postHerDiary(mapOf("text" to (map["text"] ?: "")))
            PendingKinds.QUOTE -> api.postQuote(mapOf("quote" to (map["quote"] ?: ""), "note" to ""))
            PendingKinds.USER_PROFILE -> api.updateUserProfile(
                mapOf(
                    "nickname" to (map["nickname"] ?: ""),
                    "relationship" to (map["relationship"] ?: ""),
                    "preferences" to (map["preferences"] ?: ""),
                    "habits" to (map["habits"] ?: ""),
                    "notes" to (map["notes"] ?: "")
                )
            )
            PendingKinds.MEMORY_CREATE -> api.createMemory(
                mapOf(
                    "content" to (map["content"] ?: ""),
                    "importance" to (map["importance"]?.toIntOrNull() ?: 3)
                )
            )
            PendingKinds.MEMORY_DELETE -> {
                api.deleteMemory(map["id"]?.toLongOrNull() ?: return false)
            }
            PendingKinds.PERSONA -> api.updatePersona(mapOf("content" to (map["content"] ?: "")))
            else -> return false
        }
        if (!r.isSuccessful) throw IOException("HTTP ${r.code()}")
        return true
    }
}
