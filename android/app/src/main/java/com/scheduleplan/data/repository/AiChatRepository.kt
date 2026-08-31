package com.scheduleplan.data.repository

import androidx.room.withTransaction
import com.scheduleplan.data.ai.MessageTimeStamp
import com.scheduleplan.data.local.AppDatabase
import com.scheduleplan.data.local.dao.AiMessageDao
import com.scheduleplan.data.local.entity.AiMessageEntity
import com.scheduleplan.data.prefs.AiDirectSettings
import com.scheduleplan.data.remote.AiApiService
import com.scheduleplan.data.remote.AiChatClient
import com.scheduleplan.data.remote.AiEvent
import com.scheduleplan.data.remote.ChatTurn
import com.scheduleplan.data.remote.DirectChatClient
import kotlinx.coroutines.flow.Flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AiChatRepository @Inject constructor(
    private val aiMessageDao: AiMessageDao,
    private val aiApiService: AiApiService,
    private val aiChatClient: AiChatClient,
    private val directChatClient: DirectChatClient,
    private val db: AppDatabase
) {

    companion object {
        const val SESSION_ID = "home"
    }

    fun observeMessages(sessionId: String = SESSION_ID): Flow<List<AiMessageEntity>> =
        aiMessageDao.observeMessages(sessionId)

    /** 网络优先：拉服务端历史替换本地缓存；离线时回退本地缓存。
     *  清空+重插必须在一个事务里完成——否则 Room 会按行发 N 次更新，
     *  界面跟着从 2 条、3 条…一路闪到 29 条（乱滑的根源）。 */
    suspend fun loadRecent(sessionId: String = SESSION_ID, limit: Int = 50): List<AiMessageEntity> {
        val unuploaded = aiMessageDao.getUnuploaded(sessionId)
        return try {
            if (unuploaded.isNotEmpty()) {
                android.util.Log.d("ChatFlow", "import start n=${unuploaded.size}")
                val ok = tryImportHistory(sessionId, unuploaded)
                android.util.Log.d("ChatFlow", "import done ok=$ok")
            }
            val resp = aiApiService.getHistory(sessionId, limit)
            val items = resp.body()?.data.orEmpty()
            val stillUnuploaded = aiMessageDao.getUnuploaded(sessionId)
            db.withTransaction {
                aiMessageDao.clearSession(sessionId)
                items.forEach { item ->
                    aiMessageDao.insert(
                        AiMessageEntity(
                            sessionId = sessionId,
                            role = item.role,
                            content = item.content,
                            thinking = item.thinking,
                            // 服务端 created_at 是 naive 本地墙钟（在线=NOW()、补录 4.43 起同基准），
                            // 必须按本地时区解析回 epoch——否则历史时间显示差 8 小时。
                            createdAt = parseServerTs(item.createdAt) ?: System.currentTimeMillis()
                        )
                    )
                }
                stillUnuploaded.forEach { aiMessageDao.insert(it) }
            }
            aiMessageDao.getRecent(sessionId, limit).reversed()
        } catch (e: Exception) {
            aiMessageDao.getRecent(sessionId, limit).reversed()
        }
    }

    /** 后端可达时调用：把未上传的离线直连消息整段补录（服务端按内容去重）。 */
    suspend fun flushChatHistory(sessionId: String = SESSION_ID): Boolean {
        val unuploaded = aiMessageDao.getUnuploaded(sessionId)
        if (unuploaded.isEmpty()) return true
        val ok = tryImportHistory(sessionId, unuploaded)
        if (ok) {
            // 补录成功后拉一次服务端历史替换本地（此时服务端已含这些消息）
            loadRecent(sessionId, 50)
        }
        return ok
    }

    private suspend fun tryImportHistory(
        sessionId: String,
        unuploaded: List<AiMessageEntity>
    ): Boolean = try {
        val body = mapOf(
            "session_id" to sessionId,
            "messages" to unuploaded.map {
                mapOf(
                    "role" to it.role,
                    "content" to it.content,
                    "thinking" to it.thinking,
                    "created_at" to java.time.Instant.ofEpochMilli(it.createdAt).toString()
                )
            }
        )
        val resp = aiApiService.importHistory(body)
        if (resp.isSuccessful) {
            aiMessageDao.markAllUploaded(sessionId)
            true
        } else {
            android.util.Log.d("ChatFlow", "import http ${resp.code()} ${resp.errorBody()?.string()?.take(200)}")
            false
        }
    } catch (e: Exception) {
        android.util.Log.d("ChatFlow", "import exception", e)
        false
    }

    suspend fun insertMessage(
        sessionId: String = SESSION_ID,
        role: String,
        content: String,
        thinking: String? = null,
        uploaded: Boolean = true
    ) {
        aiMessageDao.insert(
            AiMessageEntity(
                sessionId = sessionId,
                role = role,
                content = content,
                thinking = thinking,
                uploaded = uploaded
            )
        )
        aiMessageDao.trim()
    }

    fun sendMessage(sessionId: String = SESSION_ID, message: String): Flow<AiEvent> =
        aiChatClient.streamChat(sessionId, message)

    /** 离线直连：本地历史 + 瘦身 system prompt，直接调 DeepSeek。 */
    fun sendDirect(
        settings: AiDirectSettings,
        systemPrompt: String,
        history: List<ChatTurn>,
        message: String
    ): Flow<AiEvent> =
        directChatClient.streamChat(
            settings = settings,
            systemPrompt = systemPrompt,
            history = history,
            message = message
        )

    /** 直连请求用的最近历史（时间正序，不含刚发的这条）。
     *  给 user 消息带间隔时间标注（与后端 _msg_stamp 同款：第一条/跨天/间隔>1h 才标），
     *  让离线 AI 也知道消息发生的时刻，token 增量最小化。 */
    suspend fun recentTurns(limit: Int = 20): List<ChatTurn> {
        val rows = aiMessageDao.getRecent(SESSION_ID, limit).reversed()
        var prevTs = 0L
        return rows.map { m ->
            val content = if (m.role == "user") {
                val stamp = MessageTimeStamp.aiStamp(m.createdAt, prevTs)
                if (stamp != null) "[$stamp] ${m.content}" else m.content
            } else {
                m.content
            }
            prevTs = m.createdAt
            ChatTurn(role = m.role, content = content)
        }
    }

    /** 服务端 /history 的 created_at：naive **本地墙钟** isoformat（如 "2026-08-31T19:15:49"）。
     *  服务端在线消息=MySQL NOW() 本地墙钟、补录消息 4.43 起也统一存本地墙钟——
     *  必须按本机时区解析回 epoch，否则本地显示差 8 小时（"回复显示明天凌晨三点"）。 */
    private fun parseServerTs(s: String?): Long? = try {
        if (s.isNullOrBlank()) null
        else java.time.LocalDateTime.parse(s)
            .atZone(java.time.ZoneId.systemDefault()).toInstant().toEpochMilli()
    } catch (e: Exception) {
        null
    }
}
