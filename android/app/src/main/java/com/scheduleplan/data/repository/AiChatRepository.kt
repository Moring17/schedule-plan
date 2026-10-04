package com.scheduleplan.data.repository

import androidx.room.withTransaction
import com.scheduleplan.BuildConfig
import com.scheduleplan.data.focus.FocusReviewContext
import com.scheduleplan.data.ai.MessageTimeStamp
import com.scheduleplan.data.health.HealthContextBuilder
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
import kotlinx.coroutines.flow.emitAll
import kotlinx.coroutines.flow.flow
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class AiChatRepository @Inject constructor(
    private val aiMessageDao: AiMessageDao,
    private val aiApiService: AiApiService,
    private val aiChatClient: AiChatClient,
    private val directChatClient: DirectChatClient,
    private val db: AppDatabase,
    private val healthContextBuilder: HealthContextBuilder
) {

    companion object {
        const val SESSION_ID = "home"
    }

    fun observeMessages(sessionId: String = SESSION_ID): Flow<List<AiMessageEntity>> =
        aiMessageDao.observeMessages(sessionId)

    /**
     * 拉服务端历史并合并本地离线记录。
     *
     * 不能在补传刚成功时盲目“清空+重建”：服务端历史尚未回显的窗口内会直接丢掉
     * 已上传的本地消息。服务端回显同一条时才以服务端版本替换；服务端未返回的本地
     * 消息（无论 uploaded 状态）都保留，避免空响应、分页截断或回显延迟导致会话消失。
     */
    suspend fun loadRecent(sessionId: String = SESSION_ID, limit: Int = 50): List<AiMessageEntity> {
        val localBefore = aiMessageDao.getRecent(sessionId, 300).reversed()
        if (!BuildConfig.BACKEND_ENABLED) return localBefore.takeLast(limit)
        val unuploaded = aiMessageDao.getUnuploaded(sessionId)
        return try {
            if (unuploaded.isNotEmpty()) {
                tryImportHistory(sessionId, unuploaded)
            }
            val resp = aiApiService.getHistory(sessionId, limit)
            if (!resp.isSuccessful) throw java.io.IOException("HTTP ${resp.code()}")
            val items = resp.body()?.data.orEmpty()
            val remote = items.map { item ->
                AiMessageEntity(
                    sessionId = sessionId,
                    role = item.role,
                    content = item.content,
                    thinking = item.thinking,
                    createdAt = parseServerTs(item.createdAt) ?: System.currentTimeMillis()
                )
            }
            // 服务端同一消息覆盖本地；其余本地消息全部保留。
            // 不能只留 uploaded=false：在线消息也可能因回显延迟/分页未返回而暂时只在本机。
            val localOnly = localBefore.filter { local ->
                remote.none { server -> sameMessage(local, server) }
            }
            val merged = (remote + localOnly).sortedBy { it.createdAt }.takeLast(300)
            db.withTransaction {
                aiMessageDao.clearSession(sessionId)
                merged.forEach { aiMessageDao.insert(it.copy(id = 0)) }
            }
            aiMessageDao.getRecent(sessionId, limit).reversed()
        } catch (e: Exception) {
            aiMessageDao.getRecent(sessionId, limit).reversed()
        }
    }

    /** 后端可达时调用：把未上传的离线直连消息整段补录并确认服务端回显。 */
    suspend fun flushChatHistory(sessionId: String = SESSION_ID): Boolean {
        if (!BuildConfig.BACKEND_ENABLED) return false
        val unuploaded = aiMessageDao.getUnuploaded(sessionId)
        if (unuploaded.isEmpty()) return true
        val ok = tryImportHistory(sessionId, unuploaded)
        if (ok) {
            // 只有 loadRecent 确认服务端回显后，离线记录才会被安全替换。
            loadRecent(sessionId, 50)
        }
        return ok && aiMessageDao.getUnuploaded(sessionId).isEmpty()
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
        resp.isSuccessful
    } catch (e: Exception) {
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

    fun sendMessage(sessionId: String = SESSION_ID, message: String,
        focusContext: FocusReviewContext? = null,
        analysisContext: com.scheduleplan.data.focus.FocusAnalysisContext? = null): Flow<AiEvent> = flow {
        // A selected review uses authenticated backend facts, not unrelated local health data.
        require(focusContext == null || analysisContext == null)
        val health = if (focusContext == null && analysisContext == null) healthContextBuilder.build() else null
        emitAll(aiChatClient.streamChat(sessionId, message, health, focusContext, analysisContext))
    }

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

    private fun sameMessage(local: AiMessageEntity, server: AiMessageEntity): Boolean =
        local.role == server.role && local.content == server.content &&
            kotlin.math.abs(local.createdAt - server.createdAt) <= 2_000L
}
