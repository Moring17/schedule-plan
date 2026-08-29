package com.scheduleplan.data.ai

import com.google.gson.Gson
import com.scheduleplan.data.local.dao.AiPendingWriteDao
import com.scheduleplan.data.local.entity.AiPendingWriteEntity
import com.scheduleplan.data.remote.AiApiService
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/** 离线写队列的三个业务种类（与 ai_pending_writes.kind 对应）。 */
object PendingKinds {
    const val WHISPER = "whisper"
    const val HERS = "hers"
    const val QUOTE = "quote"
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

    suspend fun enqueue(kind: String, payloadJson: String) {
        pendingDao.insert(AiPendingWriteEntity(kind = kind, payload = payloadJson))
    }

    suspend fun items(kind: String): List<AiPendingWriteEntity> = pendingDao.getByKind(kind)

    suspend fun removeById(id: Long) = pendingDao.deleteById(id)

    /** 尝试把队列里所有种类全部补传；全部成功返回 true。 */
    suspend fun flush(): Boolean {
        var allCleared = true
        for (kind in listOf(PendingKinds.WHISPER, PendingKinds.HERS, PendingKinds.QUOTE)) {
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
            PendingKinds.HERS -> api.postHerDiary(mapOf("text" to (map["text"] ?: "")))
            PendingKinds.QUOTE -> api.postQuote(mapOf("quote" to (map["quote"] ?: ""), "note" to ""))
            else -> return false
        }
        if (!r.isSuccessful) throw IOException("HTTP ${r.code()}")
        return true
    }
}
